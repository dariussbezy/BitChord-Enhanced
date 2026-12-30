package com.bitchord.app.player

import com.bitchord.app.data.Downloads
import com.bitchord.app.data.Shares
import com.bitchord.app.ui.kit.tr
import com.bitchord.nativecore.sourceHasPlaybackReaders
import com.music.bitchord.data.innertube.PlayerBridge
import com.music.bitchord.data.innertube.StreamDownloadBridge
import com.music.bitchord.data.sources.StreamFormat
import com.music.bitchord.data.innertube.StreamResolver
import com.music.bitchord.data.playback.OriginalVersion
import com.music.bitchord.data.settings.PlatformSettings
import com.music.bitchord.data.settings.YtmCodecPreference
import com.music.bitchord.data.webdav.WebDavBridge
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** Where a song plays from. */
data class ResolvedSource(
    val source: String,
    val headers: Map<String, String> = emptyMap(),
    val kbps: Int = 0,
    val lossless: Boolean = false,
    val codec: String? = null,
    val seconds: Int? = null,
    val loudnessDb: Double? = null,
    val origin: Origin = Origin.Other,
    val youtubeVideoId: String? = null,
) {
    enum class Origin { Local, Cache, YouTube, Substitute, Other }
}

/** A song that will not play, and the words to say so in; [raw] is what was behind them. */
class StreamError(message: String, val raw: String = message) : Exception(message) {
    val botCheck: Boolean get() = "not a bot" in raw.lowercase()

    companion object {
        fun say(raw: String): String {
            val said = raw.substringBefore("\n[clients]").lowercase()
            val network = tr("Switch between Wi-Fi and mobile data")
            return when {
                "not a bot" in said && "even signed in" in said ->
                    tr("YouTube is asking this network to confirm it isn’t a bot, even with your account signed in, so it isn’t serving audio right now. %@, or wait a few minutes. If it keeps happening, sign out of YouTube Music in Settings and sign back in.", network)
                "signed-in playback:" in said -> tr("Your signed-in session could not be restored. Check your connection or sign in again.")
                "temporarily unavailable" in said -> tr("Playback is temporarily unavailable. Try again shortly.")
                "not a bot" in said ->
                    tr("YouTube is asking this network to confirm it isn’t a bot, so it isn’t serving audio right now. Sign in to YouTube Music in Settings. %@, or wait a few minutes.", network)
                "sign in" in said -> tr("YouTube is asking this device to sign in before it will serve anything. That is YouTube's gate rather than anything to do with the track.")
                "needs to be reloaded" in said || "page needs" in said -> tr("YouTube's player refused this connection. Trying again in a moment usually clears it.")
                "unavailable" in said || "not available" in said -> tr("That track isn’t available right now.")
                "no signature timestamp" in said -> tr("BitChord could not read YouTube’s player, so it could not open a stream. Check the connection and try again.")
                else -> tr("Couldn’t open a stream for that track.")
            }
        }

        val offline: StreamError get() = StreamError(tr("Offline playback is on, and this track has no downloaded or cached audio. Connect to the internet or turn off Play saved audio only."))
    }
}

/** Finds a song's stream and lets it arrive on disk, where the engine reads it as it grows. */
object Streams {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // ---- Finding it --------------------------------------------------------

