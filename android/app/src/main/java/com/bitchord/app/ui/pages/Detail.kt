package com.bitchord.app.ui.pages

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.bitchord.app.data.Prefs
import com.bitchord.app.player.MovingCovers
import com.bitchord.app.player.NetworkState
import com.bitchord.app.ui.kit.MovingPicture
import com.bitchord.app.ui.kit.keyed
import com.bitchord.app.ui.root.Navigation
import com.bitchord.app.ui.root.said
import com.bitchord.app.data.ArtistArt
import com.bitchord.app.data.Auth
import com.bitchord.app.data.Downloads
import com.bitchord.app.data.Haptic
import com.bitchord.app.data.Haptics
import com.bitchord.app.data.YouTube
import com.bitchord.app.player.Artwork
import com.bitchord.app.player.Player
import com.bitchord.app.player.QueueEntry
import com.bitchord.app.player.TempoOrder
import com.bitchord.app.ui.kit.Alerts
import com.bitchord.app.ui.kit.CapsuleShape
import com.bitchord.app.ui.kit.Cover
import com.bitchord.app.ui.kit.EmptyState
import com.bitchord.app.ui.kit.ExplicitMark
import com.bitchord.app.ui.kit.Field
import com.bitchord.app.ui.kit.MenuBlock
import com.bitchord.app.ui.kit.MenuButton
import com.bitchord.app.ui.kit.MenuRow
import com.bitchord.app.ui.kit.Motion
import com.bitchord.app.ui.kit.Pressable
import com.bitchord.app.ui.kit.RoundButton
import com.bitchord.app.ui.kit.Skeleton
import com.bitchord.app.ui.kit.SkeletonRow
import com.bitchord.app.ui.kit.Spinner
import com.bitchord.app.ui.kit.SymbolIcon
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Toast
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.bold
import com.bitchord.app.ui.kit.colors
import com.bitchord.app.ui.kit.glass
import com.bitchord.app.ui.kit.held
import com.bitchord.app.ui.kit.medium
import com.bitchord.app.ui.kit.rounded
import com.bitchord.app.ui.kit.semibold
import com.bitchord.app.ui.kit.tap
import com.bitchord.app.ui.kit.tr
import com.bitchord.app.ui.player.Backdrop
import com.bitchord.app.ui.player.Backdrops
import com.bitchord.app.ui.root.Actions
import com.bitchord.app.ui.root.ListPage
import com.bitchord.app.ui.root.LocalBack
import com.bitchord.app.ui.root.LocalStack
import com.bitchord.app.ui.root.Pages
import com.bitchord.app.ui.root.PlaylistSheets
import com.music.bitchord.data.innertube.PageWords
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.DetailPage
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

enum class ListKind { Album, Artist, Playlist, Other }

/** What stands behind one page of a release, a playlist or an artist. */
class DetailModel(val id: String, private val wanted: String, private val params: String? = null) {
    /** Pages for pictures without a network. */
    companion object { internal var sample: ((String) -> DetailPage)? = null }
    var page by mutableStateOf<DetailPage?>(null)
    var error by mutableStateOf<String?>(null)
    var loading by mutableStateOf(true)
    var next by mutableStateOf<String?>(null)
    var suggested by mutableStateOf<List<Song>>(emptyList())
    var saved by mutableStateOf(false)
    var following by mutableStateOf<Boolean?>(null)
    var art by mutableStateOf<ArtistArt?>(null)
    private var epoch = -1
    private var loadingMore = false

    val title: String get() = page?.title?.ifEmpty { null } ?: wanted
    val kind: ListKind get() = when (page?.type) {
        BrowseType.ALBUM -> ListKind.Album; BrowseType.ARTIST -> ListKind.Artist; BrowseType.PLAYLIST -> ListKind.Playlist
        else -> if (id.startsWith("UC")) ListKind.Artist else if (id.startsWith("MPREb") || id.startsWith("OLAK")) ListKind.Album else if (id.startsWith("VL") || id.startsWith("PL")) ListKind.Playlist else ListKind.Other
    }
    val songs: List<QueueEntry> get() = page?.let { page -> page.songs.map { entry(it, page) } }.orEmpty()
    fun entry(song: Song, page: DetailPage) = QueueEntry.from(song).let { if (it.thumbnailUrl == null) it.copy(thumbnailUrl = page.thumbnailUrl) else it }

