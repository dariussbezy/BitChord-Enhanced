package com.bitchord.app.ui.root

import android.content.Intent
import com.bitchord.app.App
import com.bitchord.app.data.Auth
import com.bitchord.app.data.Downloads
import com.bitchord.app.data.Likes
import com.bitchord.app.data.Prefs
import com.bitchord.app.data.WebDav
import com.bitchord.app.data.YouTube
import com.bitchord.app.player.Player
import com.bitchord.app.player.QualitySearch
import com.bitchord.app.player.QueueEntry
import com.bitchord.app.player.Sources
import com.bitchord.app.ui.kit.Alerts
import com.bitchord.app.ui.kit.MenuBlock
import com.bitchord.app.ui.kit.MenuRow
import com.bitchord.app.ui.kit.Toast
import com.bitchord.app.ui.kit.tr
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.playback.OriginalVersion
import com.music.bitchord.data.settings.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** What can be done with a song, a list or an artist, wherever it is held down. */
object Actions {
    fun share(text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        App.instance.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    fun open(address: String) { runCatching { App.instance.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(address)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }

    fun link(entry: QueueEntry) = entry.videoId?.let { "https://music.youtube.com/watch?v=$it" } ?: "https://music.youtube.com"

    fun next(entry: QueueEntry) { Player.playNext(listOf(entry)); Toast.queue(tr("Playing next: %@", entry.title)) }
    fun queue(entry: QueueEntry) { Player.addToQueue(listOf(entry)); Toast.queue(tr("Added to queue: %@", entry.title)) }

    /** The credited artists, each by name; only the first one's page is known. */
    fun artists(credit: String, id: String?): List<Pair<String, String?>> = credit.split(',', '&', '/').map { it.trim() }.filter { it.isNotEmpty() }.mapIndexed { i, name -> name to if (i == 0) id else null }

    private fun artistRow(credit: String, id: String?): MenuRow? {
        val all = artists(credit, id)
        return when {
            all.size > 1 -> MenuRow(tr("Open Artist"), "person.crop.circle", choices = listOf(MenuBlock(all.map { (name, known) -> MenuRow(name) { Pages.artist(name, known) } })))
            id != null || all.isNotEmpty() -> MenuRow(tr("Open Artist"), "person.crop.circle") { Pages.artist(credit, id) }
            else -> null
        }
    }

    fun downloadRow(entry: QueueEntry): MenuRow? = when {
        entry.isLocal -> null
        Downloads.state(entry) is Downloads.State.Failed -> MenuRow(tr("Retry Download"), "arrow.clockwise") { Downloads.retry(entry.id) }
        Downloads.state(entry) != null -> MenuRow(tr("Cancel Download"), "xmark.circle") { Downloads.cancel(entry.id); Toast.show(tr("Cancelled %@", entry.title)) }
        Downloads.holds(entry) -> MenuRow(tr("Delete Download"), "trash", destructive = true) { Downloads.confirmDelete(entry) }
        else -> MenuRow(tr("Download"), "arrow.down.circle") { Downloads.ask(entry) }
    }

    /** Everything a song offers. [playlist] is the list it is held down in, when that list is the listener's own. */
    fun song(entry: QueueEntry, playlist: String? = null, sleep: Boolean = false, onRemoved: () -> Unit = {}): List<MenuBlock> {
        val liked = Likes.liked(entry); val id = entry.videoId
        val account = Auth.signedIn && id != null
        return listOf(
            MenuBlock(listOf(
                MenuRow(tr("Play"), "play.fill") { Player.play(listOf(entry)) },
                MenuRow(tr("Play Next"), "text.line.first.and.arrowtriangle.forward") { next(entry) },
                MenuRow(tr("Add to Queue"), "text.badge.plus") { queue(entry) },
                MenuRow(tr("Start Radio"), "dot.radiowaves.left.and.right") { Player.playRadio(entry) },
            )),
            MenuBlock(listOfNotNull(
                MenuRow(tr(if (liked) "Remove Like" else "Like"), if (liked) "star.fill" else "star") { Player.toggleLike(entry) },
                if (account) { val off = Likes.of(id!!) == LikeStatus.DISLIKE; MenuRow(tr(if (off) "Undo Dislike" else "Dislike"), if (off) "hand.thumbsdown.fill" else "hand.thumbsdown") { Player.dislike(entry) } } else null,
                if (account) MenuRow(tr("Add to Playlist…"), "music.note.list") { PlaylistSheets.pick(listOf(id!!), entry.title) } else null,
                entry.feedbackToken?.takeIf { account }?.let { token -> MenuRow(tr("Remove from History"), "clock.badge.xmark", destructive = true) {
                    Alerts.confirm(tr("Remove from history?"), tr("“%@” will be removed from your listening history. This cannot be undone.", entry.title), tr("Remove from History")) {
                        run(tr("Removed from history")) { YouTube.removeFromHistory(token).also { if (it == null) onRemoved() } }
                    }
                } },
                if (account && playlist != null && entry.setVideoId != null) MenuRow(tr("Remove from Playlist"), "trash", destructive = true) {
                    Alerts.confirm(tr("Remove from playlist?"), tr("“%@” will be removed from this playlist. This cannot be undone.", entry.title), tr("Remove from Playlist")) {
                        run(tr("Removed from playlist")) { YouTube.removeFromPlaylist(playlist, entry.setVideoId, id!!).also { if (it == null) onRemoved() } }
                    }
                } else null,
            )),
            MenuBlock(quality(entry)),
            MenuBlock(listOfNotNull(
                downloadRow(entry),
                WebDav.takes(entry)?.let { path -> MenuRow(tr("Upload to WebDAV"), "arrow.up.doc") { Player.scope.launch { Toast.show(tr("Uploading…")); WebDav.upload(path, entry.title, entry.artist)?.let(Toast::failure) ?: Toast.show(tr("Uploaded to WebDAV")) } } },
                entry.albumId?.let { album -> MenuRow(tr("Open Album"), "square.stack") { Pages.browse(album, entry.albumName ?: tr("Album")) } },
                artistRow(entry.artist, entry.artistId),
                MenuRow(tr("Song Info…"), "info.circle") { SongSheets.info(entry) },
                MenuRow(tr("Share"), "square.and.arrow.up") { share(link(entry)) },
                if (sleep) MenuRow(tr("Sleep Timer"), "moon.zzz", choices = sleepChoices()) else null,
            )),
        )
    }

    fun quality(entry: QueueEntry): List<MenuRow> {
        val id = entry.videoId
        if (entry.id != Player.current?.id || id == null || !entry.source.startsWith("yt:")) return emptyList()
        val pinned = OriginalVersion.isPinned(id)
        return listOfNotNull(
            if (Sources.canImprove && QualitySearch.searching != entry.id && (pinned || Player.origins[id]?.origin != com.bitchord.app.player.ResolvedSource.Origin.Substitute)) MenuRow(tr("Upgrade Quality"), "sparkles") { Player.lookForBetter() } else null,
            if (!pinned && Player.origins[id]?.origin == com.bitchord.app.player.ResolvedSource.Origin.Substitute) MenuRow(tr("Revert to Original"), "arrow.uturn.backward") { Player.useOriginal() } else null,
        )
    }

    fun sleepChoices(): List<MenuBlock> = listOf(
        MenuBlock(listOf(5, 15, 30, 45, 60, 90).map { MenuRow(tr("%lld minutes", it)) { Player.sleep(it) } } + MenuRow(tr("End of track"), on = Player.sleepAfterTrack) { Player.sleepAfterThis() }),
        MenuBlock(if (Player.sleepAt != null || Player.sleepAfterTrack) listOf(MenuRow(tr("Turn Off"), destructive = true) { Player.sleep(null) }) else emptyList()),
    )

    private fun run(done: String, act: suspend () -> String?) = Player.scope.launch { val why = act(); if (why == null) Toast.show(done) else Toast.failure(tr("Couldn't remove it — %@", why)) }

    // ---- Lists -------------------------------------------------------------

    fun isPlaylist(id: String) = id.startsWith("VL") || id.startsWith("PL")
    private fun isAlbum(id: String) = id.startsWith("MPRE") || id.startsWith("OLAK")

    fun play(browseId: String, title: String, shuffled: Boolean, next: Boolean = false, later: Boolean = false) = Player.scope.launch {
        val songs = try { YouTube.songs(browseId).second } catch (e: CancellationException) { throw e } catch (_: Exception) { return@launch Toast.failure(tr("Couldn't load %@", title)) }
        if (songs.isEmpty()) return@launch Toast.failure(tr("There are no playable songs to add."))
        if (next) { Player.playNext(songs); Toast.queue(tr("Playing next: %@", title)) } else if (later) { Player.addToQueue(songs); Toast.queue(tr("Added to queue: %@", title)) }
        else Player.play(songs, 0, title, browseId, if (shuffled) true else null, anywhere = true)
    }

    fun pinned(id: String) = id in Prefs.string("pinned_playlists").split(',')

    fun pin(id: String) {
        if (!pinned(id) && Prefs.string("pinned_playlists").split(',').count { it.isNotEmpty() } >= 5) Alerts.show(tr("Only 5 playlists can be pinned")) else { AppSettings.togglePinnedPlaylist(id); YouTube.libraryChanged() }
    }

    fun card(item: ShelfItem): List<MenuBlock> {
        val id = item.browseId
        if (!item.videoId.isNullOrEmpty()) return song(entry(item))
        if (id.isNullOrEmpty()) return emptyList()
        if (id.startsWith("UC")) return listOf(MenuBlock(listOf(MenuRow(tr("Open"), "arrow.up.right.square") { Pages.browse(id, item.title) }, MenuRow(tr("Share"), "square.and.arrow.up") { share("https://music.youtube.com/channel/$id") })))
        return list(id, item.title, item.subtitle, item.thumbnailUrl, opens = true)
    }

    fun list(id: String, title: String, subtitle: String, art: String?, opens: Boolean = false, songs: List<QueueEntry>? = null, owned: Boolean = isPlaylist(id)): List<MenuBlock> {
        val kept = Downloads.collection(id)
        return listOf(
            MenuBlock(listOfNotNull(
                if (opens) MenuRow(tr("Open"), "arrow.up.right.square") { Pages.browse(id, title) } else null,
                MenuRow(tr("Play"), "play.fill") { play(id, title, false) }, MenuRow(tr("Shuffle"), "shuffle") { play(id, title, true) },
                MenuRow(tr("Play Next"), "text.line.first.and.arrowtriangle.forward") { play(id, title, false, next = true) }, MenuRow(tr("Add to Queue"), "text.badge.plus") { play(id, title, false, later = true) },
            )),
            MenuBlock(listOfNotNull(
                if (isPlaylist(id)) MenuRow(tr(if (pinned(id)) "Unpin" else "Pin"), if (pinned(id)) "pin.slash" else "pin") { pin(id) } else null,
                if (Auth.signedIn && isPlaylist(id) && owned) MenuRow(tr("Rename Playlist…"), "pencil") { PlaylistSheets.rename(id, title) } else null,
                if (Auth.signedIn && (id.startsWith("VL") || isAlbum(id))) MenuRow(tr("Save to Library"), "plus.app") { Player.scope.launch { YouTube.saveToLibrary(id, true)?.let(Toast::failure) ?: Toast.show(tr("Saved to your library")) } } else null,
                if (Auth.signedIn) MenuRow(tr("Add to Playlist…"), "music.note.list") { Player.scope.launch {
                    Toast.queue(tr("Loading all songs…"))
                    val ids = runCatching { (songs ?: YouTube.songs(id).second).mapNotNull { it.videoId } }.getOrElse { return@launch Toast.failure(tr("Couldn't load %@", title)) }
                    if (ids.isEmpty()) Toast.failure(tr("There are no playable songs to add.")) else PlaylistSheets.pick(ids, title)
                } } else null,
            )),
            MenuBlock(listOfNotNull(
                MenuRow(tr("Download All"), "arrow.down.to.line") { Downloads.ask(id, title, subtitle, art, songs) },
                kept?.let { MenuRow(tr("Delete Download"), "trash", destructive = true) { Alerts.confirm(tr("Delete the download?"), tr("The downloaded songs from “%@” will be removed from this device and will stream again when played.", title), tr("Delete Download")) { Downloads.delete(it) } } },
                MenuRow(tr("Share"), "square.and.arrow.up") { share(if (isPlaylist(id)) "https://music.youtube.com/playlist?list=${id.removePrefix("VL")}" else "https://music.youtube.com/browse/$id") },
            )),
        )
    }

    fun entry(item: ShelfItem) = QueueEntry(item.videoId!!, item.title, item.subtitle, "yt:${item.videoId}", item.thumbnailUrl, isExplicit = item.isExplicit, isVideo = item.isVideo)
}