    suspend fun resolve(entry: QueueEntry, fresh: Boolean = false): ResolvedSource {
        if (!entry.isLocal) StreamCache.remember(entry)
        val original = entry.source.startsWith("yt:") && OriginalVersion.isPinned(entry.id)
        Downloads.playable(entry, original)?.let { return it }
        if ((!fresh || NetworkState.offline) && !entry.isLocal) {
            StreamCache.path(entry.id, onlyOriginal = original)?.let { path ->
                val note = StreamCache.noteAt(path)
                val growing = StreamCache.growingAt(entry.id)
                if (note?.verified == true) return ResolvedSource(path, kbps = note.kbps, lossless = StreamFormat(note.codec).isLossless == true, codec = note.codec,
                    seconds = note.seconds, origin = ResolvedSource.Origin.Substitute, youtubeVideoId = entry.videoId)
                return ResolvedSource(path, kbps = note?.kbps ?: growing?.kbps ?: 0, codec = note?.codec,
                    seconds = note?.seconds ?: growing?.seconds, loudnessDb = note?.loudnessDb ?: growing?.loudnessDb,
                    origin = ResolvedSource.Origin.Cache, youtubeVideoId = note?.youtubeVideoId ?: growing?.youtubeVideoId)
            }
        }
        if (entry.isLocal) {
            val path = entry.source.removePrefix("file://")
            return ResolvedSource(path, WebDavBridge.playbackHeaders(entry.source), origin = ResolvedSource.Origin.Local)
        }
        // The share is on the listener's own network: whether the Internet answers says nothing about it.
        if (entry.source.startsWith("smb://")) {
            val address = Shares.address(entry.source) ?: throw StreamError(tr("The share isn’t reachable. Open the SMB page and reconnect."))
            return ResolvedSource(address, origin = ResolvedSource.Origin.Other)
        }
        if (NetworkState.offline) throw StreamError.offline
        if (!NetworkState.connected) throw StreamError(tr("The Internet connection appears to be offline."), "offline")
        if (entry.source.startsWith("src:")) return buffered(entry, Sources.stream(entry))
        if (!entry.source.startsWith("yt:")) {
            return ResolvedSource(entry.source, WebDavBridge.playbackHeaders(entry.source), origin = ResolvedSource.Origin.Other)
        }
        return youtube(entry.source.substring(3))
    }

    private val codec: YtmCodecPreference get() = YtmCodecPreference.fromName(PlatformSettings.getString("ytm_codec_preference", "AUTO"))

    private suspend fun ask(videoId: String): StreamResolver.ResolvedStream = try {
        StreamResolver.resolve(videoId, NetworkState.maxKbps, codec) ?: throw StreamError(tr("Couldn’t open a stream for that track."))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        val raw = e.message ?: e.toString()
        Log.note(raw, videoId)
        throw StreamError(StreamError.say(raw), raw)
    }

    private suspend fun rebuild(videoId: String) = suspendCancellableCoroutine { wait ->
        PlayerBridge.rebuildSession(videoId) { if (wait.isActive) wait.resume(Unit) }
    }

    /** Four clients are asked in turn; if none will serve the song, once more with a new session. */
    private suspend fun youtube(videoId: String): ResolvedSource {
        val refused = mutableListOf<String>()
        var rebuilt = false
        suspend fun again(after: StreamError): StreamResolver.ResolvedStream {
            if (rebuilt || after.botCheck) throw after
            rebuilt = true
            Log.note("no client would serve this (${refused.joinToString().ifEmpty { "extraction failed" }}); asking again with a new session", videoId)
            rebuild(videoId)
            refused.clear()
            return ask(videoId)
        }
        suspend fun next(): StreamResolver.ResolvedStream {
            if (refused.size >= 4) return again(StreamError(tr("Every client refused this track (%@)", refused.joinToString())))
            return try { ask(videoId) } catch (e: StreamError) { again(e) }
        }
        var stream = try { ask(videoId) } catch (e: StreamError) { again(e) }
        while (true) {
            if (stream.mimeType.equals("application/vnd.apple.mpegurl", ignoreCase = true)) throw StreamError(tr("Live broadcasts do not play on Android yet."))
            val seconds = stream.durationSeconds?.toInt()?.takeIf { it > 0 }
            try {
                val path = arrive(videoId, stream.url, stream.headers, if ("opus" in stream.mimeType.lowercase()) "Opus" else "AAC", stream.kbps,
                    stream.loudnessDb, videoId, seconds, stream.mimeType, refused.size)
                return ResolvedSource(path, kbps = stream.kbps, seconds = seconds, loudnessDb = stream.loudnessDb,
                    origin = ResolvedSource.Origin.YouTube, youtubeVideoId = videoId)
            } catch (e: StreamError) {
                if (!StreamDownloadBridge.isInvalidFirstRange(e.raw) && !StreamDownloadBridge.isRefusal(e.raw)) throw e
                refused += stream.clientName
                stream = next()
            }
        }
    }

