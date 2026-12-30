package com.bitchord.app.player

import com.bitchord.app.data.Prefs
import com.bitchord.nativecore.PlaybackInterval
import com.bitchord.nativecore.PlaybackRegions
import com.bitchord.nativecore.PlayerEngine
import com.bitchord.nativecore.TransitionPlanRec
import com.bitchord.nativecore.TransitionStyleRec
import com.bitchord.nativecore.constrainAutomixPlanForSources
import com.bitchord.nativecore.detectPlaybackRegions
import com.bitchord.nativecore.seedAutomixLyric
import com.music.bitchord.data.http.Http
import com.music.bitchord.data.settings.PlatformSettings
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray

/** Which songs were last joined with an effect, so that not every one is. */
private class Pacing {
    private val effects = setOf(TransitionStyleRec.ECHO_OUT, TransitionStyleRec.LOOP_ROLL, TransitionStyleRec.REVERB_WASH,
        TransitionStyleRec.DROP_CUT, TransitionStyleRec.TEXTURE, TransitionStyleRec.BRAKE)
    private var last: Pair<Pair<String, String>, Boolean>? = null
    private var before = false

    @Synchronized fun allows(pair: Pair<String, String>): Boolean = last?.let { if (it.first == pair) !before else !it.second } ?: true
    @Synchronized fun note(style: TransitionStyleRec, pair: Pair<String, String>) {
        if (last?.first != pair) before = last?.second ?: false
        last = pair to (style in effects)
    }
}

/**
 * The song after this one. Its stream is found and stood ready with a plain join
 * at once; then, when both songs are whole, the pair is listened to and the mix
 * that comes of it takes the join's place.
 */
internal object NextSong {
    private val pacing = Pacing()
    /** One pair is studied at a time: two at once only heat the phone. */
    val turns = Mutex()
    private var studiedAhead: String? = null
    private var studiedAgain: Pair<String, String>? = null

    private fun plain(style: TransitionStyleRec, fade: Double, outgoing: Double, reason: String, apart: Boolean) = TransitionPlanRec(
        style = style, bassSwap = false, bassSwapFraction = 0.7, filterSweep = 0.0, vocalOverlap = 0.0, fadeSeconds = fade, oneAfterTheOther = apart,
        transitionEndSeconds = 0.0, cueSeconds = 0.0, playbackRate = 1.0, bedFraction = 0.0, bedGainDb = 0.0, dipDepth = 0.0, dipWidth = 0.0,
        postGlideSeconds = 0.0, outgoingDurationSeconds = outgoing, reason = reason,
    )

