package com.bitchord.app.player

import com.bitchord.app.App
import com.bitchord.app.data.Files
import com.bitchord.app.data.Prefs
import com.music.bitchord.data.lyrics.LyricLineDto
import com.music.bitchord.data.lyrics.LyricsBridge
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/** The times found for the words of songs, kept so that a song is listened to once. */
object LyricTimes {
    /** 2: what was not heard in a song is paced slower. 3: lines are held near their own times, and second voices have times. */
    private const val VERSION = 3
    private const val KEPT = 1_200
    private val folder by lazy { File(App.instance.cacheDir, "lyric-times").apply { mkdirs() } }
    private fun <V> few() = object : LinkedHashMap<String, V>(24, 0.75f, true) { override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, V>) = size > 24 }
    private val values = few<List<LyricLineDto>>()
    private val finished = few<Finished>()
    private val lines = ListSerializer(LyricLineDto.serializer())

    @Serializable
    class Finished(val label: String?, val seconds: Double, val timed: Int, val total: Int, val lines: List<LyricLineDto>,
        val id: String? = null, val title: String? = null, val artist: String? = null, val art: String? = null)

    class Saved(val file: File, val song: Finished) { val date = file.lastModified(); val bytes = file.length() }

    private fun hash(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    private fun file(key: String) = File(folder, "$key.json")

    /** The same words with the same times, for a recording as long, are the same work. */
    fun key(song: String, provider: String?, seconds: Double, lyric: List<LyricLineDto>): String {
        fun describe(line: LyricLineDto): String = "${line.timeMs}|${line.sungUntilMs ?: -1}|${line.text}\u001F" + line.words.joinToString("\u001F") { "${it.startMs}|${it.endMs}|${it.text}" } + (line.background?.let(::describe) ?: "")
        return hash("$VERSION|$song|${provider.orEmpty()}|${Math.round(seconds)}\u001F" + lyric.joinToString("\u001F", transform = ::describe))
    }
    fun value(key: String): List<LyricLineDto>? = values[key] ?: Files.read(file(key), lines)?.also { values[key] = it }
    fun insert(lyric: List<LyricLineDto>, key: String) { values[key] = lyric; Files.write(file(key), lines, lyric) }

    private fun track(id: String, settings: String) = "track-" + hash("$VERSION|$id|$settings")
    fun finished(id: String, settings: String): Finished? {
        val key = track(id, settings)
        return finished[key] ?: Files.read(file(key), Finished.serializer())?.also { finished[key] = it }
    }
    fun finish(done: Finished, settings: String) {
        val key = track(done.id ?: return, settings)
        finished[key] = done
        Files.write(file(key), Finished.serializer(), done)
        prune()
    }
    fun forget(id: String, settings: String) { val key = track(id, settings); finished.remove(key); file(key).delete() }

    suspend fun saved(): List<Saved> = withContext(Dispatchers.IO) {
        folder.listFiles().orEmpty().filter { it.name.startsWith("track-") && it.name.endsWith(".json") }
            .mapNotNull { file -> Files.read(file, Finished.serializer())?.let { Saved(file, it) } }.sortedByDescending { it.date }
    }
    suspend fun delete(song: Saved) {
        values.clear(); finished.clear()
        song.song.id?.let(LyricListener::forget)
        withContext(Dispatchers.IO) {
            song.file.delete()
            val words = song.song.lines.map { it.text }.filter { it.isNotEmpty() }
            for (file in folder.listFiles().orEmpty()) if (!file.name.startsWith("track-") && Files.read(file, lines)?.map { it.text }?.filter { it.isNotEmpty() } == words) file.delete()
        }
    }
    suspend fun deleteAll() {
        values.clear(); finished.clear()
        withContext(Dispatchers.IO) { HearingStore.removeAll(); folder.listFiles().orEmpty().forEach { it.delete() } }
    }

    private var counted = 0
    private fun prune() {
        if (counted++ % 20 != 0) return
        val files = folder.listFiles().orEmpty()
        if (files.size > KEPT) files.sortedBy { it.lastModified() }.take(files.size - KEPT).forEach { it.delete() }
    }
}

/** Lyrics that turned out to be another song's: their source is not asked for this one again. */
object LyricsSetAside {
    private const val KEY = "lyrics_set_aside_songs"
    private val lyrics = HashMap<String, HashMap<String, List<LyricLineDto>>>()
    private var entries: List<Pair<String, String>>
        get() = Prefs.string(KEY).lines().mapNotNull { line -> line.split('\t').takeIf { it.size == 2 }?.let { it[0] to it[1] } }
        set(value) = Prefs.put(KEY, value.takeLast(400).joinToString("\n") { "${it.first}\t${it.second}" })

    fun sources(id: String): List<String> = entries.filter { it.first == id }.map { it.second }
    fun lines(id: String, source: String): List<LyricLineDto>? = lyrics[id]?.get(source)

    fun add(lines: List<LyricLineDto>, label: String?, id: String): Boolean {
        val source = label?.let(LyricsBridge::titleMatchedSource) ?: return false
        if (Prefs.string("lyrics_choice_$id") == source) return false
        // Two sources with the same words are not both wrong.
        if (lyrics[id]?.any { it.key != source && LyricsBridge.sameWords(it.value, lines) } == true) { forget(id); return false }
        lyrics.getOrPut(id) { HashMap() }[source] = lines
        entries = entries - (id to source) + (id to source)
        return true
    }
    private fun forget(id: String) { lyrics.remove(id); entries = entries.filter { it.first != id } }
}
