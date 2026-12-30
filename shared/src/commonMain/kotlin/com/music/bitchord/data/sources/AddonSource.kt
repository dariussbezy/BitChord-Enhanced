package com.music.bitchord.data.sources

import com.music.bitchord.data.DebugLog
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.proxy.ProxyRouter
import com.music.bitchord.data.sources.addon.AddonClient
import com.music.bitchord.data.sources.addon.AddonException
import com.music.bitchord.data.sources.addon.AddonNotFound
import com.music.bitchord.data.sources.addon.AddonStream
import com.music.bitchord.data.sources.addon.AddonTrack
import com.music.bitchord.data.sources.segments.SegmentedAudio
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * Port of upstream `data/sources/AddonSource.kt` — an addon server, expressed
 * through [MusicSource] so it can be ranked against every other source.
 *
 * The port had no equivalent at all: a "custom source" was an untyped URL whose
 * one invented response shape was parsed by string-guessing, with no health
 * model, no tier negotiation and no back-pressure handling. This is the protocol
 * as specified, which is a small amount of code precisely because the server does
 * the work.
 */
class AddonSource(override val config: SourceConfig) : MusicSource, ConfigBacked {

    private val client = AddonClient(SourceRegistry.baseUrlOf(config), config.refreshUrl.takeIf { config.refreshEnabled },
        config.pickedQuality.ifBlank { null })

    /**
     * Rows this addon has recently handed over, by their own id: the length the
     * catalogue gave, and the row's own address, which the spec allows in place
     * of a `/stream` answer. Bounded; a miss costs a field, not a song.
     */
    private val rows = MutableStateFlow<Map<String, AddonTrack>>(emptyMap())

    /** The manifest's policy flags, once read; the manifest call is cached anyway. */
    private suspend fun manifestFlags() = client.manifest().getOrNull()?.also {
        SourceRegistry.noteQualities(config.id, it.qualityOptions, it.name)
    }

    /** `allowDownloads`: false keeps this addon to playback only. */
    suspend fun allowsDownloads(): Boolean = manifestFlags()?.downloadsAllowed ?: true

    /** `checkValidLossless` against the output in use right now, and whether this app may ask at all. */
    private suspend fun admitted(): Boolean {
        val flags = manifestFlags() ?: return true
        if (flags.requiresOfficialApp) return false
        return PlaybackCodecCapabilities.losslessOutput || !flags.requiresLosslessOutput
    }

    private suspend fun refusal() = if (manifestFlags()?.requiresOfficialApp == true) AddonClient.OFFICIAL_ONLY else "This addon only plays on a lossless output"

    override val configId: String get() = config.id
    override val kind: SourceKind get() = config.kind
    override val displayName: String get() = (runCatching { SourceRegistry.configs.value.firstOrNull { it.id == config.id } }.getOrNull() ?: config).displayName

    /**
     * Reachability, credentials, and whether this thing can stream at all.
     *
     * The three answers are kept apart on purpose. [SourceHealth] exists to
     * distinguish "come back later" from "this will never work", and a sources
     * screen that collapses them sends people to re-paste a URL that was always
     * correct.
     *
     * A manifest describes an addon; the search endpoint is the addon. One that
     * never published a manifest is healthy the moment it answers a search.
     */
    override suspend fun health(): SourceHealth {
        val manifest = client.manifest()
        val said = manifest.getOrNull()
        if (said?.requiresOfficialApp == true) return SourceHealth.Rejected(AddonClient.OFFICIAL_ONLY)
        said?.let { SourceRegistry.noteQualities(config.id, it.qualityOptions, it.name) }
        val searched = client.probeSearch()
        if (searched.isSuccess) {
            return SourceHealth.Ok(if (said == null) "No manifest · search works"
                else listOfNotNull(said.displayName, said.version.takeIf { it.isNotBlank() }?.let { "v$it" }).joinToString(" "))
        }
        val failure = manifest.exceptionOrNull() ?: searched.exceptionOrNull()
        val reason = failure?.message ?: "Search endpoint did not answer"
        return if (failure is AddonException || failure is AddonNotFound) SourceHealth.Rejected(reason) else SourceHealth.Unreachable(reason)
    }