    suspend fun load(force: Boolean = false) {
        if (!force && epoch == Auth.sessionEpoch && page != null) return
        epoch = Auth.sessionEpoch; loading = page == null; error = null; following = null
        if (page == null) Downloads.collection(id)?.let { kept -> page = DetailPage(id, kept.title, kept.subtitle, kept.art, Downloads.songs(kept).map { it.song() }) ; loading = false }
        try {
            var found = sample?.invoke(id) ?: if (id.startsWith("UC")) YouTube.artist(id) else YouTube.page(id, params)
            if (id.startsWith("UC") && found.songs.isEmpty() && found.sections.isEmpty()) found = YouTube.page(id, params)
            page = found; saved = found.librarySaved == true; next = found.continuation?.ifEmpty { null }; suggested = found.suggestedSongs
            loading = false
            if (kind == ListKind.Artist) { art = ArtistArt.cached(id); art = ArtistArt.find(id, found.title.ifEmpty { wanted }, found.songs.map { it.title } + found.sections.flatMap { it.items }.filter { it.browseId?.startsWith("MPRE") == true }.map { it.title }) ?: art }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { Auth.reportIfExpired(e.message); if (page == null) error = said(e) } finally { loading = false }
    }

    suspend fun more(): Boolean {
        val token = next ?: return false
        if (loadingMore) return false
        loadingMore = true
        return try {
            val extra = YouTube.more(token); val now = page ?: return false
            val known = now.songs.mapTo(HashSet()) { it.videoId }
            val added = extra.songs.filter { known.add(it.videoId) }
            page = now.copy(songs = now.songs + added); suggested = suggested + extra.suggestedSongs
            next = extra.continuation?.takeIf { it != token && added.isNotEmpty() }
            added.isNotEmpty()
        } catch (e: CancellationException) { throw e } catch (_: Exception) { false } finally { loadingMore = false }
    }

    /** The rest of the list, for a queue that comes near its end. */
    fun rest(): (suspend () -> Pair<List<QueueEntry>, Boolean>)? {
        var token = next ?: return null
        val page = page ?: return null
        return {
            val extra = YouTube.more(token); val following = extra.continuation?.takeIf { it != token && extra.songs.isNotEmpty() }
            following?.let { token = it }
            extra.songs.map { entry(it, page) } to (following != null)
        }
    }

    fun play(at: Int) = Player.play(songs, at, title, id, more = rest())
    fun playAll() = Player.toggleContext(songs, title, id, more = rest())
    fun shuffle() = Player.play(songs, 0, title, id, true, anywhere = true, more = rest())

    fun byTempo() = Player.scope.launch {
        for (i in 0 until 4) if (next != null && songs.size < TempoOrder.MOST && !more()) break
        TempoOrder.play(songs, title, id)
    }
    fun save() = Player.scope.launch {
        val target = page?.libraryPlaylistId ?: return@launch; val want = !saved; saved = want
        YouTube.saveToLibrary(target, want)?.let { saved = !want; Toast.failure(tr("Couldn't update your library — %@", it)) } ?: Toast.show(tr(if (want) "Saved to your library" else "Removed from your library"))
    }
    fun follow() = Player.scope.launch {
        val sub = page?.subscription ?: return@launch; val want = !(following ?: sub.subscribed); following = want
        YouTube.subscribe(sub.channelId, want)?.let { following = !want; Toast.failure(it) } ?: Toast.show(tr(if (want) "Subscribed to %@" else "Unsubscribed from %@", title))
    }
    fun removeDuplicates() = Player.scope.launch {
        while (more()) Unit
        val now = page ?: return@launch; val seen = HashSet<String>(); val twice = now.songs.filter { !seen.add(it.videoId) && it.setVideoId != null }
        if (twice.isEmpty()) return@launch Toast.show(tr("No duplicates found"), Toast.Kind.Info)
        for (song in twice) YouTube.removeFromPlaylist(id, song.setVideoId!!, song.videoId)?.let { return@launch Toast.failure(it) }
        Toast.show(tr("Removed %@ duplicates", twice.size)); load(true)
    }
    fun delete(onGone: () -> Unit) = Alerts.confirm(tr("Delete this playlist?"), tr("“%@” will be removed from your YouTube Music account. This cannot be undone.", title), tr("Delete Playlist")) {
        Player.scope.launch { YouTube.delete(id)?.let { Toast.failure(tr("Couldn't delete it — %@", it)) } ?: run { Toast.show(tr("Deleted %@", title)); onGone() } }
    }
}

private fun lengthOf(seconds: Int): String = android.icu.text.MeasureFormat.getInstance(java.util.Locale.getDefault(), android.icu.text.MeasureFormat.FormatWidth.WIDE).let { form ->
    val h = seconds / 3600; val m = seconds % 3600 / 60
    if (h > 0) form.formatMeasures(android.icu.util.Measure(h, android.icu.util.MeasureUnit.HOUR), android.icu.util.Measure(m, android.icu.util.MeasureUnit.MINUTE)) else form.formatMeasures(android.icu.util.Measure(m, android.icu.util.MeasureUnit.MINUTE))
}
fun songCount(n: Int) = if (n == 1) tr("1 song") else tr("%@ songs", n)
private fun bare(text: String) = text.count { it.isLetter() } <= 5

@Composable
fun DetailView(id: String, title: String, params: String? = null) {
    val model = remember { DetailModel(id, title, params) }
    LaunchedEffect(Auth.sessionEpoch) { model.load() }
    val page = model.page
    val back = LocalBack.current; val stack = LocalStack.current
    val list = rememberLazyListState()
    val artist = model.kind == ListKind.Artist
    var searching by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("") }
    val picture = if (artist) model.art?.hero?.url(1440, "jpg") ?: page?.thumbnailUrl else page?.thumbnailUrl
    var backdrop by remember { mutableStateOf<Backdrop?>(null) }
    LaunchedEffect(picture) { if (picture != null) backdrop = Backdrops.of(QueueEntry("page:$id", title, "", "", picture)) }
    val dark = colors.dark
    val tint = remember(backdrop, dark) { Backdrops.tint(backdrop, dark) }
    val accent = tint?.accent ?: colors.accent
    val menu = { menu(model) { back?.invoke() } }
    val atTop by remember { derivedStateOf { list.firstVisibleItemIndex == 0 } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth; val photo = minOf(wide / 0.95f, maxHeight * 0.55f)
        ListPage(
            model.title, list = list, large = false, top = if (artist) 0.dp else null,
            trailing = { if (page != null) MenuButton(menu, label = tr("More")) { RoundGlyph("ellipsis") } },
            titleShown = { list.firstVisibleItemIndex > 0 }, background = {
                val wash = tint?.wash
                if (wash != null) Box(Modifier.fillMaxWidth().then(if (artist) Modifier.fillMaxSize() else Modifier.height(520.dp)).background(Brush.verticalGradient(if (artist) listOf(wash, wash, wash.copy(alpha = 0.7f)) else listOf(wash, wash.copy(alpha = 0.35f), Color.Transparent)), alpha = if (artist && !dark) 0.38f else 1f))
            },
        ) {
            if (page == null) {
                if (model.error != null) item { EmptyState("bch-music-note", tr("Couldn't load"), model.error!!, Modifier.padding(top = 120.dp), tr("Retry")) { Player.scope.launch { model.load(true) } } }
                else item { DetailSkeleton(artist) }
                return@ListPage
            }
            item("head") { if (artist) ArtistHead(model, page, picture, photo, accent, dark, atTop) else ReleaseHead(model, page, wide, accent, searching, menu, atTop) { searching = !searching; filter = "" } }
            val latest = if (artist) latest(page) else null
            if (latest != null) item("latest") { LatestCard(latest.first) }
            val shown = page.songs.withIndex().filter { (_, song) -> filter.isEmpty() || song.title.contains(filter, true) || song.artist.contains(filter, true) }
            if (searching) item("search") { SearchBox(filter, tr("Search this list"), Modifier.padding(horizontal = 24.dp).padding(bottom = 12.dp)) { filter = it } }
            if (artist && page.songs.isNotEmpty()) item("top") {
                val songs = page.songs.take(20)
                Column(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
                    Text(tr("Top songs"), Type.sectionTitle, modifier = Modifier.padding(horizontal = 28.dp))
                    val column = (wide - 68.dp).coerceIn(260.dp, 360.dp)
                    Sideways(16.dp, 12.dp) { itemsIndexed(songs.chunked(4)) { c, four -> Column(Modifier.width(column)) { four.forEachIndexed { r, song -> SongRow(model.entry(song, page)) { model.play(c * 4 + r) } } } } }
                }
            } else {
                items(shown, key = { "s:${it.value.videoId}:${it.index}" }, contentType = { "song" }) { (index, song) ->
                    if (index >= page.songs.size - 4 && model.next != null) LaunchedEffect(page.songs.size) { model.more() }
                    SongRow(model.entry(song, page), Modifier.padding(horizontal = 16.dp).animateItem(), art = model.kind != ListKind.Album, number = index + 1, playlist = id.takeIf { page.playlistOwned == true }, onRemoved = { model.page = model.page?.let { now -> now.copy(songs = now.songs.filterNot { it === song || it.setVideoId != null && it.setVideoId == song.setVideoId }) } }) { model.play(index) }
                }
                if (page.songs.isNotEmpty()) item("sum") {
                    val seconds = page.songs.sumOf { QueueEntry.secondsOf(it.durationText)?.toInt() ?: 0 }
                    Box(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp), contentAlignment = Alignment.Center) {
                        if (model.next != null) Spinner() else Text(songCount(page.songs.size) + if (seconds >= 60) ", " + lengthOf(seconds) else "", Type.footnote.medium, colors.secondary)
                    }
                } else if (page.sections.isEmpty()) item("none") {
                    val mine = page.playlistOwned == true && Auth.signedIn
                    EmptyState("bch-music-note", tr("No tracks"), tr(if (mine) "This playlist is empty." else "This page has no playable tracks."), button = if (mine) tr("Delete Playlist") else null) { model.delete { back?.invoke() } }
                }
            }
            val more = model.suggested.filter { new -> page.songs.none { it.videoId == new.videoId } && (filter.isEmpty() || new.title.contains(filter, true)) }
            if (more.isNotEmpty()) {
                item("suggested") { Text(tr("Suggested"), Type.headline, modifier = Modifier.padding(start = 28.dp, top = 20.dp, bottom = 6.dp)) }
                items(more.keyed { "g:${it.videoId}" }, key = { it.first }) { (_, song) ->
                    val entry = model.entry(song, page)
                    Row(Modifier.padding(horizontal = 16.dp).animateItem(), verticalAlignment = Alignment.CenterVertically) {
                        SongRow(entry, Modifier.weight(1f)) { Player.playRadio(entry) }
                        if (page.playlistOwned == true && Auth.signedIn) Pressable({ Player.scope.launch { YouTube.add(id, listOf(song.videoId))?.let { Toast.failure(tr("Couldn't add it — %@", it)) } ?: run { model.suggested = model.suggested - song; model.page = model.page?.let { it.copy(songs = it.songs + song) }; Toast.show(tr("Added to %@", model.title)) } } }, Modifier.size(40.dp), label = tr("Add")) { SymbolIcon("plus.circle.fill", 22.dp, tint = colors.accent) }
                    }
                }
            }
            if (!artist) item("about") { About(page, false, accent) }
            items(page.sections.keyed { "x:${it.title}:${it.items.firstOrNull()?.browseId}" }, key = { it.first }) { (_, shelf) ->
                val cards = if (latest?.second === shelf) shelf.items.drop(1) else shelf.items
                if (cards.isNotEmpty()) Shelf(shelf.copy(items = if (artist) cards.take(5) else cards), Modifier.padding(top = 28.dp), 28.dp, onAll = if (artist && cards.size > 5) ({ stack?.push { GridPage(tr(shelf.title), cards) } }) else null)
            }
            if (artist) item("about") { About(page, true, accent) }
            item("end") { Box(Modifier.height(20.dp)) }
        }
    }
}

