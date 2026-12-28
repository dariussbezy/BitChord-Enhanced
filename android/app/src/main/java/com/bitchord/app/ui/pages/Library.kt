package com.bitchord.app.ui.pages

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bitchord.app.data.Shares
import com.bitchord.app.data.WebDav
import com.bitchord.app.ui.root.said
import com.bitchord.app.data.Auth
import com.bitchord.app.data.Downloads
import com.bitchord.app.data.LikedSongs
import com.bitchord.app.data.LocalMusic
import com.bitchord.app.data.YouTube
import com.bitchord.app.player.Player
import com.bitchord.app.player.QueueEntry
import com.bitchord.app.ui.kit.Alerts
import com.bitchord.app.ui.kit.ButtonLook
import com.bitchord.app.ui.kit.CapsuleButton
import com.bitchord.app.ui.kit.CapsuleShape
import com.bitchord.app.ui.kit.Cover
import com.bitchord.app.ui.kit.EmptyState
import com.bitchord.app.ui.kit.Field
import com.bitchord.app.ui.kit.MenuBlock
import com.bitchord.app.ui.kit.MenuButton
import com.bitchord.app.ui.kit.MenuRow
import com.bitchord.app.ui.kit.Pressable
import com.bitchord.app.ui.kit.RoundButton
import com.bitchord.app.ui.kit.Segments
import com.bitchord.app.ui.kit.Spinner
import com.bitchord.app.ui.kit.SymbolIcon
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.bold
import com.bitchord.app.ui.kit.colors
import com.bitchord.app.ui.kit.glass
import com.bitchord.app.ui.kit.held
import com.bitchord.app.ui.kit.rounded
import com.bitchord.app.ui.kit.semibold
import com.bitchord.app.ui.kit.tap
import com.bitchord.app.ui.kit.tr
import com.bitchord.app.ui.root.Actions
import com.bitchord.app.ui.root.ListPage
import com.bitchord.app.ui.root.LocalStack
import com.bitchord.app.ui.root.Pages
import com.bitchord.app.ui.root.PlaylistSheets
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.RecapPage
import com.music.bitchord.data.model.ShelfItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** What the account keeps: shelves, songs, what was heard. */
object LibraryModel {
    var shelves by mutableStateOf<List<HomeShelf>?>(null)
    var history by mutableStateOf<List<QueueEntry>>(emptyList()); private set
    var songs by mutableStateOf<List<QueueEntry>>(emptyList()); private set
    var error by mutableStateOf<String?>(null); private set
    private var epoch = -1
    private var job: Job? = null

    fun start() { YouTube.changed += { Player.scope.launch { kotlinx.coroutines.delay(1_200); load(true) } } }
    fun load(force: Boolean = false) {
        if (!Auth.signedIn) { shelves = null; history = emptyList(); songs = emptyList(); epoch = -1; return }
        if (!force && epoch == Auth.sessionEpoch && (shelves != null || job?.isActive == true)) return
        if (epoch != Auth.sessionEpoch) { shelves = null; history = emptyList(); songs = emptyList() }
        epoch = Auth.sessionEpoch; job?.cancel(); error = null
        job = Player.scope.launch {
            coroutineScope {
                async { runCatching { YouTube.history() }.onSuccess { history = it.map(QueueEntry::from) } }
                async { runCatching { YouTube.librarySongs() }.onSuccess { songs = it.map(QueueEntry::from) } }
                async { try { shelves = YouTube.library().shelves } catch (e: CancellationException) { throw e } catch (e: Exception) { Auth.reportIfExpired(e.message); if (shelves == null) error = said(e) } }
            }
        }
        RadioModel.load(force)
    }
    fun shelf(name: String) = shelves.orEmpty().firstOrNull { it.title.trim().equals(name, true) }?.items.orEmpty()
    /** Pinned lists stand first. */
    fun playlists(): List<ShelfItem> = shelf("Playlists").sortedByDescending { it.browseId?.let(Actions::pinned) == true }
}