    /** An address from a source, put on disk like the rest. */
    private suspend fun buffered(entry: QueueEntry, chosen: ResolvedSource): ResolvedSource {
        if (!chosen.source.startsWith("http")) return chosen
        return try {
            val path = arrive(entry.id, chosen.source, chosen.headers, chosen.codec ?: "unknown", chosen.kbps, chosen.loudnessDb, null, chosen.seconds)
            chosen.copy(source = path, headers = emptyMap())
        } catch (_: StreamError) {
            chosen
        }
    }

    /** A better file for a song that is playing, beside the one it plays from. */
    internal suspend fun improve(entry: QueueEntry, better: com.music.bitchord.data.sources.SourceStream): ResolvedSource? = try {
        val path = StreamCache.path("${entry.id}#better") ?: arrive("${entry.id}#better", better.url, better.headers, better.format.codec ?: "unknown", better.format.kbps ?: 0, null, null, better.durationSec)
        ResolvedSource(path, kbps = better.format.kbps ?: 0, lossless = better.format.isLossless == true, codec = better.format.codec, seconds = better.durationSec,
            origin = ResolvedSource.Origin.Substitute, youtubeVideoId = entry.videoId)
    } catch (e: StreamError) {
        null
    }

    /** What a file really holds: its opening is fetched the way a song's is, read, and put away again. */
    internal suspend fun look(stream: com.music.bitchord.data.sources.SourceStream): StreamFormat? {
        val requestId = "look:" + UUID.randomUUID()
        val paths = java.util.Collections.synchronizedSet(HashSet<String>())
        return try {
            withTimeoutOrNull(25_000) {
                val path = suspendCancellableCoroutine<String?> { wait ->
                    val answer = StreamDownloadBridge.DownloadCallback { path, _ -> path?.let(paths::add); if (wait.isActive) wait.resume(path) }
                    StreamDownloadBridge.streamSourceRequest(requestId, stream.url, stream.headers, answer, answer)
                } ?: return@withTimeoutOrNull null
                val held = runInterruptible(Dispatchers.IO) { runCatching { Player.engine?.verifyAudioSource(path, null) }.getOrNull() } ?: return@withTimeoutOrNull null
                StreamFormat(held.format.codec, held.estimatedKbps?.toInt()?.takeIf { it > 0 }, held.format.sampleRate.toInt(), held.format.bitDepth.toInt().takeIf { it > 0 }, verified = true)
            }
        } finally {
            StreamDownloadBridge.cancel(requestId)
            for (path in paths.toList()) retired[path] = requestId
            release()
        }
    }

    // ---- Letting it arrive -------------------------------------------------

    private class Request(val mediaId: String, @Volatile var path: String? = null)
    private val flights = ConcurrentHashMap<String, Deferred<String>>()
    private val requests = ConcurrentHashMap<String, Request>()
    /** Files whose song has been put away, or broke: gone once nobody reads them. */
    private val retired = ConcurrentHashMap<String, String>()
    @Volatile private var wanted: Set<String> = emptySet()
    /** Songs being downloaded: they arrive to the end whoever listens to what. */
    val pinned: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private fun held(id: String) = id.substringBefore('#').let { it in wanted || it in pinned }

    private suspend fun arrive(
        id: String, url: String, headers: Map<String, String>, codec: String, kbps: Int, loudnessDb: Double?, youtubeVideoId: String?,
        seconds: Int?, mimeType: String? = null, retry: Int = 0,
    ): String {
        val key = "$id|$url"
        val flight = flights.getOrPut(key) { scope.async { fetch(id, url, headers, codec, kbps, loudnessDb, youtubeVideoId, seconds, mimeType, retry) } }
        try { return flight.await() } finally { if (flight.isCompleted) flights.remove(key, flight) }
    }

