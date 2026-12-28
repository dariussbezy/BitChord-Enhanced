package com.bitchord.app.player

import com.bitchord.app.data.Files
import com.bitchord.app.data.Prefs
import com.bitchord.nativecore.rankAutomixCandidates
import com.music.bitchord.data.innertube.Innertube
import com.music.bitchord.data.innertube.InnertubeParser
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.PlatformSettings
import com.music.bitchord.playback.QueueBuilderBridge
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer

/** What plays when the list is over, and the order the list is played in. */
object Autoplay {
    private var filledFor: String? = null
    private var filling: Job? = null
    private var ordering: Job? = null
    private val settled = HashSet<String>()
    private var away: Pair<String?, List<QueueEntry>>? = null

    /** Adds songs like the one playing after the list, when few are left. */
    fun fill(force: Boolean) {
        val player = Player
        if (!player.autoplay || player.repeat == RepeatMode.All || !NetworkState.connected || NetworkState.offline) return
        val now = player.current ?: return
        val id = player.youtubeId(now) ?: return
        val room = QueuePolicy.fillRoom(player.queue, player.playingIndex)
        if (room <= 0) return
        if (!force && player.queue.size - player.playingIndex - 1 >= QueuePolicy.REFILL_BELOW) return
        val key = "$id|${player.playGeneration}|${player.queueRevision}"
        if (key == filledFor && filling?.isActive == true) return
        filledFor = key
        filling?.cancel()
        filling = player.scope.launch {
            val songs = try {
                withContext(Dispatchers.IO) { InnertubeParser.parseWatchQueue(Innertube.next(id)).filterNot { it.isVideo } }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.note("autoplay: ${e.message}", id); return@launch }
            if (player.current?.id != now.id) return@launch
            // The queue's own rules leave out what is there already, under any title, and what was heard today.
            val list = ListSerializer(Song.serializer())
            val room = maxOf(QueuePolicy.fillRoom(player.queue, player.playingIndex), QueuePolicy.REFILL_BELOW)
            val extras = Files.json.decodeFromString(list, QueueBuilderBridge.extendJson(Files.json.encodeToString(list, player.queue.map { it.song() }),
                Files.json.encodeToString(list, songs), room)).map { QueueEntry.from(it).copy(fromAutoplay = true) }
            if (extras.isEmpty()) return@launch
            val scores = player.tasteScores(extras)
            player.setQueue(player.queue + QueuePolicy.ranked(extras.indices.toList(), scores).map { extras[it] })
            sequence()
        }
    }

    /** Repeating the list leaves out what AutoPlay added; it comes back afterwards. */
    fun putAway() {
        val player = Player
        val gone = player.queue.filterIndexed { i, entry -> i > player.playingIndex && entry.fromAutoplay }
        if (gone.isEmpty()) return
        away = player.current?.id to gone
        player.setQueue(player.queue.filterIndexed { i, entry -> i <= player.playingIndex || !entry.fromAutoplay })
    }

    fun bringBack() {
        val (seed, songs) = away ?: return
        away = null
        val player = Player
        if (!player.autoplay || player.current?.id != seed) return
        val present = player.queue.map { it.id }.toSet()
        player.setQueue(player.queue + songs.filter { it.id !in present })
    }

    /** Puts the songs that are on the phone already in the order they mix best. */
    fun sequence() {
        val player = Player
        ordering?.cancel()
        val now = player.current ?: return
        val path = player.loadedPath ?: return
        if (!player.sequencing) return
        val before = player.queue
        val index = player.playingIndex
        val list = QueuePolicy.upcoming(before, index, QueuePolicy.Tier.Context).filter { it > index + QueuePolicy.COMMITTED_ROWS }.take(QueuePolicy.SEQUENCING_ROWS)
        val extras = QueuePolicy.upcoming(before, index, QueuePolicy.Tier.Autoplay).filter { it > index + QueuePolicy.COMMITTED_ROWS && before[it].id !in settled }.take(12)
        if (list.size < 2 && extras.size < 2) return
        val fade = PlatformSettings.getInt("crossfade_seconds", 0).toDouble()
        val light = Prefs.string("automix_performance", "BALANCED") == "EFFICIENT"
        ordering = player.scope.launch(Dispatchers.Default) {
            delay(6_000)
            suspend fun file(entry: QueueEntry) = (if (entry.isLocal) entry.source else StreamCache.path(entry.id, allowGrowing = false))?.takeIf { File(it).exists() }
            suspend fun rank(from: String, words: String, rows: List<Triple<Int, String, String>>): List<Int> = NextSong.turns.withLock {
                rankAutomixCandidates(from, rows.map { it.second }, words, rows.map { it.third }, fade, light, 0u).map { it.toInt() }.filter { it in rows.indices }
            }
            val left = list.mapNotNull { row -> file(before[row])?.let { Triple(row, it, before[row].itemText) } }.toMutableList()
            val chain = mutableListOf<Int>()
            var from = path; var words = now.itemText
            while (left.size > 1) {
                val best = rank(from, words, left).firstOrNull() ?: break
                val chosen = left.removeAt(best)
                chain += chosen.first; from = chosen.second; words = chosen.third
            }
            chain += left.map { it.first }
            val some = extras.mapNotNull { row -> file(before[row])?.let { Triple(row, it, before[row].itemText) } }
            val fits = if (some.size > 1) rank(path, now.itemText, some).mapIndexed { place, at -> some[at].first to 1 - place / (some.size - 1.0) }.toMap() else emptyMap()
            withContext(Dispatchers.Main) {
                if (player.queue !== before || player.playingIndex != index) return@withContext
                settled += extras.map { before[it].id }
                var ordered = QueuePolicy.replacing(before, chain.sorted(), chain.map { before[it] })
                ordered = QueuePolicy.replacing(ordered, extras, QueuePolicy.ranked(extras, player.tasteScores(before, fits)).map { before[it] })
                if (ordered != before) player.setQueue(ordered)
            }
        }
    }
}