@Composable
fun LibraryPage() {
    LaunchedEffect(Auth.sessionEpoch) { LibraryModel.load(); LocalMusic.scan(); Shares.load() }
    ListPage(tr("Library"), trailing = { AddButton(); AccountButton() }, spacing = 26.dp) {
        HomeModel.recap?.takeIf { Auth.signedIn && !it.isEmpty }?.let { item("recaps") { Recaps(it) } }
        item("liked") { Songs(tr("Liked Songs"), LikedSongs.songs, "liked:songs", empty = { stack -> Row(Modifier.padding(horizontal = 16.dp).tap { stack { LikedPage() } }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { SymbolIcon("star", 15.dp, tint = colors.secondary); Text(tr("Tap the star beside a song to keep it here"), Type.subheadline, colors.secondary) } }) { LikedPage() } }
        val model = LibraryModel
        if (!Auth.signedIn) item("sign-in") { SignInPrompt() }
        else if (model.shelves == null && model.error != null) item("error") { EmptyState("bch-library", tr("Library couldn't load"), model.error!!, button = tr("Retry")) { model.load(true) } }
        else if (model.shelves == null && model.history.isEmpty()) items(2) { SkeletonShelf(16.dp) }
        else {
            if (model.history.isNotEmpty()) item("history") { Songs(tr("Recently Played"), model.history, "library:history") { SongsPage(tr("Recently Played"), "library:history") { LibraryModel.history } } }
            section("Artists", true); section("Albums", false)
            if (model.songs.isNotEmpty()) item("songs") { Songs(tr("Songs"), model.songs, "library:songs") { SongsPage(tr("Songs"), "library:songs") { LibraryModel.songs } } }
            section("Subscriptions", true)
            RadioModel.mixes?.let { val all = it.stations + it.yours + it.moods.flatMap { mood -> mood.items }; if (all.isNotEmpty()) item("mixes") { Cards(tr("Made for You"), all, false) } }
        }
        item("downloads") {
            val all = Downloads.entries
            Songs(tr("Downloads"), all, "downloads:songs", empty = { go -> Hero(tr("Downloads"), tr("Offline library"), "arrow.down", Color(0xFF3D242E), Color(0xFF1F171F)) { go { DownloadsPage() } } }) { DownloadsPage() }
        }
        item("device") {
            Songs(tr("On Device"), LocalMusic.tracks.map { it.entry }, "local:songs", empty = { go -> Hero(tr("On Device"), tr("Local music"), "music.note.house", Color(0xFF1F3833), Color(0xFF141F24)) { go { DevicePage() } } }) { DevicePage() }
        }
        item("playlists") { Playlists() }
        if (WebDav.configured) item("webdav") { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { val stack = LocalStack.current; Heading("WebDAV", Modifier.padding(horizontal = 16.dp)) { stack?.push { WebDavPage() } }; Hero("WebDAV", tr("Remote library"), "cloud", Color(0xFF242E42), Color(0xFF171C29)) { stack?.push { WebDavPage() } } } }
        if (Shares.all.isNotEmpty()) item("smb") {
            val stack = LocalStack.current
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { Heading("SMB", Modifier.padding(horizontal = 16.dp)) { stack?.push { SharesPage() } }; Sideways(16.dp, 12.dp) { items(Shares.all, key = { it.id }) { share -> Tile(share.name, share.label, "server.rack", Color(0xFF242E42), Color(0xFF171C29)) { stack?.push { SharesPage() } } } } }
        }
    }
}

/** YouTube's looks back at a year, and the badges that came with them. */
@Composable
private fun Recaps(page: RecapPage) = Column(verticalArrangement = Arrangement.spacedBy(22.dp)) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(tr("Your Recaps"), Type.sectionTitle, modifier = Modifier.padding(horizontal = 16.dp))
        Sideways(16.dp) { items(page.recaps) { one -> Column(Modifier.width(164.dp).held({ Actions.list(one.browseId, one.title, "", one.coverUrl, opens = true) }) { Pages.browse(one.browseId, one.title) }, Arrangement.spacedBy(8.dp)) {
            Box { Cover(one.coverUrl, 164.dp, radius = 14.dp); Pressable({ RecapStory.open = one }, Modifier.align(Alignment.BottomEnd).padding(8.dp).size(36.dp).background(Color.Black.copy(alpha = 0.42f), CapsuleShape), label = tr("Play")) { SymbolIcon("play.fill", 14.dp, tint = Color.White) } }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { Text(one.title, Type.itemTitle, lines = 2); one.songCount?.let { Text(songCount(it), Type.itemSubtitle, colors.secondary, lines = 1) } }
        } } }
    }
    if (page.badges.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(tr("Badges"), Type.sectionTitle, modifier = Modifier.padding(horizontal = 16.dp))
        Sideways(16.dp) { items(page.badges) { badge -> Column(Modifier.width(160.dp).tap(badge.artistBrowseId != null) { Pages.browse(badge.artistBrowseId.orEmpty(), badge.title) }, Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(60.dp)) { Cover(badge.imageUrl, 56.dp, circle = true); badge.badgeUrl?.let { Box(Modifier.align(Alignment.BottomEnd).size(26.dp).background(colors.background, CapsuleShape), contentAlignment = Alignment.Center) { Cover(it, 22.dp, circle = true) } } }
            Text(badge.title, Type.caption.semibold, lines = 2); if (badge.detail.isNotEmpty()) Text(badge.detail, Type.caption2, colors.secondary, lines = 3)
        } } }
    }
    val popular = page.popular; val stack = LocalStack.current
    if (popular.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { Heading(tr("YouTube Music playlists"), Modifier.padding(horizontal = 16.dp), onAll = if (popular.size > 6) ({ stack?.push { GridPage(tr("YouTube Music playlists"), popular) } }) else null); Sideways(16.dp) { items(popular.take(6)) { Card(it, 164.dp) } } }
}

