package com.bitchord.app.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.bitchord.nativecore.alignVersions
import com.music.bitchord.data.playback.OriginalVersion
import com.music.bitchord.data.sources.SourceResolver
import com.music.bitchord.data.sources.StreamFormat
import com.music.bitchord.data.sources.TrackMatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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

    fun lookAhead(entry: QueueEntry, source: ResolvedSource) = Unit

    fun look(entry: QueueEntry, byHand: Boolean = false) {
        val id = entry.videoId ?: return
        if (!entry.source.startsWith("yt:") || OriginalVersion.isPinned(id) || !NetworkState.connected || NetworkState.offline || !Sources.canImprove) return
        if (byHand) tried -= entry.id
        val playing = Player.origins[entry.id]
        if (playing?.origin == ResolvedSource.Origin.Substitute || playing?.origin == ResolvedSource.Origin.Local || !tried.add(entry.id)) return
        job?.cancel()
        searching = entry.id
        job = Player.scope.launch {
            try { withTimeoutOrNull(240_000) { search(entry) } } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.note("no better copy: ${e.message}", entry.id) }
            finally { if (searching == entry.id) searching = null }
        }
    }

    private suspend fun search(entry: QueueEntry) {
        val player = Player
        delay(2_000)
        val seconds = player.duration.toInt().takeIf { it > 0 } ?: return
        val now = player.nerd ?: return
        val playing = StreamFormat(now.codec, now.kbps.toInt().takeIf { it > 0 })
        val target = TrackMatcher.Target(entry.title, entry.artist, seconds, entry.albumName, entry.isExplicit, entry.isVideo)
        val better = withContext(Dispatchers.IO) { SourceResolver.upgradeFor(target, playing, null) } ?: return
        if (better.durationSec != null && !SourceResolver.sameRecordingAs(better.durationSec, seconds)) return
        Log.note("a better copy: ${better.format.codec} ${better.format.kbps ?: ""}", entry.id)
        val source = Streams.improve(entry, better) ?: return
        while (!Streams.settled(source.source)) { if (Streams.failed(source.source) || player.current?.id != entry.id) return; delay(1_000) }
        // It has to be the same recording, measured, not named.
        val original = player.loadedPath ?: return
        val same = if (Streams.settled(original)) withContext(Dispatchers.Default) { NextSong.turns.tryLock().let { mine -> try { alignVersions(original, source.source) } finally { if (mine) NextSong.turns.unlock() } } }?.confident ?: false else true
        if (!same) { Log.note("the other copy is not the same recording", entry.id); return }
        if (player.current?.id != entry.id || player.duration - player.now() < 15) return
        if (player.swapTo(entry, source, player.now(), 0.35)) {
            upgraded = entry.id
            delay(6_000)
            if (upgraded == entry.id) upgraded = null
        }
    }
}