@Composable
private fun RoundGlyph(symbol: String) = Box(Modifier.size(44.dp).glass(), contentAlignment = Alignment.Center) { SymbolIcon(symbol, 17.dp) }

private fun menu(model: DetailModel, gone: () -> Unit): List<MenuBlock> {
    val page = model.page ?: return emptyList(); val id = model.id
    if (model.kind == ListKind.Artist) return listOf(MenuBlock(listOf(
        MenuRow(tr("Share"), "square.and.arrow.up") { Actions.share("https://music.youtube.com/channel/$id") },
        MenuRow(tr("Open in YouTube Music"), "arrow.up.right.square") { Actions.open("https://music.youtube.com/channel/$id") },
        MenuRow(tr(if (Actions.pinned(id)) "Unpin from Library" else "Pin to Library"), if (Actions.pinned(id)) "pin.slash" else "pin") { Actions.pin(id) },
    )))
    val mine = page.playlistOwned == true && Auth.signedIn
    val blocks = Actions.list(id, model.title, page.subtitle, page.thumbnailUrl, songs = if (model.next == null) model.songs else null, owned = mine)
    return blocks + listOfNotNull(
        if (page.songs.size > 2) MenuBlock(listOf(MenuRow(tr("Play by Tempo & Key"), "metronome") { model.byTempo() })) else null,
        if (mine) MenuBlock(listOf(
            MenuRow(tr("Playlist Privacy…"), "lock") { Alerts.show(tr("Playlist privacy"), null, *listOf("PRIVATE" to "Private", "UNLISTED" to "Unlisted", "PUBLIC" to "Public").map { (key, name) -> Alerts.Button(tr(name)) { Player.scope.launch { YouTube.privacy(id, key)?.let(Toast::failure) ?: Toast.show(tr(name)) } } }.toTypedArray(), Alerts.Button(tr("Cancel"), cancel = true)) },
            MenuRow(tr("Remove Duplicates"), "square.on.square") { model.removeDuplicates() },
            MenuRow(tr("Delete Playlist"), "trash", destructive = true) { model.delete(gone) },
        )) else null,
    )
}