private fun LazyListScope.section(name: String, round: Boolean) { val all = LibraryModel.shelf(name); if (all.isNotEmpty()) item(name) { Cards(tr(name), all, round) } }

@Composable
private fun cardSide(): Dp = 146.dp

@Composable
private fun Cards(title: String, all: List<ShelfItem>, round: Boolean) {
    val stack = LocalStack.current; val side = cardSide()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { Heading(title, Modifier.padding(horizontal = 16.dp)) { stack?.push { GridPage(title, all, round) } }; Sideways(16.dp, 12.dp) { items(all.take(10)) { Card(it, side, round = round) } } }
}

@Composable
private fun Songs(title: String, all: List<QueueEntry>, id: String, empty: @Composable ((@Composable () -> Unit) -> Unit) -> Unit = {}, page: @Composable () -> Unit) {
    val stack = LocalStack.current; val side = cardSide()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Heading(title, Modifier.padding(horizontal = 16.dp)) { stack?.push(page) }
        if (all.isEmpty()) empty { stack?.push(it) } else Sideways(16.dp, 12.dp) {
            itemsIndexed(all.take(10), key = { i, it -> "$i:${it.id}" }) { i, song ->
                Column(Modifier.width(side).held({ Actions.song(song) }) { Player.play(all, i, title, id) }, Arrangement.spacedBy(8.dp)) {
                    Box { Cover(song.thumbnailUrl, side, radius = 10.dp); PlayingMark(song.videoId) }
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) { Text(song.title, Type.subheadline.semibold, lines = 1); Text(song.artist, Type.caption, colors.secondary, lines = 1) }
                }
            }
        }
    }
}

@Composable
private fun Hero(title: String, subtitle: String, symbol: String, from: Color, to: Color, onTap: () -> Unit) = Box(Modifier.padding(horizontal = 16.dp)) { Tile(title, subtitle, symbol, from, to, onTap) }

@Composable
private fun Tile(title: String, subtitle: String, symbol: String, from: Color, to: Color, onTap: () -> Unit) {
    val side = cardSide()
    Column(Modifier.width(side), Arrangement.spacedBy(8.dp)) {
        Pressable(onTap, Modifier.size(side).clip(rounded(10.dp)).background(Brush.linearGradient(listOf(from, to))), label = title) { SymbolIcon(symbol, 38.dp, tint = Color.White.copy(alpha = 0.92f)) }
        Column { Text(title, Type.subheadline.semibold, lines = 1); Text(subtitle, Type.caption, colors.secondary, lines = 1) }
    }
}

