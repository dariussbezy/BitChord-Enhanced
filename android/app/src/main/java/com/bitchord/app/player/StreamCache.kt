package com.bitchord.app.player

import com.bitchord.app.App
import com.bitchord.app.data.Prefs
import com.music.bitchord.data.settings.PlatformSettings
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Songs already heard, whole and on the phone, so that hearing them again costs nothing. */
object StreamCache {
    /** What stands beside a song's file and says it is complete, and what it is. */
    @Serializable
    data class Note(
        val id: String, val codec: String, val kbps: Int, val quality: String, val loudnessDb: Double? = null,
        val youtubeVideoId: String? = null, val seconds: Int? = null, val bytes: Long, val entry: QueueEntry? = null,
        /** A better copy from the listener's sources that was measured to be the same recording. */
        val verified: Boolean = false,
    )
    class Growing(val path: String, val kbps: Int, val quality: String, val youtubeVideoId: String?, val seconds: Int?, val loudnessDb: Double?)

    private const val DEFAULT_LIMIT = com.music.bitchord.data.settings.AppSettings.USUAL_CACHE_LIMIT_BYTES
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val folder: File by lazy { File(App.instance.filesDir, "songs").apply { mkdirs() } }
    private val growing = ConcurrentHashMap<String, Growing>()
    private val entries = ConcurrentHashMap<String, QueueEntry>()

    /** What was asked for when a song was fetched: a file for other wishes is not this one's. */
    val quality: String get() = listOf(
        Prefs.string("audio_quality_wifi", "LOSSLESS"), Prefs.string("audio_quality_cellular", "LOSSLESS"),
        Prefs.bool("prefer_music_only"), Prefs.string("ytm_codec_preference", "AUTO"),
    ).joinToString("|")

    private fun compatible(saved: String, now: String): Boolean = saved.split('|').drop(2) == now.split('|').drop(2)

    var limit: Long
        get() = PlatformSettings.getLong("audio_cache_limit_bytes", DEFAULT_LIMIT)
        set(value) { Prefs.put("audio_cache_limit_bytes", value); scope.launch { trim() } }

    private fun name(id: String): String =
        MessageDigest.getInstance("SHA-256").digest(id.encodeToByteArray()).joinToString("") { "%02x".format(it) }.take(40)

    private fun note(file: File): Note? = runCatching { json.decodeFromString<Note>(file.readText()) }.getOrNull()
    private fun songOf(note: File) = File(note.path.removeSuffix(".json"))

    private const val BETTER = "#better"

    /** The better copy of [id], once it has been checked. */
    private fun better(id: String): String? = folder.listFiles { f -> f.name.startsWith(name(id + BETTER)) && f.name.endsWith(".json") }.orEmpty().firstNotNullOfOrNull { file ->
        val song = songOf(file)
        note(file)?.takeIf { it.verified && compatible(it.quality, quality) && song.length() == it.bytes }?.let { file.setLastModified(System.currentTimeMillis()); song.path }
    }

    /** From now on the song at [path] is what plays for [id]. */
    suspend fun verified(id: String, path: String) = withContext(Dispatchers.IO) {
        val bytes = File(path).length()
        // It is put away just after its last byte came.
        repeat(20) {
            for (file in folder.listFiles { f -> f.name.startsWith(name(id + BETTER)) && f.name.endsWith(".json") }.orEmpty()) {
                val note = note(file) ?: continue
                if (note.bytes == bytes) { FileShift.carry(path, songOf(file).path); file.writeText(json.encodeToString(Note.serializer(), note.copy(verified = true))); return@withContext }
            }
            kotlinx.coroutines.delay(500)
        }
    }

    /** The file to play [id] from, if there is one that will do. */
    suspend fun path(id: String, allowGrowing: Boolean = true, onlyOriginal: Boolean = false): String? = withContext(Dispatchers.IO) {
        if (!onlyOriginal) better(id)?.let { return@withContext it }
        if (allowGrowing) growing[id]?.let { now ->
            if (compatible(now.quality, quality) && File(now.path).exists() && !File(now.path + ".failed").exists() &&
                (!onlyOriginal || now.youtubeVideoId == id)) return@withContext now.path
        }
        for (file in folder.listFiles { f -> f.name.startsWith(name(id)) && f.name.endsWith(".json") }.orEmpty()) {
            val note = note(file) ?: continue
            val song = songOf(file)
            if (note.id == id && compatible(note.quality, quality) && song.length() == note.bytes && (!onlyOriginal || note.youtubeVideoId == id)) {
                file.setLastModified(System.currentTimeMillis())
                return@withContext song.path
            }
        }
        null
    }

    fun noteAt(path: String): Note? = File("$path.json").takeIf { it.exists() }?.let(::note)

    fun begin(id: String, now: Growing) { growing[id] = now }
    fun drop(id: String, path: String) { if (growing[id]?.path == path) growing.remove(id) }
    fun growingAt(id: String): Growing? = growing[id]

    /** Keeps a song that has arrived whole. */
    suspend fun store(id: String, path: String, codec: String, kbps: Int, quality: String, loudnessDb: Double?, youtubeVideoId: String?, seconds: Int?) =
        withContext(Dispatchers.IO) {
            val from = File(path)
            val to = File(folder, name(id) + "." + from.extension)
            runCatching {
                // A second name for the same bytes: whoever is reading the first keeps reading.
                to.delete()
                runCatching { java.nio.file.Files.createLink(to.toPath(), from.toPath()) }.getOrElse { from.copyTo(to, overwrite = true) }
                FileShift.carry(path, to.path)
                File(to.path + ".json").writeText(json.encodeToString(Note.serializer(),
                    Note(id, codec, kbps, quality, loudnessDb, youtubeVideoId, seconds, to.length(), entries[id.substringBefore('#')])))
                drop(id, path)
                trim()
            }
        }

    /** Whose song it is, for the list of saved ones. */
    fun remember(entry: QueueEntry) {
        if (entry.isLocal) return
        entries[entry.id] = entry
    }

    class Saved(val note: Note, val path: String, val at: Long)

    suspend fun saved(): List<Saved> = withContext(Dispatchers.IO) {
        folder.listFiles { f -> f.name.endsWith(".json") }.orEmpty().mapNotNull { file ->
            note(file)?.takeIf { songOf(file).exists() }?.let { Saved(it.copy(id = it.id.substringBefore('#')), songOf(file).path, file.lastModified()) }
        }.sortedByDescending { it.at }.distinctBy { it.note.id }
    }

    suspend fun size(): Long = withContext(Dispatchers.IO) { folder.listFiles().orEmpty().sumOf { it.length() } }

    suspend fun forget(id: String) = withContext(Dispatchers.IO) {
        growing.remove(id)
        folder.listFiles { f -> f.name.startsWith(name(id)) || f.name.startsWith(name(id + BETTER)) }.orEmpty().forEach { it.delete() }
    }

    suspend fun clear() = withContext(Dispatchers.IO) { folder.listFiles().orEmpty().forEach { it.delete() } }

    /** The songs heard longest ago make room. */
    private fun trim() {
        val notes = folder.listFiles { f -> f.name.endsWith(".json") }.orEmpty().sortedBy { it.lastModified() }
        var total = folder.listFiles().orEmpty().sumOf { it.length() }
        for (file in notes) {
            if (total <= limit) break
            val song = songOf(file)
            total -= song.length() + file.length()
            song.delete(); File(song.path + ".shift").delete()
            file.delete()
        }
    }
}
