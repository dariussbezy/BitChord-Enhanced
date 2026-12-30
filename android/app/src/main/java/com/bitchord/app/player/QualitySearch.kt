package com.bitchord.app.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.bitchord.nativecore.sameRecording
import com.music.bitchord.data.playback.OriginalVersion
import com.music.bitchord.data.sources.SourceResolver
import com.music.bitchord.data.sources.SourceResolverBridge
import com.music.bitchord.data.sources.SourceStream
import com.music.bitchord.data.sources.StreamFormat
import com.music.bitchord.data.sources.TrackMatcher
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Looks in the listener's sources for a better file of the song playing, and puts it in under it. */
object QualitySearch {
    /** The song a search runs for. */
    var searching by mutableStateOf<String?>(null); private set
    /** The song that has just been given a better file. */
    var upgraded by mutableStateOf<String?>(null); private set
    private val tried = HashSet<String>()
    private var job: Job? = null
    private var ahead: Job? = null
    /** Better files found and checked before their song began. */
    private val ready = LinkedHashMap<String, ResolvedSource>()

    private fun may(entry: QueueEntry): Boolean {
        val id = entry.videoId ?: return false
        return entry.source.startsWith("yt:") && !entry.isVideo && !OriginalVersion.isPinned(id) && NetworkState.connected && !NetworkState.offline && Sources.canImprove
    }
    private fun good(origin: ResolvedSource.Origin?) = origin == ResolvedSource.Origin.Substitute || origin == ResolvedSource.Origin.Local

    /** Whether a better file of this song is going to be looked for, which takes a while to arrive. */
    fun wants(entry: QueueEntry) = may(entry) && entry.id !in ready && entry.id !in tried

    /** The next song is looked for while this one plays, so that it is at its best from its first seconds. */
    fun lookAhead(entry: QueueEntry, source: ResolvedSource) {
        if (!may(entry) || good(source.origin) || entry.id in ready || entry.id in tried) return
        if (ahead?.isActive == true) ahead?.cancel()
        ahead = Player.scope.launch {
            try {
                val seconds = (source.seconds ?: entry.durationSeconds.toInt()).takeIf { it > 0 } ?: return@launch
                // The one playing is looked for first.
                while (searching != null) delay(2_000)
                val found = withContext(Dispatchers.IO) { withTimeoutOrNull(30_000) { SourceResolver.upgradeFor(target(entry, seconds), StreamFormat(source.codec, source.kbps.takeIf { it > 0 }), null) } } ?: return@launch
                val better = checked(entry, source.source, seconds, found) { true } ?: return@launch
                while (ready.size >= 3) ready.remove(ready.keys.first())
                ready[entry.id] = better
            } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.note("no better copy ahead: ${e.message}", entry.id) }
        }
    }

    fun look(entry: QueueEntry, byHand: Boolean = false) {
        if (!may(entry)) return
        if (byHand) { tried -= entry.id; ready -= entry.id }
        if (good(Player.origins[entry.id]?.origin) || !tried.add(entry.id)) return
        job?.cancel()
        searching = entry.id
        job = Player.scope.launch {
            try { withTimeoutOrNull(240_000) { search(entry, byHand) } } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.note("no better copy: ${e.message}", entry.id) }
            finally { if (searching == entry.id) searching = null }
        }
    }

    private fun target(entry: QueueEntry, seconds: Int) = TrackMatcher.Target(entry.title, entry.artist, seconds, entry.albumName, entry.isExplicit, entry.isVideo)

    private suspend fun search(entry: QueueEntry, byHand: Boolean) {
        val player = Player
        ready.remove(entry.id)?.takeIf { File(it.source).exists() && !Streams.failed(it.source) }?.let { better ->
            // A mix still running is left to end first.
            repeat(60) { if (player.current?.id != entry.id) return; if (put(entry, better)) return; delay(500) }
        }
        delay(2_000)
        val seconds = player.duration.toInt().takeIf { it > 0 } ?: return
        val now = player.nerd ?: return
        val playing = StreamFormat(now.codec, now.kbps.toInt().takeIf { it > 0 })
        if (byHand) SourceResolverBridge.refreshPlaybackSources()
        val found = withContext(Dispatchers.IO) { SourceResolver.upgradeFor(target(entry, seconds), playing, null) } ?: return
        val better = checked(entry, player.loadedPath ?: return, seconds, found) { player.current?.id == entry.id } ?: return
        // A rest or a passage too quiet gives nothing to lay the two together by: a later moment will do.
        repeat(4) {
            if (player.current?.id != entry.id || player.duration - player.now() < 15) return
            if (put(entry, better)) return
            delay(4_000)
        }
        Log.note("the better copy could not be put in", entry.id)
    }

    private suspend fun put(entry: QueueEntry, better: ResolvedSource): Boolean {
        if (!Player.swapTo(entry, better, Player.now(), 0.35)) return false
        Log.note("upgraded to ${better.codec?.uppercase() ?: "FLAC"}${if (better.lossless) " · lossless" else ""} in place", entry.id)
        upgraded = entry.id
        Player.scope.launch { delay(6_000); if (upgraded == entry.id) upgraded = null }
        return true
    }

    /**
     * The whole of the copy that was [found], once it has been measured against the
     * song itself: a name and a length do not make it the same recording.
     */
    private suspend fun checked(entry: QueueEntry, original: String, seconds: Int, found: SourceStream, wanted: () -> Boolean): ResolvedSource? {
        if (found.durationSec != null && !SourceResolver.sameRecordingAs(found.durationSec, seconds)) return null
        Log.note("a better copy: ${found.format.summary}", entry.id)
        val better = Streams.improve(entry, found) ?: return null
        for (path in listOf(better.source, original)) while (!Streams.settled(path)) { if (Streams.failed(path) || !wanted()) return null; delay(1_000) }
        if (Streams.failed(better.source)) return null
        val told = withContext(Dispatchers.Default) { NextSong.turns.withLock { sameRecording(original, better.source) } }
        Log.note(if (told == null) "the other copy could not be compared" else "the other copy: same=%b distance=%.3f worst=%.3f offset=%.2f s".format(java.util.Locale.ROOT, told.same, told.distance, told.worst, told.offset), entry.id)
        if (told?.same != true) return null
        // A source's word is not the file's.
        if (better.lossless) {
            val held = withContext(Dispatchers.IO) { runCatching { Player.engine?.verifyAudioSource(better.source, null) }.getOrNull() }
            if (held?.format?.losslessPcm != true) { Log.note("the other copy was said to be lossless, holds ${held?.format?.codec ?: "nothing that can be read"}", entry.id); return null }
        }
        if (!FileShift.add(told.offset, better.source)) { Log.note("the other copy begins at another place of the song", entry.id); return null }
        // Next time it plays from its first second.
        Player.scope.launch { StreamCache.verified(entry.id, better.source) }
        return better
    }

    /** The best copy of a song that is to be kept, beside the one at [original]. Null when that one is it. */
    suspend fun forKeeping(entry: QueueEntry, original: ResolvedSource, wanted: () -> Boolean): ResolvedSource? {
        if (!may(entry) || good(original.origin)) return null
        val seconds = (original.seconds ?: entry.durationSeconds.toInt()).takeIf { it > 0 } ?: return null
        return try {
            val found = withContext(Dispatchers.IO) { withTimeoutOrNull(60_000) { SourceResolver.forDownload(target(entry, seconds)) } } ?: return null
            withTimeoutOrNull(600_000) { checked(entry, original.source, seconds, found, wanted) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.note("no better copy to keep: ${e.message}", entry.id); null }
    }
}