@Composable
private fun Playlists() {
    val stack = LocalStack.current; val side = cardSide(); val all = LibraryModel.playlists()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Heading(tr("Playlists"), Modifier.padding(horizontal = 16.dp)) { stack?.push { PlaylistsPage() } }
        Sideways(16.dp, 12.dp) { item { FirstTile(side) }; items(all.filter { it.browseId != "VLLM" }.take(20)) { Card(it, side) } }
    }
}

/** YouTube's own liked songs, or the way to a first playlist. */
@Composable
private fun FirstTile(side: Dp) {
    val signedIn = Auth.signedIn
    Column(Modifier.width(side), Arrangement.spacedBy(8.dp)) {
        Pressable({ if (signedIn) Pages.browse("VLLM", tr("Liked Music")) else Auth.loginPresented = true }, Modifier.size(side).clip(rounded(10.dp)).background(if (signedIn) Brush.linearGradient(listOf(Color(0xFF7B3FF2), Color(0xFFE0529C))) else Brush.linearGradient(listOf(colors.fill, colors.fill))), label = tr(if (signedIn) "Liked Music" else "New Playlist")) { SymbolIcon(if (signedIn) "hand.thumbsup.fill" else "plus", 40.dp, tint = if (signedIn) Color.White else colors.secondary) }
        Text(tr(if (signedIn) "Liked Music" else "New Playlist"), Type.itemTitle, lines = 1)
    }
}

@Composable
private fun SignInPrompt() = Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().background(colors.secondaryBackground, rounded(16.dp)).border(0.5.dp, colors.separator, rounded(16.dp)).padding(horizontal = 20.dp, vertical = 28.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
    Box(Modifier.size(56.dp).background(colors.accent.copy(alpha = 0.12f), CapsuleShape), contentAlignment = Alignment.Center) { SymbolIcon("person.crop.circle.badge.plus", 26.dp, tint = colors.accent) }
    Text(tr("Sign in for your library"), Type.headline)
    Text(tr("Liked playlists, albums and artists you save show up here."), Type.subheadline, colors.secondary, align = androidx.compose.ui.text.style.TextAlign.Center)
    CapsuleButton(tr("Sign In"), height = 40.dp) { Auth.loginPresented = true }
}

@Composable
private fun AddButton() = MenuButton({ listOf(MenuBlock(listOf(
    MenuRow(tr("New Playlist"), "music.note.list") { if (Auth.signedIn) PlaylistSheets.create() else Auth.loginPresented = true },
    MenuRow(tr("Import from Spotify"), "square.and.arrow.down") { com.bitchord.app.ui.settings.SpotifyImport.show() },
    MenuRow(tr("Scan Music on This Phone"), "folder.badge.plus") { com.bitchord.app.ui.root.Navigation.push { DevicePage() } },
    MenuRow(tr("Add SMB Share"), "server.rack") { ShareSignIn.show() },
))) }, label = tr("Add")) { Box(Modifier.size(44.dp).glass(), contentAlignment = Alignment.Center) { SymbolIcon("plus", 18.dp) } }

// ---- The pages behind the shelves ------------------------------------------

/** Play and Shuffle over a list. */
@Composable
fun PlayButtons(all: List<QueueEntry>, title: String, id: String) = Row(Modifier.padding(horizontal = 20.dp).padding(bottom = 10.dp), Arrangement.spacedBy(12.dp)) {
    val now = Player.isContext(id) && Player.isPlaying
    CapsuleButton(tr(if (now) "Pause" else "Play"), Modifier.weight(1f), if (now) "pause.fill" else "play.fill", height = 44.dp, enabled = all.isNotEmpty()) { Player.toggleContext(all, title, id) }
    CapsuleButton(tr("Shuffle"), Modifier.weight(1f), "shuffle", ButtonLook.Gray, height = 44.dp, enabled = all.isNotEmpty()) { Player.play(all, 0, title, id, true, anywhere = true) }
}