@Composable
private fun CircleButton(symbol: String, label: String, side: Dp = 46.dp, on: Boolean = false, tint: Color = colors.accent, enabled: Boolean = true, onTap: () -> Unit) =
    Pressable({ Haptics.play(Haptic.Tap); onTap() }, Modifier.size(side).background(if (on) tint else colors.label.copy(alpha = 0.1f), CapsuleShape).graphicsLayer { alpha = if (enabled) 1f else 0.4f }, enabled = enabled, label = label) {
        SymbolIcon(symbol, side * 0.38f, tint = if (on) Color.White else colors.label)
    }

@Composable
private fun ArtistHead(model: DetailModel, page: DetailPage, picture: String?, tall: Dp, accent: Color, dark: Boolean, seen: Boolean) = Box(Modifier.fillMaxWidth().height(tall + 96.dp)) {
    Box(Modifier.fillMaxWidth().height(tall).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        drawRect(Brush.verticalGradient(0.48f to Color.Black, 0.6f to Color.Black.copy(alpha = 0.84f), 0.72f to Color.Black.copy(alpha = 0.5f), 0.84f to Color.Black.copy(alpha = 0.16f), 0.96f to Color.Transparent), blendMode = BlendMode.DstIn)
    }) {
        Crossfade(picture, animationSpec = Motion.easeInOut(0.35), label = "photo") { url -> if (url != null) AsyncImage(Artwork.sized(url, 1440), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = androidx.compose.ui.BiasAlignment(0f, -0.6f)) }
        val video = model.art?.video?.takeIf { !Prefs.bool("disable_artist_video") && NetworkState.canvasAllowed }
        MovingPicture(video, null, seen && !Navigation.player && !Navigation.settings, Modifier.fillMaxSize())
    }
    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 12.dp), Arrangement.spacedBy(20.dp), Alignment.CenterHorizontally) {
        val logo = model.art?.logo
        if (logo != null) BoxWithConstraints(Modifier.padding(horizontal = 24.dp)) {
            val height = minOf(maxWidth * 0.82f / logo.aspect, tall * 0.3f); val light = logo.background?.let { Color(0xFF000000 or it.toLong()).luminance() } ?: 1f
            AsyncImage(logo.url(1000, "png"), model.title, Modifier.size(height * logo.aspect, height), colorFilter = if (if (dark) light < 0.2f else light > 0.35f) ColorFilter.tint(colors.label) else null)
        } else Text(model.title, Type.largeTitle.bold.copy(fontSize = Type.largeTitle.fontSize * (36f / 34f)), modifier = Modifier.padding(horizontal = 24.dp), align = TextAlign.Center, lines = 2, shrink = 0.7f)
        val sub = page.subscription.takeIf { Auth.signedIn }; val follows = model.following ?: sub?.subscribed ?: false
        if (page.songs.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
            CircleButton("shuffle", tr("Shuffle"), 52.dp) { model.shuffle() }
            val key = model.art?.key?.let { Color(0xFF000000 or it.toLong()) }; val fill = if (!dark) accent else if (key != null && key.luminance() > 0.18f) key else Color.White
            val now = Player.isContext(model.id) && Player.isPlaying
            Pressable({ Haptics.play(Haptic.Tap); model.playAll() }, Modifier.size(70.dp).background(fill, CapsuleShape), label = tr(if (now) "Pause" else "Play")) { SymbolIcon(if (now) "pause.fill" else "play.fill", 28.dp, tint = if (dark) Color.Black else Color.White) }
            CircleButton(if (follows) "star.fill" else "star", tr(if (follows) "Unsubscribe" else "Subscribe"), 52.dp, follows, accent, sub != null) { model.follow() }
        } else if (sub != null) Pressable({ model.follow() }, Modifier.height(46.dp).glass()) { Row(Modifier.padding(horizontal = 22.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { SymbolIcon(if (follows) "star.fill" else "star", 16.dp); Text(tr(if (follows) "Unsubscribe" else "Subscribe"), Type.body.semibold) } }
    }
}

@Composable
private fun ReleaseHead(model: DetailModel, page: DetailPage, wide: Dp, accent: Color, searching: Boolean, menu: () -> List<MenuBlock>, seen: Boolean, onSearch: () -> Unit) {
    val sleeve = (wide * 0.5f).coerceIn(140.dp, 210.dp)
    val parts = page.subtitle.split('•', '·').map { it.trim() }.filter { it.isNotEmpty() }
    val year = parts.lastOrNull { PageWords.isYear(it) }; val word = parts.firstOrNull { PageWords.kind(it) != null }
    val album = model.kind == ListKind.Album
    val credit = parts.filter { it != year && it != word && !PageWords.isPrivacy(it) }.joinToString(", ").ifEmpty { if (album) page.songs.firstOrNull()?.artist.orEmpty() else "" }
    val by = page.songs.firstOrNull()?.artistId?.takeIf { album }
    val seconds = page.songs.sumOf { QueueEntry.secondsOf(it.durationText)?.toInt() ?: 0 }
    val info = listOfNotNull(year, if (page.songs.isEmpty()) null else if (model.next != null) tr("%@+ songs", page.songs.size) else songCount(page.songs.size), if (model.next == null && seconds >= 60) lengthOf(seconds) else null).joinToString(" · ")
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = 10.dp, bottom = 22.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
        Box(Modifier.size(sleeve)) {
            Cover(page.thumbnailUrl, sleeve, Modifier.shadow(18.dp, rounded(12.dp)), 12.dp)
            var clip by remember { mutableStateOf<MovingCovers.Clip?>(null) }
            LaunchedEffect(page.title, credit) { if (album && credit.isNotEmpty()) clip = MovingCovers.album(page.title.ifEmpty { model.title }, credit) }
            MovingPicture(clip?.square, clip?.fallbackUrl, seen && !Navigation.player && !Navigation.settings, Modifier.fillMaxSize().clip(rounded(12.dp)), 720)
        }
        Column(Modifier.padding(horizontal = 8.dp), Arrangement.spacedBy(5.dp), Alignment.CenterHorizontally) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Text(model.title, Type.largeTitle.bold, modifier = Modifier.weight(1f, false), align = TextAlign.Center, lines = 2, shrink = 0.7f); if (page.isExplicit == true) ExplicitMark(size = 18.dp) }
            if (credit.isNotEmpty()) Text(credit, Type.title3, accent, if (by != null) Modifier.tap { Pages.browse(by, credit) } else Modifier, lines = 1)
            if (info.isNotEmpty()) Text(info, Type.subheadline, colors.secondary, lines = 1)
        }
        if (page.songs.isNotEmpty()) Row(Modifier.padding(top = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            CircleButton("shuffle", tr("Shuffle")) { model.shuffle() }
            val now = Player.isContext(model.id) && Player.isPlaying
            Pressable({ Haptics.play(Haptic.Tap); model.playAll() }, Modifier.size(76.dp, 46.dp).background(colors.accent, CapsuleShape), label = tr(if (now) "Pause" else "Play")) { SymbolIcon(if (now) "pause.fill" else "play.fill", 20.dp, tint = Color.White) }
            if (Auth.signedIn && page.libraryPlaylistId != null) CircleButton(if (model.saved) "checkmark" else "plus", tr(if (model.saved) "Remove from Library" else "Add to Library"), on = model.saved, tint = accent) { model.save() }
            CircleButton(if (searching) "xmark" else "magnifyingglass", tr(if (searching) "Close search" else "Search this list"), on = searching, tint = accent, onTap = onSearch)
            MenuButton(menu, label = tr("More actions")) { Box(Modifier.size(46.dp).background(colors.label.copy(alpha = 0.1f), CapsuleShape), contentAlignment = Alignment.Center) { SymbolIcon("ellipsis", 17.dp) } }
        }
    }
}