    fun prepare(generation: Long, revision: Long) {
        val player = Player
        val engine = player.engine ?: return
        val expected = player.loadedPath ?: return
        val now = player.current ?: return
        val gate = player.gate
        fun wanted(next: QueueEntry? = null) = player.playGeneration == generation && player.nextRevision == revision && player.current?.id == now.id &&
            (next == null || player.nextEntry?.id == next.id)

        // What stood ready before is not next any more.
        gate.submit(generation, revision) { engine.queueNextIfCurrent(com.bitchord.nativecore.LoadRequest("", "", "", 0.0, null, emptyMap(), 0u, null, null), expected) }

        val automix = player.automix && !player.karaoke
        if (player.repeat == RepeatMode.One && !player.automix) {
            val again = player.repeatable() ?: return
            player.armed(again)
            gate.submit(generation, revision) {
                engine.queueNextIfCurrent(player.request(now, again, 0.0, plain(TransitionStyleRec.GAPLESS, 0.0, player.duration, "repeat-one", false)), expected)
            }
            return
        }
        val next = player.nextEntry ?: return
        val itself = next.id == now.id
        val album = !itself && !player.shuffle && now.sameAlbum(next)
        val outgoing = if (player.duration > 0) player.duration else now.durationSeconds
        val pair = now.id to next.id
        val headers = player.loadedHeadersNow
        val fadeWish = PlatformSettings.getInt("crossfade_seconds", 0).toDouble()

        player.nextJob = player.scope.launch(Dispatchers.Default) {
            try {
                // The song that has just begun comes first: it is still arriving.
                // One with a better file to fetch and check needs the time, whenever this one is skipped.
                val settle = if (studiedAhead == next.id) 3.0 else if (!itself && withContext(Dispatchers.Main) { QualitySearch.wants(next) }) 4.0 else 15.0
                val until = System.currentTimeMillis() + 20_000
                while (System.currentTimeMillis() < until) {
                    val at = engine.positionSeconds()
                    if (at >= settle || outgoing > 0 && outgoing - at < 70) break
                    delay(1_000)
                }
                val source = (if (itself) player.repeatable() else null) ?: withContext(Dispatchers.IO) { Streams.resolve(next) }
                if (!withContext(Dispatchers.Main) { wanted(next).also { if (it) { player.origins[next.id] = source; player.armed(source); Streams.release(setOf(now.id, next.id)) } } }) return@launch
                val incoming = if (next.durationSeconds > 0) next.durationSeconds else source.seconds?.toDouble() ?: 0.0
                val safeFade = if (album) 4.0 else minOf(8.0, if (outgoing > 0) outgoing / 3 else 8.0, if (incoming > 0) incoming / 3 else 8.0)

                val safety = if (automix) constrainAutomixPlanForSources(
                    plain(TransitionStyleRec.EQUAL_POWER, minOf(5.0, safeFade), outgoing, "safety:", true), expected, source.source, outgoing, incoming) else null
                gate.perform(generation, revision) { engine.queueNextIfCurrent(player.request(next, source, 0.0, safety), expected) } ?: return@launch
                withContext(Dispatchers.Main) { if (wanted()) { if (safety != null) player.adopt(safety); if (!itself) { Lyrics.ahead(next); Lyrics.timeAhead(next, source.source, incoming); QualitySearch.lookAhead(next, source) } } }
                Regions.prepare(engine, expected, player.youtubeId(now))
                Regions.prepare(engine, source.source, player.youtubeId(next))
                if (!automix) return@launch

                // The study itself, which is the heavy part, keeps to when it was.
                delay(if (studiedAhead == next.id) 0 else ((19 - engine.positionSeconds()) * 1000).toLong().coerceIn(4_000, 15_000))
                var attempt = 0
                while (isActive) {
                    // Best when both are here whole; not later than there is time for.
                    while (!(Streams.settled(expected) && Streams.settled(source.source))) {
                        if (outgoing <= 0 || outgoing - engine.positionSeconds() < safeFade + 100) break
                        delay(2_000)
                    }
                    if (!withContext(Dispatchers.Main) { wanted(next) && player.loadedPath == expected }) { again(pair, revision); return@launch }
                    withContext(Dispatchers.Main) { Lyrics.sungLines(now.id)?.let { seedAutomixLyric(expected, it) }; Lyrics.sungLines(next.id)?.let { seedAutomixLyric(source.source, it) } }
                    val began = System.currentTimeMillis()
                    val raw = turns.withLock {
                        engine.planAutomix(expected, source.source, now.itemText, next.itemText, album, fadeWish, outgoing, incoming, headers, source.headers,
                            pacing.allows(pair), true)
                    }
                    val plan = constrainAutomixPlanForSources(raw, expected, source.source, outgoing, incoming)
                    Log.note("automix: planned in ${(System.currentTimeMillis() - began) / 100 / 10.0} s: ${plan.style}, cue ${plan.cueSeconds.toInt()} s, " +
                        "window ${plan.fadeSeconds.toInt()} s, end ${plan.transitionEndSeconds.toInt()} s. ${plan.reason}", next.id)
                    val queued = gate.perform(generation, revision) {
                        pacing.note(plan.style, pair)
                        engine.queueNextIfCurrent(player.request(next, source, plan.cueSeconds, plan), expected)
                    }
                    if (queued == null) { again(pair, revision); return@launch }
                    if (engine.pendingTrack()?.source == source.source) withContext(Dispatchers.Main) { if (wanted()) player.adopt(plan) }
                    if (Streams.settled(expected) && Streams.settled(source.source)) { ahead(engine, next, source, incoming, ::wanted); return@launch }
                    // Planned on a part of a song: once more when there is more of it.
                    val had = File(expected).length() to File(source.source).length()
                    val lead = maxOf(plan.fadeSeconds, safeFade) + 8
                    while (true) {
                        if (outgoing > 0 && outgoing - engine.positionSeconds() < lead) return@launch
                        delay(2_000)
                        if (Streams.settled(expected) && Streams.settled(source.source)) break
                        fun grew(path: String, from: Long) = File(path).length() - from >= maxOf(from / 4, 512 * 1024L)
                        if (grew(expected, had.first) || grew(source.source, had.second)) break
                    }
                    if (++attempt > 6) return@launch
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.note("next song not ready: ${(e as? StreamError)?.raw ?: e.message}", next.id)
                withContext(Dispatchers.Main) { if (wanted(next)) player.setAsideNext(next, e) }
            }
        }
    }

    /** The file under the plan was replaced while it was made: once more for the same two. */
    private suspend fun again(pair: Pair<String, String>, revision: Long) = withContext(Dispatchers.Main) {
        val player = Player
        if (player.nextRevision != revision || studiedAgain == pair || player.current?.id != pair.first || player.nextEntry?.id != pair.second ||
            player.duration - player.now() < 25) return@withContext
        studiedAgain = pair
        player.prepareNext()
    }

    /** With time to spare, the song after the next is fetched and studied too. */
    private suspend fun ahead(engine: PlayerEngine, next: QueueEntry, source: ResolvedSource, seconds: Double, wanted: (QueueEntry?) -> Boolean) {
        val player = Player
        val after = withContext(Dispatchers.Main) {
            val index = player.queue.indexOfFirst { it.id == next.id }
            if (player.repeat == RepeatMode.One || index < 0) null else player.queue.getOrNull(index + 1)
        } ?: return
        if (after.isLocal || studiedAhead == after.id || Prefs.string("automix_performance", "BALANCED") == "EFFICIENT" || NetworkState.metered || NetworkState.offline || player.away && Power.low) return
        while (engine.positionSeconds() < 50) delay(3_000)
        if (!withContext(Dispatchers.Main) { wanted(next) && player.duration - player.now() > 75 }) return
        val arriving = runCatching { withContext(Dispatchers.IO) { Streams.resolve(after) } }.getOrNull() ?: return
        withContext(Dispatchers.Main) { Streams.release(setOfNotNull(player.current?.id, next.id, after.id)) }
        while (!Streams.settled(arriving.source)) { delay(2_000); if (Streams.failed(arriving.source)) return }
        turns.withLock {
            engine.planAutomix(source.source, arriving.source, next.itemText, after.itemText, false, 0.0, seconds, after.durationSeconds, source.headers, arriving.headers, false, false)
        }
        studiedAhead = after.id
    }
}

/** Where a song's sound begins and ends, and what in it is not music. */
internal object Regions {
    private val done = HashSet<String>()