@Composable
fun SearchBox(value: String, hint: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) = Row(modifier.fillMaxWidth().background(colors.fill, rounded(12.dp)).padding(horizontal = 12.dp, vertical = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    SymbolIcon("magnifyingglass", 15.dp, tint = colors.secondary)
    Field(value, onChange, hint, Modifier.weight(1f))
    if (value.isNotEmpty()) Pressable({ onChange("") }, label = tr("Clear")) { SymbolIcon("xmark.circle.fill", 16.dp, tint = colors.secondary) }
}

fun LazyListScope.songs(all: List<QueueEntry>, title: String, id: String, words: String = "", menu: ((QueueEntry) -> List<MenuBlock>)? = null) {
    val shown = all.withIndex().filter { (_, it) -> words.isEmpty() || it.title.contains(words, true) || it.artist.contains(words, true) }
    items(shown, key = { "${it.index}:${it.value.id}" }, contentType = { "song" }) { (index, song) -> SongRow(song, Modifier.padding(horizontal = 16.dp).animateItem()) { Player.play(all, index, title, id) } }
}

@Composable
fun SongsPage(title: String, id: String, all: () -> List<QueueEntry>) {
    var words by remember { mutableStateOf("") }
    val songs = all()
    ListPage(title) {
        if (songs.isEmpty()) item { EmptyState("music.note", title, tr("Nothing here yet.")) } else {
            item("search") { SearchBox(words, tr("Search this list"), Modifier.padding(horizontal = 20.dp).padding(bottom = 12.dp)) { words = it } }
            item("play") { PlayButtons(songs, title, id) }
            songs(songs, title, id, words)
        }
    }
}

@Composable
fun LikedPage() {
    var words by remember { mutableStateOf("") }
    val title = tr("Liked Songs"); val songs = LikedSongs.songs
    ListPage(title) {
        if (songs.isEmpty()) item { EmptyState("star", tr("No liked songs yet"), tr("Tap the star beside a song to keep it here")) } else {
            item("search") { SearchBox(words, tr("Search this list"), Modifier.padding(horizontal = 20.dp).padding(bottom = 12.dp)) { words = it } }
            item("play") { PlayButtons(songs, title, "liked:songs") }
            songs(songs, title, "liked:songs", words)
        }
    }
}

@Composable
private fun PlaylistsPage() = ListPage(tr("Playlists"), trailing = { if (Auth.signedIn) RoundButton("plus", tr("New Playlist"), { PlaylistSheets.create() }) }, spacing = 20.dp) {
    grid(listOf<ShelfItem?>(null) + LibraryModel.playlists().filter { it.browseId != "VLLM" }, 2, 16.dp) { item, side -> if (item == null) FirstTile(side) else Card(item, side) }
}

@Composable
fun DownloadsPage() {
    val title = tr("Downloads"); val all = Downloads.entries
    var words by remember { mutableStateOf("") }
    ListPage(title, trailing = { if (all.isNotEmpty()) MenuButton({ listOf(MenuBlock(listOf(
        MenuRow(tr("Delete All Downloads"), "trash", destructive = true) { Alerts.confirm(tr("Delete all downloads?"), tr("%@ songs will be removed from this device.", all.size), tr("Delete")) { Downloads.delete(all.map { it.id }) } },
    ))) }, label = tr("More")) { Box(Modifier.size(44.dp).glass(), contentAlignment = Alignment.Center) { SymbolIcon("ellipsis", 17.dp) } } }) {
        val waiting = Downloads.waiting
        if (waiting.isNotEmpty()) {
            item("now") { Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { Text(tr("Downloading"), Type.headline); if (waiting.any { it.second is Downloads.State.Failed }) Text(tr("Retry"), Type.subheadline.semibold, colors.accent, Modifier.tap { Downloads.retryAll() }) else Text(tr("Cancel"), Type.subheadline.semibold, colors.accent, Modifier.tap { Downloads.cancelAll() }) } }
            items(waiting, key = { "w:${it.first.id}" }) { (song, state) ->
                Row(Modifier.padding(horizontal = 24.dp, vertical = 6.dp).animateItem(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Cover(song.thumbnailUrl, 44.dp, radius = 6.dp)
                    Column(Modifier.weight(1f)) { Text(song.title, Type.body, lines = 1); Text(if (state is Downloads.State.Failed) state.reason else song.artist, Type.footnote, if (state is Downloads.State.Failed) colors.orange else colors.secondary, lines = 2) }
                    DownloadMark(song)
                    Pressable({ if (state is Downloads.State.Failed) Downloads.retry(song.id) else Downloads.cancel(song.id) }, Modifier.size(34.dp), label = tr(if (state is Downloads.State.Failed) "Retry" else "Cancel")) { SymbolIcon(if (state is Downloads.State.Failed) "arrow.clockwise" else "xmark", 14.dp, tint = colors.secondary) }
                }
            }
        }
        if (Downloads.collections.isNotEmpty()) item("lists") {
            Column(Modifier.padding(bottom = 18.dp), Arrangement.spacedBy(10.dp)) { Text(tr("Albums & Playlists"), Type.sectionTitle, modifier = Modifier.padding(horizontal = 20.dp)); Sideways(20.dp, 12.dp) { items(Downloads.collections.toList()) { Card(ShelfItem(it.title, it.subtitle, it.art, null, it.browseId), cardSide()) } } }
        }
        if (all.isEmpty() && waiting.isEmpty()) item { EmptyState("arrow.down.circle", tr("No downloads yet"), tr("Download songs, albums and playlists to play them without a connection.")) }
        else if (all.isNotEmpty()) { item("search") { SearchBox(words, tr("Search this list"), Modifier.padding(horizontal = 20.dp).padding(bottom = 12.dp)) { words = it } }; item("play") { PlayButtons(all, title, "downloads:songs") }; songs(all, title, "downloads:songs", words) }
    }
}

@Composable
fun DevicePage() {
    val title = tr("On Device"); var part by remember { mutableStateOf("Songs") }; var words by remember { mutableStateOf("") }
    val stack = LocalStack.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { Player.scope.launch { LocalMusic.scan() } }
    LaunchedEffect(Unit) { LocalMusic.scan() }
    val all = LocalMusic.tracks
    ListPage(title, trailing = { if (LocalMusic.scanned) RoundButton("arrow.clockwise", tr("Scan Again"), { Player.scope.launch { LocalMusic.scan() } }) }) {
        if (!LocalMusic.scanned) { item { EmptyState("bch-library", tr("Scan your music"), tr("BitChord plays the music files already on this phone, with gapless and crossfade."), button = tr("Scan Music on This Phone")) { ask.launch(LocalMusic.permission) } }; return@ListPage }
        if (all.isEmpty()) { item { EmptyState("bch-music-note", tr("No audio files here"), tr("There are no music files on this phone.")) }; return@ListPage }
        item("parts") { Segments(listOf("Songs" to tr("Songs"), "Albums" to tr("Albums"), "Artists" to tr("Artists")), part, Modifier.padding(horizontal = 20.dp).padding(bottom = 12.dp)) { part = it } }
        val entries = all.map { it.entry }
        when (part) {
            "Songs" -> { item("search") { SearchBox(words, tr("Search this list"), Modifier.padding(horizontal = 20.dp).padding(bottom = 12.dp)) { words = it } }; item("play") { PlayButtons(entries, title, "local:songs") }; songs(entries, title, "local:songs", words) }
            "Albums" -> grid(all.filter { !it.entry.albumName.isNullOrEmpty() }.groupBy { it.entry.albumName!! }.entries.toList(), 2, 16.dp) { (name, songs), side ->
                Column(Modifier.width(side).padding(bottom = 18.dp).tap { stack?.push { SongsPage(name, "local:album:$name") { songs.sortedBy { it.number }.map { it.entry } } } }, Arrangement.spacedBy(8.dp)) { Cover(songs[0].entry.thumbnailUrl, side, radius = 10.dp); Column { Text(name, Type.itemTitle, lines = 1); Text(songs[0].entry.artist, Type.itemSubtitle, colors.secondary, lines = 1) } }
            }
            else -> items(all.filter { it.entry.artist.isNotEmpty() }.groupBy { it.entry.artist }.entries.toList(), key = { "a:${it.key}" }) { (name, songs) ->
                Row(Modifier.fillMaxWidth().tap { stack?.push { SongsPage(name, "local:artist:$name") { songs.map { it.entry } } } }.padding(horizontal = 24.dp, vertical = 6.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) { Cover(songs[0].entry.thumbnailUrl, 48.dp, circle = true, initials = name); Column(Modifier.weight(1f)) { Text(name, Type.body, lines = 1); Text(songCount(songs.size), Type.subheadline, colors.secondary) }; SymbolIcon("chevron.forward", 13.dp, tint = colors.tertiary) }
            }
        }
    }
}
