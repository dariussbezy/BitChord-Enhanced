package com.bitchord.app.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.bitchord.app.data.Downloads
import com.bitchord.app.data.Files
import com.bitchord.app.ui.kit.Toast
import com.bitchord.app.ui.kit.tr
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import com.bitchord.nativecore.TempoKeyRec
import com.bitchord.nativecore.mixFriendlyOrder
import com.bitchord.nativecore.trackTempoKey

/** Songs one after the other as their tempo and key go together; what was measured once is kept. */
object TempoOrder {
    const val MOST = 200
    @Serializable private class Fact(val bpm: Double, val key: String? = null)
    private val kind = kotlinx.serialization.builtins.MapSerializer(kotlinx.serialization.serializer<String>(), Fact.serializer())
    private val facts by lazy { HashMap(Files.read("tempo-library.json", kind).orEmpty()) }
    /** How many are measured, of how many; null when it rests. */
    var progress by mutableStateOf<Pair<Int, Int>?>(null); private set

    /** The order, and how many could not be measured. */
    suspend fun order(songs: List<QueueEntry>, keepFirst: Boolean): Pair<List<Int>, Int>? {
        if (progress != null) return null
        val measured = songs.take(MOST)
        progress = 0 to measured.size
        return try {
            val heard = measured.mapIndexed { i, song -> val fact = facts[song.id] ?: measure(song); progress = i + 1 to measured.size; TempoKeyRec(fact?.bpm ?: 0.0, fact?.key) }
            Files.write("tempo-library.json", kind, facts)
            val order = withContext(Dispatchers.Default) { mixFriendlyOrder(heard, keepFirst).map { it.toInt() } }
            order + (measured.size until songs.size) to heard.count { it.bpm <= 0 } + songs.size - measured.size
        } finally { progress = null }
    }

    private suspend fun measure(song: QueueEntry): Fact? {
        val path = path(song) ?: return null
        val heard = withContext(Dispatchers.Default) { runCatching { trackTempoKey(path, song.durationSeconds) }.getOrNull() } ?: return null
        return Fact(heard.bpm, heard.camelotKey).also { facts[song.id] = it }
    }
    /** Only a file already on the phone, or one that a network without a limit can bring. */
    private suspend fun path(song: QueueEntry): String? {
        if (song.isLocal && File(song.source).exists()) return song.source
        Downloads.playable(song, false)?.source?.takeIf { it.startsWith("/") }?.let { return it }
        StreamCache.path(song.id, allowGrowing = false)?.let { return it }
        if (!NetworkState.connected || NetworkState.metered) return null
        val path = try { Streams.resolve(song).source } catch (e: CancellationException) { throw e } catch (_: Exception) { return null }
        if (!path.startsWith("/")) return null
        repeat(200) { if (Streams.settled(path)) return path.takeIf { File(it).exists() }; if (Streams.failed(path)) return null; delay(300) }
        return null
    }

    suspend fun play(songs: List<QueueEntry>, title: String, id: String) {
        val (order, unknown) = order(songs, false) ?: return
        if (order.isEmpty()) return
        Player.play(order.map { songs[it] }, 0, title, id, shuffled = false)
        Toast.queue(if (unknown == 0) tr("Playing by tempo and key") else tr("Playing by tempo and key. %@ couldn't be measured and come last.", unknown))
    }
}
