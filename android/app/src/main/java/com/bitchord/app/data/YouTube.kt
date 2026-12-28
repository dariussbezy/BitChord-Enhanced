package com.bitchord.app.data

import com.music.bitchord.data.innertube.AutoPlayBridge
import com.music.bitchord.data.innertube.DetailBridge
import com.music.bitchord.data.innertube.HomeBridge
import com.music.bitchord.data.innertube.LibraryActionsBridge
import com.music.bitchord.data.innertube.LibraryBridge
import com.music.bitchord.data.innertube.SearchBridge
import com.music.bitchord.data.model.DetailPage
import com.music.bitchord.data.model.HomeFeed
import com.music.bitchord.data.model.MoodGenreSection
import com.music.bitchord.data.model.SearchHit
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.UserPlaylist
import com.bitchord.app.player.QueueEntry
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.launch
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

    suspend fun privacy(playlist: String, to: String) = done { LibraryActionsBridge.setPlaylistPrivacy(playlist.removePrefix("VL"), to) { ok, why -> it(ok, why) } }
    private suspend fun answered(ask: ((String?, String?) -> Unit) -> Unit): String? = suspendCancellableCoroutine { wait -> ask { json, why -> if (wait.isActive) wait.resume(if (json != null) null else why ?: "no answer") } }
    suspend fun create(title: String, privacy: String, ids: List<String>): String? = answered { LibraryActionsBridge.createPlaylist(title, privacy, ids) { json, why -> it(json, why) } }.also { tell() }
    suspend fun add(playlist: String, ids: List<String>): String? = answered { LibraryActionsBridge.addToPlaylist(playlist.removePrefix("VL"), ids) { json, why -> it(json, why) } }.also { tell() }

    // ---- Feeds -------------------------------------------------------------

    private val feed = HomeFeed.serializer()
    /** The front page as it comes in, part after part; [each] is told whether that was all. */
    suspend fun front(home: Boolean, each: (HomeFeed, Boolean) -> Unit): Unit = suspendCancellableCoroutine { wait ->
        val back = HomeBridge.ProgressiveCallback { json, complete, message ->
            com.bitchord.app.player.Player.scope.launch {
                if (!wait.isActive) return@launch
                json?.let { runCatching { Files.json.decodeFromString(feed, it) }.getOrNull() }?.let { each(it, complete) }
                if (complete) { if (json == null || message != null) wait.resumeWithException(YouTubeError(message ?: "no answer")) else wait.resume(Unit) }
            }
        }
        val id = if (home) HomeBridge.homeProgressive(back) else HomeBridge.exploreProgressive(back)
        wait.invokeOnCancellation { HomeBridge.cancelFeed(id) }
    }
    suspend fun moreHome(token: String): HomeFeed = json(feed) { HomeBridge.moreHome(token) { json, why -> it(json, why) } }
    suspend fun chip(params: String): HomeFeed = json(feed) { HomeBridge.homeChip(params) { json, why -> it(json, why) } }
    suspend fun recents(): HomeFeed = json(feed) { HomeBridge.recents { json, why -> it(json, why) } }
    suspend fun history(): List<Song> = json(ListSerializer(Song.serializer())) { HomeBridge.history { json, why -> it(json, why) } }
    suspend fun collection(id: String, params: String?, token: String? = null): HomeFeed = json(feed) { HomeBridge.collection(id, params, token) { json, why -> it(json, why) } }
    suspend fun moods(): List<MoodGenreSection> = json(ListSerializer(MoodGenreSection.serializer())) { HomeBridge.moodAndGenres { json, why -> it(json, why) } }
    suspend fun mood(id: String, params: String?): HomeFeed = json(feed) { HomeBridge.moodGenreShelves(id, params) { json, why -> it(json, why) } }
    suspend fun moodCover(id: String, params: String?): String? = suspendCancellableCoroutine { wait -> HomeBridge.moodGenreArtwork(id, params) { url, _ -> if (wait.isActive) wait.resume(url) } }
    suspend fun library(): HomeFeed = json(feed) { LibraryBridge.library { json, why -> it(json, why) } }
    suspend fun librarySongs(): List<Song> = json(ListSerializer(Song.serializer())) { LibraryBridge.librarySongs { json, why -> it(json, why) } }
    suspend fun madeForYou(): HomeFeed = json(feed) { LibraryBridge.madeForYou { json, why -> it(json, why) } }
    /** What YouTube would play after a song. */
    suspend fun radio(id: String): List<Song> = json(ListSerializer(Song.serializer())) { AutoPlayBridge.related(id) { json, why -> it(json, why) } }

    class Found(val hits: List<SearchHit>, val next: String?)
    private suspend fun search(ask: (SearchBridge.SearchCallback) -> Unit): Found = suspendCancellableCoroutine { wait ->
        ask { json, next, message -> if (wait.isActive) { if (json != null) wait.resume(Found(Files.json.decodeFromString(ListSerializer(SearchHit.serializer()), json), next)) else wait.resumeWithException(YouTubeError(message ?: "no answer")) } }
    }
    suspend fun search(words: String, scope: String) = search { SearchBridge.search(words, scope, it) }
    suspend fun moreSearch(token: String, scope: String) = search { SearchBridge.searchContinuation(token, scope, it) }
    suspend fun typed(words: String) = search { SearchBridge.searchTypeahead(words, it) }

    suspend fun suggestions(words: String): List<String> = runCatching { json(ListSerializer(kotlinx.serialization.serializer<String>())) { com.music.bitchord.data.innertube.SuggestionsBridge.suggest(words) { json, why -> it(json, why) } } }.getOrDefault(emptyList())
    suspend fun addons(words: String): List<SearchHit> = json(ListSerializer(SearchHit.serializer())) { com.music.bitchord.data.sources.SourceBridge.searchAddons(words) { json, why -> it(json, why) } }

    private fun tell() = changed.toList().forEach { it() }
    fun libraryChanged() = tell()
}
