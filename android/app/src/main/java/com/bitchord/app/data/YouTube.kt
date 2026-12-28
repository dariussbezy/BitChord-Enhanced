package com.bitchord.app.data

import com.music.bitchord.data.innertube.DetailBridge
import com.music.bitchord.data.innertube.LibraryActionsBridge
import com.music.bitchord.data.model.DetailPage
import com.music.bitchord.data.model.UserPlaylist
import com.bitchord.app.player.QueueEntry
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer

/** YouTube Music did not do what it was asked. */
class YouTubeError(message: String) : Exception(message)

/** The shared code's answers, waited for. */
object YouTube {
    /** Goes up when the listener's playlists have changed. */
    val changed = mutableListOf<() -> Unit>()

    suspend fun <T> json(kind: KSerializer<T>, ask: ((String?, String?) -> Unit) -> Unit): T {
        val text = suspendCancellableCoroutine { wait: CancellableContinuation<String> ->
            ask { json, message -> if (wait.isActive) { if (json != null) wait.resume(json) else wait.resumeWithException(YouTubeError(message ?: "no answer")) } }
        }
        return Files.json.decodeFromString(kind, text)
    }

    /** Null when it worked, else why it did not. */
    suspend fun done(ask: ((Boolean, String?) -> Unit) -> Unit): String? {
        val why = suspendCancellableCoroutine { wait -> ask { ok, message -> if (wait.isActive) wait.resume(if (ok) null else message ?: "failed") } }
        if (why != null) Auth.reportIfExpired(why)
        return why
    }

    suspend fun page(browseId: String, params: String? = null): DetailPage =
        json(DetailPage.serializer()) { DetailBridge.browse(browseId, params) { json, message -> it(json, message) } }

    suspend fun artist(browseId: String): DetailPage = json(DetailPage.serializer()) { DetailBridge.browseArtist(browseId) { json, message -> it(json, message) } }
    suspend fun more(token: String): DetailPage = json(DetailPage.serializer()) { DetailBridge.more(token) { json, message -> it(json, message) } }

    /** Every song of a list, page after page. */
    suspend fun songs(browseId: String): Pair<DetailPage, List<QueueEntry>> {
        val page = page(browseId)
        val all = page.songs.toMutableList()
        var next = page.continuation
        while (next != null && all.size < 5_000) { val batch = more(next); if (batch.songs.isEmpty()) break; all += batch.songs; next = batch.continuation }
        return page to all.distinctBy { it.setVideoId ?: it.videoId }.map { QueueEntry.from(it).let { entry -> if (entry.thumbnailUrl == null) entry.copy(thumbnailUrl = page.thumbnailUrl) else entry } }
    }

    suspend fun playlists(): List<UserPlaylist> = json(ListSerializer(UserPlaylist.serializer())) { LibraryActionsBridge.userPlaylists { json, message -> it(json, message) } }

    suspend fun saveToLibrary(playlistId: String, saved: Boolean) = done { LibraryActionsBridge.ratePlaylist(playlistId.removePrefix("VL"), saved) { ok, why -> it(ok, why) } }.also { tell() }
    suspend fun subscribe(channelId: String, on: Boolean) = done { LibraryActionsBridge.setSubscribed(channelId, on) { ok, why -> it(ok, why) } }
    suspend fun removeFromHistory(token: String) = done { LibraryActionsBridge.removeFromHistory(token) { ok, why -> it(ok, why) } }
    suspend fun removeFromPlaylist(playlist: String, setVideoId: String, videoId: String) = done { LibraryActionsBridge.removeFromPlaylist(playlist.removePrefix("VL"), setVideoId, videoId) { ok, why -> it(ok, why) } }.also { tell() }
    suspend fun rename(playlist: String, title: String) = done { LibraryActionsBridge.renamePlaylist(playlist.removePrefix("VL"), title) { ok, why -> it(ok, why) } }.also { tell() }
    suspend fun delete(playlist: String) = done { LibraryActionsBridge.deletePlaylist(playlist.removePrefix("VL")) { ok, why -> it(ok, why) } }.also { tell() }

    private fun tell() = changed.toList().forEach { it() }
    fun libraryChanged() = tell()
}