/** What an artist brought out last, and the shelf it was announced on. */
private fun latest(page: DetailPage): Pair<ShelfItem, HomeShelf?>? {
    page.sections.firstOrNull { it.items.isNotEmpty() && it.title.contains("latest release", true) }?.let { return it.items[0] to it }
    val releases = page.sections.filter { it.items.firstOrNull()?.browseId?.startsWith("MPRE") == true }
    if (releases.size > 1 && releases[0].items.size == 1) return releases[0].items[0] to releases[0]
    val year = Regex("\\b(19|20)\\d{2}\\b")
    return page.sections.flatMap { it.items }.filter { it.browseId?.startsWith("MPRE") == true }.maxByOrNull { year.find(it.subtitle)?.value?.toInt() ?: 0 }?.let { it to null }
}

@Composable
private fun LatestCard(card: ShelfItem) = Row(
    Modifier.padding(horizontal = 16.dp).padding(bottom = 10.dp).fillMaxWidth().clip(rounded(24.dp)).background(colors.label.copy(alpha = 0.06f)).border(0.5.dp, colors.label.copy(alpha = 0.08f), rounded(24.dp)).held({ Actions.card(card) }) { open(card) }.padding(12.dp),
    Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
) {
    Cover(card.thumbnailUrl, 88.dp, radius = 12.dp)
    Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
        Text(tr("Latest Release").uppercase(), Type.caption.semibold.copy(letterSpacing = androidx.compose.ui.unit.TextUnit(0.6f, androidx.compose.ui.unit.TextUnitType.Sp)), colors.secondary, lines = 1)
        Text(card.title, Type.headline, lines = 2)
        if (card.subtitle.isNotEmpty()) Text(card.subtitle, Type.subheadline, colors.secondary, lines = 1)
    }
    SymbolIcon("chevron.forward", 14.dp, tint = colors.tertiary)
}