    /** Comes back when the opening is on disk; the rest keeps arriving. */
    private suspend fun fetch(
        id: String, url: String, headers: Map<String, String>, codec: String, kbps: Int, loudnessDb: Double?, youtubeVideoId: String?,
        seconds: Int?, mimeType: String?, retry: Int,
    ): String {
        val quality = StreamCache.quality
        val requestId = "playback:" + UUID.randomUUID()
        val request = Request(id)
        requests[requestId] = request
        return suspendCancellableCoroutine { wait ->
            val ready = StreamDownloadBridge.DownloadCallback { path, message ->
                if (path != null) {
                    request.path = path
                    StreamCache.begin(id, StreamCache.Growing(path, kbps, quality, youtubeVideoId, seconds, loudnessDb))
                    if (wait.isActive) wait.resume(path)
                } else if (wait.isActive) wait.resumeWithException(StreamError(message ?: tr("Stream failed")))
            }
            val done = StreamDownloadBridge.DownloadCallback { path, message ->
                requests.remove(requestId)
                if (path != null) {
                    if (wait.isActive) wait.resume(path)
                    scope.launch {
                        StreamCache.store(id, path, codec, kbps, quality, loudnessDb, youtubeVideoId, seconds)
                        retired[path] = id
                        release()
                    }
                } else {
                    if (wait.isActive) wait.resumeWithException(StreamError(StreamError.say(message.orEmpty()), message ?: "Stream ended before its first bytes"))
                    request.path?.let { StreamCache.drop(id, it); retired[it] = id; release() }
                }
            }
            if (youtubeVideoId != null) {
                StreamDownloadBridge.streamTrackRequest(requestId, youtubeVideoId, NetworkState.maxKbps, this.codec.name, url, headers, mimeType, retry, ready, done)
            } else StreamDownloadBridge.streamSourceRequest(requestId, url, headers, ready, done)
        }
    }

    /** Stops what no longer has a listener, and takes away the files nobody reads. */
    fun release(keeping: Set<String>? = null) {
        if (keeping != null) wanted = keeping
        scope.launch {
            fun read(path: String) = runCatching { sourceHasPlaybackReaders(path) }.getOrDefault(false)
            for ((id, request) in requests) {
                if (!held(request.mediaId) && request.path?.let(::read) != true) StreamDownloadBridge.cancel(id)
            }
            for ((path, id) in retired) {
                if (held(id) || read(path)) continue
                for (end in listOf("", ".grow", ".len", ".complete", ".failed", ".rendition-changed", ".playback-cancelled", ".shift")) File(path + end).delete()
                retired.remove(path)
            }
        }
    }

    fun settled(path: String): Boolean = File("$path.complete").exists() || !File("$path.grow").exists()
    fun failed(path: String): Boolean = File("$path.failed").exists()
    fun renditionChanged(path: String): Boolean = File("$path.rendition-changed").exists()

    /** Ends the wait of whoever reads a file that will not grow any more. */
    fun wake(path: String) { if (path.startsWith("/") && File("$path.grow").exists()) runCatching { File("$path.playback-cancelled").createNewFile() } }

    /** Asks for the addresses of the songs coming up, so that the next one starts at once. */
    suspend fun warm(entries: List<QueueEntry>) {
        for (entry in entries) {
            if (!entry.source.startsWith("yt:") || StreamCache.path(entry.id) != null) continue
            runCatching { StreamResolver.resolve(entry.source.substring(3), NetworkState.maxKbps, codec) }
                .onFailure { if (it is CancellationException) throw it }
        }
    }
}

/** What happened lately, for the track log. */
object Log {
    class Line(val at: Long, val text: String, val about: String?)
    private val lines = ArrayDeque<Line>()

    @Synchronized fun note(text: String, about: String? = null) {
        lines.addLast(Line(System.currentTimeMillis(), text, about))
        while (lines.size > 400) lines.removeFirst()
        if (com.bitchord.app.BuildConfig.DEBUG) android.util.Log.d("BitChord", if (about == null) text else "$about: $text")
    }

    @Synchronized fun about(id: String?): List<Line> = lines.filter { id == null || it.about == null || it.about == id }
    /** Every line with the song it is about, for a report. */
    @Synchronized fun whole(): String {
        val clock = java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.ROOT)
        return lines.joinToString("\n") { clock.format(it.at) + " " + (it.about?.let { id -> "media=$id " } ?: "") + it.text }
    }

    @Synchronized fun text(id: String? = null): String {
        val clock = java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.ROOT)
        return about(id).joinToString("\n") { clock.format(it.at) + "  " + it.text }
    }
}
