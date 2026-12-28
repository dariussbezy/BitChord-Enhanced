package com.bitchord.app.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.bitchord.app.player.Player
import com.bitchord.app.player.QueueEntry
import com.bitchord.app.ui.kit.tr
import com.music.bitchord.data.webdav.WebDavBridge
import java.io.File
import java.io.IOException
import java.text.Normalizer
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody

/** The music on a WebDAV share: a Nextcloud, a NAS, a web server. */
object WebDav {
    enum class State { NotSet, Loading, Empty, Loaded, Failed }
    class Album(val name: String?, val cover: String?, val songs: List<QueueEntry>)

    var state by mutableStateOf(State.NotSet); private set
    var problem by mutableStateOf<String?>(null); private set
    var albums by mutableStateOf<List<Album>>(emptyList()); private set
    /** Read by a page, it draws that page again once the share is another. */
    var configured by mutableStateOf(WebDavBridge.isConfigured()); private set
    val count get() = albums.sumOf { it.songs.size }
    val subtitle: String get() { configured; val url = WebDavBridge.url(); val who = WebDavBridge.username(); return if (url.isEmpty()) tr("Not set up") else if (who.isEmpty()) url else "$url · $who" }
    private var job: Job? = null
    private var of: String? = null

    fun load(force: Boolean = false) {
        configured = WebDavBridge.isConfigured()
        if (!configured) { job?.cancel(); state = State.NotSet; albums = emptyList(); of = null; return }
        val url = WebDavBridge.url()
        if (!force && of == url && state != State.Failed) return
        of = url
        job?.cancel()
        state = State.Loading
        job = Player.scope.launch {
            try {
                val songs = withContext(Dispatchers.IO) { WebDavBridge.library() }
                val found = withContext(Dispatchers.Default) {
                    songs.groupBy { it.albumName.orEmpty() }.toSortedMap(Natural).values.map { all ->
                        // Without a picture beside it, the one inside the first song's file.
                        val cover = all.firstNotNullOfOrNull { it.thumbnailUrl }
                        Album(all.first().albumName, cover ?: all.firstNotNullOfOrNull { it.localPath }?.let { INSIDE + it }, all.sortedWith { a, b -> Natural.compare(a.title, b.title) }.map { song -> QueueEntry.from(song).let { if (it.thumbnailUrl == null) it.copy(thumbnailUrl = cover ?: (INSIDE + it.source)) else it } })
                    }
                }
                albums = found; problem = null; state = if (found.isEmpty()) State.Empty else State.Loaded
            } catch (e: CancellationException) { throw e } catch (e: Exception) { albums = emptyList(); problem = said(e); state = State.Failed }
        }
    }

    suspend fun test(url: String, user: String, password: String?): String? = try { withContext(Dispatchers.IO) { WebDavBridge.test(url, user, password) }; null } catch (e: CancellationException) { throw e } catch (e: Exception) { said(e) }
    fun save(url: String, user: String, password: String?) { WebDavBridge.save(url, user, password); of = null; load(true) }
    fun forget() { WebDavBridge.forget(); load() }

    private fun said(e: Exception) = if (e is IOException || e.message.isNullOrBlank()) tr("Couldn’t reach that server.") else e.message!!

    // ---- Pictures ------------------------------------------------------------

    const val INSIDE = "inside:"
    suspend fun pictureInside(address: String): ByteArray? = runCatching { WebDavBridge.embeddedCover(address)?.bytes }.getOrNull()

    // ---- Songs of this phone, put there -------------------------------------

    private val line by lazy { OkHttpClient.Builder().writeTimeout(60, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build() }
    fun takes(entry: QueueEntry): String? {
        if (!WebDavBridge.isConfigured() || WebDavBridge.isRemoteId(entry.id)) return null
        val path = if (entry.isLocal) entry.source.removePrefix("file://") else Downloads.saved[entry.id]?.path ?: return null
        return path.takeIf { it.startsWith("/") && WebDavBridge.supportsUploadExtension(File(it).extension) }
    }

    /** Null once it is there; else what was wrong. Never over a file that is there already. */
    suspend fun upload(path: String, title: String, artist: String): String? = withContext(Dispatchers.IO) {
        val file = File(path); val ending = file.extension.lowercase()
        if (!file.canRead()) return@withContext tr("Could not read this audio file.")
        val name = WebDavBridge.uploadFileName(title, artist, ending)
        for (number in 0 until 100) {
            val target = WebDavBridge.uploadFileUrl(if (number == 0) name else name.removeSuffix(".$ending") + " ($number).$ending")
            val request = runCatching { Request.Builder().url(target).put(file.asRequestBody(Shares.type(path).toMediaType())).header("If-None-Match", "*").apply { WebDavBridge.uploadAuthorizationHeader(target)?.let { header("Authorization", it) } }.build() }.getOrNull() ?: return@withContext tr("Could not reach the WebDAV share.")
            val code = try { line.newCall(request).execute().use { it.code } } catch (_: IOException) { return@withContext tr("Could not reach the WebDAV share.") }
            when (code) {
                412 -> continue
                in 200..299 -> { withContext(Dispatchers.Main) { load(true) }; return@withContext null }
                401 -> return@withContext tr("The server did not accept the WebDAV username and password.")
                403 -> return@withContext tr("The server refused the upload.")
                507 -> return@withContext tr("The WebDAV share is out of storage.")
                else -> return@withContext tr("The WebDAV server refused the upload (%lld).", code)
            }
        }
        tr("Could not find an unused name for this upload.")
    }

    // ---- The same song in both places ---------------------------------------

    class Twice(val here: QueueEntry, val there: QueueEntry)
    private val marks = Regex("[^\\p{L}\\p{N}]+")
    private fun plain(text: String) = Normalizer.normalize(text, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase().replace(marks, " ").trim()
    fun twice(here: List<QueueEntry>, there: List<QueueEntry>): List<Twice> {
        val titles = there.groupBy { plain(it.title) }
        return here.mapNotNull { mine ->
            val title = plain(mine.title); val artist = plain(mine.artist)
            if (title.isEmpty()) null else titles[title].orEmpty().firstOrNull { val other = plain(it.artist); artist.isEmpty() || other.isEmpty() || artist in other || other in artist }?.let { Twice(mine, it) }
        }.sortedWith { a, b -> Natural.compare(a.here.title, b.here.title) }
    }
}