@Composable
private fun About(page: DetailPage, artist: Boolean, accent: Color) {
    val words = page.description?.takeIf { it.isNotEmpty() }
    val stats = if (artist) listOfNotNull(
        page.subscriberCountText?.takeIf { it.isNotEmpty() }?.let { "person.2.fill" to if (bare(it)) tr("%@ subscribers", it) else it },
        page.monthlyListenerCount?.takeIf { it.isNotEmpty() }?.let { val n = it.replace("monthly audience", "").trim(); "waveform" to if (bare(n)) tr("%@ monthly listeners", n) else it },
    ) else emptyList()
    if (page.type == BrowseType.PLAYLIST || words == null && stats.isEmpty()) return
    var whole by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 28.dp).padding(top = 28.dp), Arrangement.spacedBy(10.dp)) {
        Text(tr(if (artist) "About the artist" else "About the album"), Type.sectionTitle)
        if (words != null) {
            val folds = artist && words.length > 280
            Text(words, Type.callout, colors.secondary, lines = if (folds && !whole) 5 else Int.MAX_VALUE)
            if (folds) Text(tr(if (whole) "Less" else "More"), Type.callout.semibold, accent, Modifier.tap { whole = !whole })
        }
        for ((symbol, text) in stats) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.width(22.dp)) { SymbolIcon(symbol, 15.dp, tint = colors.secondary) }; Text(text, Type.subheadline, colors.secondary) }
    }
}

@Composable
private fun DetailSkeleton(artist: Boolean) = Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = if (artist) 160.dp else 10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
    if (artist) Skeleton(Modifier.size(150.dp), 75.dp) else Skeleton(Modifier.size(200.dp), 12.dp)
    Skeleton(Modifier.size(190.dp, 28.dp), 6.dp); Skeleton(Modifier.size(120.dp, 16.dp), 5.dp)
    Box(Modifier.height(12.dp)); repeat(7) { SkeletonRow() }
}
