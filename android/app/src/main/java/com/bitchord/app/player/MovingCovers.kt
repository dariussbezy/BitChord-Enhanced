package com.bitchord.app.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.bitchord.app.data.Files
import com.bitchord.app.data.Prefs
import com.music.bitchord.data.canvas.CanvasBridge
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.max
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.Serializable

/** The cover of a song as a short picture that moves, where one of the catalogues has it. */
object MovingCovers {
    @Serializable
    class Clip(val url: String, val source: String = "", val fallbackUrl: String? = null, val squareUrl: String? = null, val backdropUrl: String? = null,
        val candidateTitle: String? = null, val candidateArtist: String? = null, val candidateAlbum: String? = null, val candidateDurationMs: Long? = null) {
        val square: String get() = squareUrl ?: url
        val backdrop: String get() = backdropUrl ?: url
    }

    /** For the song playing. */
    var clip by mutableStateOf<Clip?>(null); private set
    private var of: String? = null
    private var job: Job? = null
    private val none = HashMap<String, Long>()

    fun start() { Player.hooks.songChanged += { look(it) } }
    /** A switch for them was moved, or the network is another. */
    fun again() { of = null; look(Player.current) }

    private fun look(entry: QueueEntry?) {
        val key = entry?.let { "${it.title.trim().lowercase()}|${it.artist.trim().lowercase()}" }
        if (key == of) return
        of = key
        job?.cancel()
        clip = null
        if (entry == null || key == null || !NetworkState.canvasAllowed || !NetworkState.connected || entry.isLocal && entry.id == entry.source) return
        if ((none[key] ?: 0) > System.currentTimeMillis()) return
        job = Player.scope.launch {
            // Nobody waits for it, and a list being skipped through needs none.
            delay(700)
            val found = lookup { CanvasBridge.lookup(entry.title, entry.artist, Player.current?.albumName ?: entry.albumName, it) }?.takeIf { fits(entry, it) }
            if (of != key) return@launch
            if (found == null) { if (none.size > 300) none.clear(); none[key] = System.currentTimeMillis() + 6 * 3_600_000 } else Log.note("cover: animated artwork from ${found.source}", entry.id)
            clip = found
        }
    }

    suspend fun album(title: String, artist: String): Clip? = if (!NetworkState.canvasAllowed) null else lookup { CanvasBridge.lookupAlbum(title, artist, it) }

    private suspend fun lookup(ask: (CanvasBridge.CanvasCallback) -> Unit): Clip? = suspendCancellableCoroutine { wait ->
        ask { json -> if (wait.isActive) wait.resume(json?.let { runCatching { Files.json.decodeFromString(Clip.serializer(), it) }.getOrNull() }?.takeIf { it.url.startsWith("https://") }) }
    }

    private val versions = listOf("live", "remix", "acoustic", "instrumental", "sped up", "slowed", "karaoke")
    private fun versionOf(title: String) = title.lowercase().let { text -> versions.filter { Regex("\\b$it\\b").containsMatchIn(text) }.toSet() }

    /** The catalogues match names; another version of the song has another picture. */
    internal fun fits(entry: QueueEntry, clip: Clip): Boolean {
        if (clip.candidateTitle != null && versionOf(clip.candidateTitle) != versionOf(entry.title)) return false
        val want = entry.durationSeconds; val got = (clip.candidateDurationMs ?: 0) / 1000.0
        return want <= 0 || got <= 0 || abs(want - got) <= max(10.0, want * 0.05)
    }

    var on: Boolean get() = Prefs.bool("animated_canvas", true); set(value) { Prefs.put("animated_canvas", value); again() }
}