    suspend fun prepare(engine: PlayerEngine, path: String, videoId: String?) {
        if (!path.startsWith("/") || !Streams.settled(path) || path in done) return
        val trim = Player.automix || Prefs.bool("trim_edge_silence")
        val skip = Player.automix || Prefs.bool("skip_non_music")
        withContext(Dispatchers.IO) {
            val edges = if (trim) runCatching { detectPlaybackRegions(path, true) }.getOrNull() else null
            val apart = if (skip && videoId != null) notMusic(videoId) else emptyList()
            val regions = PlaybackRegions(edges?.audibleStartSeconds ?: 0.0, edges?.audibleEndSeconds, apart)
            runCatching { engine.setPlaybackRegions(path, regions) }
            if (done.size > 200) done.clear()
            done += path
        }
    }

    private val known = HashMap<String, List<PlaybackInterval>>()

    private suspend fun notMusic(videoId: String): List<PlaybackInterval> {
        if (!Regex("^[A-Za-z0-9_-]{11}$").matches(videoId)) return emptyList()
        known[videoId]?.let { return it }
        val answer = runCatching {
            Http.getRaw("https://sponsor.ajay.app/api/skipSegments", query = mapOf("videoID" to videoId, "categories" to "[\"music_offtopic\"]"), timeoutMillis = 6_000)
        }.getOrNull() ?: return emptyList()
        if (answer.status != 200 && answer.status != 404) return emptyList()
        val found = if (answer.status == 404) emptyList() else runCatching {
            val rows = JSONArray(answer.body)
            (0 until rows.length()).map { rows.getJSONObject(it) }.filter { it.optString("category") == "music_offtopic" && it.optString("actionType") == "skip" }
                .map { it.getJSONArray("segment") }.map { PlaybackInterval(it.getDouble(0), it.getDouble(1)) }.filter { it.endSeconds > it.startSeconds }.sortedBy { it.startSeconds }
        }.getOrDefault(emptyList())
        known[videoId] = found
        return found
    }
}