    /** What the addon calls itself, for a source nobody named. */
    suspend fun manifestName(): String? = client.manifest().getOrNull()?.name?.ifBlank { null }

    /**
     * Rows for [query], in the addon's own order: it knows its catalogue, and
     * [TrackMatcher] and [SourceResolver] decide which rows are the recording
     * and which to open first. Asked at the tier that will be streamed, or for
     * the best there is when it is the search box asking.
     */
    override suspend fun search(
        query: String,
        limit: Int,
        waitForAll: Boolean,
        request: StreamRequest?,
        target: TrackMatcher.Target?,
    ): List<Song> {
        if (!admitted()) { SourceActivity.Trouble.note(refusal()); return emptyList() }
        val result = client.search(
            query,
            request?.addonTier ?: AddonClient.TIER_LOSSLESS,
            // The track's own metadata, not the query's folded words.
            title = target?.title.orEmpty(),
            artist = target?.artist.orEmpty(),
        )
        result.exceptionOrNull()?.let { failure ->
            // A miss is not worth a line; anything else is, because this is the
            // only place that knows why an addon did not answer.
            if (failure is AddonNotFound) SourceActivity.Trouble.miss()
            else { DebugLog.w("${config.displayName} search failed: ${failure.message}"); SourceActivity.Trouble.note(failure.message) }
            return emptyList()
        }
        val found = result.getOrDefault(emptyList()).filter { it.id.isNotBlank() && it.title.isNotBlank() }.take(limit)
        rows.update { old -> (old + found.associateBy { it.id }).let { if (it.size > MAX_ROWS) found.associateBy { row -> row.id } else it } }
        return found.map { it.toSong(config.id) }
    }

    override suspend fun stream(trackId: String, request: StreamRequest): SourceStream? = stream(trackId, request, stereoOnly = false)

    /** Whether [trackId] is a row handed over lately that is not the Atmos mix. */
    internal fun isStereoRow(trackId: String): Boolean = rows.value[trackId]?.isDolbyAtmos == false

    /** [stereoOnly] for a stereo row the listener picked by hand. */
    suspend fun stream(trackId: String, request: StreamRequest, stereoOnly: Boolean): SourceStream? {
        if (!admitted()) { SourceActivity.Trouble.note(refusal()); return null }
        val row = rows.value[trackId]
        var result = client.stream(trackId, request.addonTier, stereoOnly)
        if (request is StreamRequest.Lossless) for (quality in client.lesser()) {
            if (!result.lacksThisCopy()) break
            val next = client.stream(trackId, request.addonTier, stereoOnly, quality)
            // What the best copy was refused with says more than the last try's.
            if (next.getOrNull()?.url?.isNotBlank() == true) result = next
        }
        result.exceptionOrNull()?.let { failure ->
            if (failure !is AddonNotFound) DebugLog.w("${config.displayName} stream failed: ${failure.message}")
            SourceActivity.Trouble.note(if (failure is AddonNotFound) "HTTP 404" else failure.message)
        }
        val answer = result.getOrNull()?.takeIf { it.url.isNotBlank() } ?: run {
            // Its own words, when it gave any: some are about a setting the
            // listener can go and fix on the addon's page.
            result.getOrNull()?.error?.ifBlank { null }?.let { DebugLog.w("${config.displayName} had no stream: $it"); SourceActivity.Trouble.note(it) }
            // The row's own address, when the question had no answer. A null
            // return is a miss, and lets the resolver ask the next source.
            row?.streamURL?.ifBlank { null }?.let { AddonStream(url = it, format = row.format, audioQuality = row.audioQuality) } ?: return null
        }
        val stream = answer.toSourceStream(config.id, request) ?: return null
        if (answer.inPieces) SegmentedAudio.remember(stream.url, answer.transport)
        // The stream URL is often on a CDN rather than the addon's own host;
        // the fetch that follows should take the same proxy route as the
        // request that produced it.
        ProxyRouter.rememberStreamHost(config.id, stream.url)
        return stream.copy(durationSec = stream.durationSec ?: row?.effectiveDurationSec)
    }

    /** Not there, or not at this quality; anything else would be said to every quality. */
    private fun Result<AddonStream>.lacksThisCopy(): Boolean =
        getOrNull()?.url?.isBlank() ?: exceptionOrNull().let { it is AddonNotFound || it?.message in listOf("HTTP 400", "HTTP 422") }

    /**
     * Everything held about this addon, dropped.
     *
     * Reached when the config is edited or removed, at which point the manifest and
     * every answer shaped by it describe a server that is no longer selected.
     */
    fun release() { rows.value = emptyMap(); client.clear() }

    /** For the listener's explicit "Upgrade quality": ask again now, not from cache. */
    fun clearCompletedTrackCalls() = client.clearCompletedTrackCalls()

    private companion object { const val MAX_ROWS = 512 }
}

/** What this app asks an addon for, in the words the protocol uses. */
internal val StreamRequest.addonTier: String get() = when (this) {
    is StreamRequest.Lossless -> AddonClient.TIER_LOSSLESS
    is StreamRequest.Best -> AddonClient.TIER_HIGH
    is StreamRequest.Capped -> if (capKbps <= 128) AddonClient.TIER_LOW else AddonClient.TIER_HIGH
}

/** One row as the app sees it. Its id is its route back to this addon. */
internal fun AddonTrack.toSong(configId: String): Song = Song(
    videoId = SourceRegistry.trackKey(configId, id),
    title = title,
    artist = artist,
    thumbnailUrl = effectiveArtworkUrl,
    durationText = mmss(effectiveDurationSec),
    albumName = album?.ifBlank { null },
    // Only a yes is a claim: many addons send "false" for "not said".
    isExplicit = true.takeIf { isExplicit },
    sourceQuality = tier,
)

/** An address the player could not open however good the song behind it is. */
internal fun malformed(url: String): Boolean {
    if (!url.startsWith("https://", ignoreCase = true) && !url.startsWith("http://", ignoreCase = true)) return true
    val start = url.indexOf("://") + 3
    val end = url.indexOf('/', start).let { if (it < 0) url.length else it }
    if (end == start) return true
    // An origin written twice: two halves of a template put together wrongly.
    return end < url.length && url.indexOf(url.substring(0, end), end) == end + 1
}

/**
 * The stream an addon answered with, as this side's own type.
 *
 * [SourceStream.belowRequest] is the addon's claim about itself, overridden to
 * true when the app can see the answer was worse than what it asked for.
 */
internal fun AddonStream.toSourceStream(
    configId: String,
    request: StreamRequest,
): SourceStream? {
    // Decline encrypted answers so the resolver can try the next source.
    if (url.isBlank() || isEncrypted || malformed(url)) return null
    val codec = effectiveCodec
    val claimedLossless = codec?.lowercase() in LOSSLESS_CODECS
    val servedKbps = effectiveBitrateKbps
    val cap = request.kbpsCeiling
    return SourceStream(
        url = url,
        format = StreamFormat(
            codec = codec,
            kbps = servedKbps ?: when (request.addonTier) {
                AddonClient.TIER_HIGH -> 320.takeIf { codec != null && !claimedLossless }
                AddonClient.TIER_LOW -> 128
                else -> null
            },
            sampleRateHz = effectiveSampleRateHz,
            bitDepth = effectiveBitDepth,
        ),
        headers = headers,
        belowRequest = isBelowRequest || (request is StreamRequest.Lossless && !claimedLossless) || (cap != null && (servedKbps ?: 0) > cap),
        durationSec = durationSec?.takeIf { it.isFinite() && it > 0 }?.toInt(),
        sourceConfigId = configId,
    )
}

private val LOSSLESS_CODECS = setOf("flac", "alac", "wav", "aiff", "ape", "wv", "dsf", "dff")
