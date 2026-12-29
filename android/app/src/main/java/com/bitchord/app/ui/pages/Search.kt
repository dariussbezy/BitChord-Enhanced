package com.bitchord.app.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.bitchord.app.data.Auth
import com.bitchord.app.data.Downloads
import com.bitchord.app.data.Files
import com.bitchord.app.data.LikedSongs
import com.bitchord.app.data.LocalMusic
import com.bitchord.app.data.Look
import com.bitchord.app.data.MusicLanguages
import com.bitchord.app.data.PlayerSwitch
import com.bitchord.app.data.Prefs
import com.bitchord.app.data.YouTube
import com.bitchord.app.player.Player
import com.bitchord.app.player.QueueEntry
import com.bitchord.app.ui.kit.ButtonLook
import com.bitchord.app.ui.kit.CapsuleButton
import com.bitchord.app.ui.kit.Cover
import com.bitchord.app.ui.kit.EmptyState
import com.bitchord.app.ui.kit.ExplicitMark
import com.bitchord.app.ui.kit.Field
import com.bitchord.app.ui.kit.MenuButton
import com.bitchord.app.ui.kit.Pressable
import com.bitchord.app.ui.kit.Segments
import com.bitchord.app.ui.kit.Skeleton
import com.bitchord.app.ui.kit.SkeletonRow
import com.bitchord.app.ui.kit.SymbolIcon
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.bold
import com.bitchord.app.ui.kit.colors
import com.bitchord.app.ui.kit.held
import com.bitchord.app.ui.kit.keyed
import com.bitchord.app.ui.kit.medium
import com.bitchord.app.ui.kit.rounded
import com.bitchord.app.ui.kit.semibold
import com.bitchord.app.ui.kit.tap
import com.bitchord.app.ui.kit.tr
import com.bitchord.app.ui.root.Actions
import com.bitchord.app.ui.root.ListPage
import com.bitchord.app.ui.root.LocalStack
import com.bitchord.app.ui.root.Pages
import com.bitchord.app.ui.root.PlaylistSheets
import com.music.bitchord.data.model.SearchHit
import com.music.bitchord.data.model.ShelfItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

val SearchHit.isBrowse get() = kind == "browse" && browseId != null
val SearchHit.isTrack get() = !isBrowse && videoId != null
val SearchHit.key get() = videoId ?: browseId ?: title
fun SearchHit.item() = ShelfItem(title, subtitle, thumbnailUrl, videoId.takeIf { !isBrowse }, browseId.takeIf { isBrowse }, isExplicit, isVideo)
fun SearchHit.entry(): QueueEntry { val id = videoId.orEmpty(); return QueueEntry(id, title, credit, if (id.startsWith("src:") || id.startsWith("saavn:")) id else "yt:$id", thumbnailUrl, durationText, albumName, artistId = artistId, albumId = albumId, setVideoId = setVideoId, isExplicit = isExplicit, isVideo = isVideo) }

/** The artist out of "Song • Artist • 3:20". */
val SearchHit.credit: String get() { val raw = subtitle.trim(); if (raw.equals("Unknown artist", true)) return ""; if (" • " !in raw) return raw
    return raw.split(" • ").map { it.trim() }.firstOrNull { it.isNotEmpty() && it.lowercase() !in setOf("song", "video", "album", "single", "ep", "artist", "playlist") && !it.matches(Regex("\\d+:\\d{2}")) } ?: raw }

/** What was looked for and opened from the search page. */
object Recents {
    @Serializable data class One(val id: String, val title: String, val subtitle: String = "", val artworkUrl: String? = null, val entityType: String = "QUERY", val timestamp: Long = System.currentTimeMillis()) {
        val isQuery get() = entityType == "QUERY" || id.startsWith("q:")
        val label get() = when (entityType) { "TRACK" -> tr("Song"); "ALBUM" -> tr("Album"); "ARTIST" -> tr("Artist"); "PLAYLIST" -> tr("Playlist"); else -> tr("Search") }
    }
    private val kind = ListSerializer(One.serializer())
    var all by mutableStateOf(runCatching { Files.json.decodeFromString(kind, Prefs.string("search_history").ifEmpty { "[]" }) }.getOrDefault(emptyList())); private set
    private fun save(new: List<One>) { all = new; Prefs.put("search_history", Files.json.encodeToString(kind, new)) }
    fun add(one: One) = save((listOf(one) + all.filterNot { it.id.equals(one.id, true) }).take(20))
    fun remove(id: String) = save(all.filterNot { it.id.equals(id, true) })
    fun clear() = save(emptyList())
    fun add(hit: SearchHit) = add(One(hit.key, hit.title, hit.subtitle, hit.thumbnailUrl, if (hit.isTrack) "TRACK" else hit.browseType?.uppercase() ?: "PLAYLIST"))
}

object SearchModel {
    enum class Source(val word: String) { YouTube("YouTube"), Library("Library"), Addons("Addons") }
    val scopes = listOf("all" to "All", "songs" to "Songs", "videos" to "Videos", "albums" to "Albums", "artists" to "Artists", "playlists" to "Playlists")
    var words by mutableStateOf(""); private set
    var source by mutableStateOf(Source.YouTube); private set
    var scope by mutableStateOf("all"); private set
    var hits by mutableStateOf<List<SearchHit>>(emptyList()); private set
    var searched by mutableStateOf(""); private set
    var busy by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    var next by mutableStateOf<String?>(null); private set
    var completions by mutableStateOf<List<String>>(emptyList()); private set
    var typed by mutableStateOf<List<SearchHit>>(emptyList()); private set
    var typing by mutableStateOf(false); private set
    private var job: Job? = null
    private var suggesting: Job? = null
    private var typingJob: Job? = null
    val term get() = words.trim()
    val editing get() = term.isNotEmpty() && term != searched

    fun write(text: String) {
        words = text; suggesting?.cancel(); typingJob?.cancel(); typing = false
        if (term.isEmpty()) { job?.cancel(); searched = ""; hits = emptyList(); error = null; busy = false; next = null }
        if (source != Source.YouTube || term.length < 2 || term == searched) { completions = emptyList(); typed = emptyList(); return }
        val now = term
        suggesting = Player.scope.launch { delay(250); completions = YouTube.suggestions(now) }
        typing = true
        typingJob = Player.scope.launch { delay(350); typed = try { lifted(YouTube.typed(now).hits, now) } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }; typing = false }
    }
    private suspend fun lifted(hits: List<SearchHit>, term: String) = MusicLanguages.lifted(hits, term) { if (it.isTrack && it.kind != "top") it.title to it.subtitle else null }
    fun change(to: Source) { source = to; searched = ""; hits = emptyList(); error = null; next = null; completions = emptyList(); typed = emptyList(); if (term.isNotEmpty() && to != Source.Library) go() }
    fun change(to: String) { scope = to; if (term.isNotEmpty()) go() }

    fun go(text: String = words) {
        words = text; val now = term
        if (now.isEmpty() || source == Source.Library) return
        job?.cancel(); suggesting?.cancel(); typingJob?.cancel(); typing = false; completions = emptyList(); typed = emptyList()
        busy = true; error = null; next = null; searched = now
        if (source == Source.YouTube) Recents.add(Recents.One("q:${now.lowercase()}", now))
        job = Player.scope.launch {
            try {
                if (source == Source.Addons) hits = YouTube.addons(now)
                else { val found = YouTube.search(now, scope); hits = lifted(found.hits, now); next = found.next }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                Auth.reportIfExpired(e.message); hits = emptyList()
                error = if (source == Source.Addons) tr("Couldn't reach your sources. %@", e.message.orEmpty()) else tr("Couldn't reach the music service. Check your connection and try again.")
            }
            busy = false
        }
    }
    suspend fun more() {
        val token = next ?: return; val now = searched; val part = scope; next = null
        val found = try { YouTube.moreSearch(token, part) } catch (e: CancellationException) { throw e } catch (_: Exception) { return }
        if (searched != now || scope != part) return
        val known = hits.mapTo(HashSet()) { it.key }; val added = found.hits.filter { known.add(it.key) }
        hits = hits + added; next = found.next?.takeIf { it != token && added.isNotEmpty() }
    }
}

@Composable
fun SearchPage() {
    val model = SearchModel; val focus = remember { FocusRequester() }; val keyboard = LocalFocusManager.current
    val stack = LocalStack.current
    LaunchedEffect(Unit) { Moods.load() }
    LaunchedEffect(stack?.again) { if ((stack?.again ?: 0) > 0) runCatching { focus.requestFocus() } }
    fun go(text: String = model.words) { model.go(text); keyboard.clearFocus() }
    ListPage(tr("Search"), trailing = { AccountButton() }) {
        item("field") {
            Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp), Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth().background(colors.fill, rounded(14.dp)).padding(horizontal = 12.dp, vertical = 11.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    SymbolIcon("magnifyingglass", 16.dp, tint = colors.secondary)
                    Field(model.words, model::write, tr("Songs, albums, artists"), Modifier.weight(1f).focusRequester(focus), options = KeyboardOptions(imeAction = ImeAction.Search), onDone = { go() })
                    if (model.words.isNotEmpty()) Pressable({ model.write("") }, label = tr("Clear")) { SymbolIcon("xmark.circle.fill", 17.dp, tint = colors.secondary) }
                }
                Segments(SearchModel.Source.entries.map { it to tr(it.word) }, model.source) { model.change(it) }
            }
        }
        when {
            model.source == SearchModel.Source.Library -> library(model.term)
            model.term.isEmpty() -> landing(::go)
            model.busy -> items(8) { Box(Modifier.padding(horizontal = 24.dp)) { SkeletonRow() } }
            model.source == SearchModel.Source.YouTube && model.editing -> typing(::go)
            model.error != null -> item { EmptyState("bch-search", tr("Search unavailable"), model.error!!) }
            model.searched.isEmpty() -> item { EmptyState("bch-search", tr("Addons"), tr("Search your addons. Their addresses and order live in Settings ▸ Sources.")) }
            else -> found()
        }
    }
}

private fun LazyListScope.landing(go: (String) -> Unit) {
    if (SearchModel.source == SearchModel.Source.Addons) { item { EmptyState("bch-search", tr("Addons"), tr("Search your addons. Their addresses and order live in Settings ▸ Sources.")) }; return }
    val recent = Recents.all
    if (recent.isNotEmpty()) item("recent") {
        Column(Modifier.padding(top = 4.dp, bottom = 28.dp), Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { Text(tr("Recently Searched"), Type.title3.bold); Text(tr("Clear"), Type.callout, colors.accent, Modifier.tap { Recents.clear() }) }
            Sideways(16.dp, 12.dp) { items(recent, key = { it.id }) { RecentCard(it, Modifier.animateItem(), go) } }
        }
    }
    item("browse") { Text(tr("Browse Categories"), Type.title3.bold, modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 14.dp)) }
    val all = Moods.sections?.flatMap { it.items }
    if (all == null && Moods.error != null) item { EmptyState("square.grid.2x2", tr("Couldn't load"), Moods.error!!, button = tr("Retry")) { Moods.load(true) } }
    else if (all == null) grid(List(10) { it }, 2, 12.dp, 16.dp) { _, side -> Skeleton(Modifier.padding(bottom = 12.dp).size(side, side / 1.75f), 13.dp) }
    else grid(all, 2, 12.dp, 16.dp) { mood, side -> Box(Modifier.padding(bottom = 12.dp)) { MoodCard(mood, side, small = true) } }
}

@Composable
private fun RecentCard(one: Recents.One, modifier: Modifier, go: (String) -> Unit) = Row(modifier.width(252.dp).background(colors.label.copy(alpha = 0.055f), rounded(13.dp)).padding(horizontal = 12.dp, vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Row(Modifier.weight(1f).tap {
        if (one.isQuery) go(one.title) else { Recents.add(one); if (one.entityType == "TRACK") Player.playRadio(QueueEntry(one.id, one.title, one.subtitle, "yt:${one.id}", one.artworkUrl)) else Pages.browse(one.id, one.title) }
    }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        if (one.isQuery) Box(Modifier.size(52.dp).background(colors.fill, rounded(8.dp)), contentAlignment = Alignment.Center) { SymbolIcon("magnifyingglass", 18.dp, tint = colors.secondary) } else Cover(one.artworkUrl, 52.dp, radius = 8.dp, circle = one.entityType == "ARTIST")
        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) { Text(one.title, Type.subheadline.semibold, lines = 1); Text(if (one.isQuery || one.subtitle.isEmpty()) one.label else "${one.subtitle} · ${one.label}", Type.caption, colors.secondary, lines = 1) }
    }
    Pressable({ Recents.remove(one.id) }, Modifier.size(28.dp), label = tr("Remove")) { SymbolIcon("xmark", 11.dp, tint = colors.tertiary) }
}

private fun LazyListScope.typing(go: (String) -> Unit) {
    val model = SearchModel; val shown = model.typed.distinctBy { it.key }.take(15)
    val tracks = shown.filter { !it.isBrowse }.sortedBy { it.isVideo }; val songs = tracks.take(6); val others = shown.filter { it.isBrowse } + tracks.drop(6)
    fun songs() {
        if (songs.isNotEmpty()) { header("Songs"); items(songs, key = { "t:${it.key}" }) { Hit(it, Modifier.animateItem()) { Player.playRadio(it.entry()) } } }
        else if (model.typing && model.typed.isEmpty()) { header("Songs"); items(6) { Box(Modifier.padding(horizontal = 24.dp)) { SkeletonRow() } } }
    }
    fun words() { header("Suggestions"); item("q") { Suggestion(tr("Search “%@”", model.term), null) { go(model.term) } }; items(model.completions.filterNot { it.trim().equals(model.term, true) }.keyed { "c:$it" }, key = { it.first }) { (_, text) -> Suggestion(text, { model.write(text) }) { go(text) } } }
    if (Look.on(PlayerSwitch.SongsFirst)) { songs(); words() } else { words(); songs() }
    items(others, key = { "o:${it.key}" }) { Hit(it, Modifier.animateItem()) { Player.playRadio(it.entry()) } }
    val recent = Recents.all.filter { it.title.contains(model.term, true) }.ifEmpty { Recents.all }.take(3)
    if (recent.isNotEmpty()) { header("Recent"); items(recent, key = { "r:${it.id}" }) { Suggestion(it.title, { model.write(it.title) }) { go(it.title) } } }
}
private fun LazyListScope.header(title: String) = item("h:$title") { Text(tr(title), Type.footnote.semibold, colors.secondary, Modifier.padding(start = 24.dp, top = 14.dp, bottom = 6.dp)) }

@Composable
private fun Suggestion(text: String, fill: (() -> Unit)?, onTap: () -> Unit) = Row(Modifier.fillMaxWidth().tap(onTap = onTap).padding(start = 24.dp, end = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    SymbolIcon("magnifyingglass", 16.dp, tint = colors.secondary)
    Text(text, Type.body, modifier = Modifier.weight(1f).padding(vertical = 11.dp), lines = 1)
    if (fill != null) Pressable(fill, Modifier.size(40.dp, 32.dp), label = tr("Edit")) { SymbolIcon("arrow.up.left", 15.dp, tint = colors.secondary) }
}

@Composable
private fun Hit(hit: SearchHit, modifier: Modifier = Modifier, onPlay: () -> Unit) {
    if (hit.isTrack) return SongRow(hit.entry(), modifier.padding(horizontal = 16.dp)) { Recents.add(hit); onPlay() }
    Row(modifier.fillMaxWidth().held({ Actions.card(hit.item()) }) { Recents.add(hit); Pages.browse(hit.browseId.orEmpty(), hit.title) }.padding(horizontal = 24.dp, vertical = 6.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Cover(hit.thumbnailUrl, 48.dp, radius = 8.dp, circle = hit.browseType.equals("ARTIST", true))
        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) { Text(hit.title, Type.body.medium, lines = 1); if (hit.subtitle.isNotEmpty()) Text(hit.subtitle, Type.subheadline, colors.secondary, lines = 1) }
    }
}

private fun LazyListScope.found() {
    val model = SearchModel
    if (model.source == SearchModel.Source.YouTube) item("chips") { LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(model.scopes) { (key, word) -> Chip(tr(word), key == model.scope) { model.change(key) } } } }
    if (model.hits.isEmpty()) { item { EmptyState("bch-search", tr("No results"), tr("Nothing found for “%@”.", model.searched)) }; return }
    val top = model.hits.firstOrNull { it.kind == "top" }.takeIf { model.scope == "all" }
    val rest = if (top != null) model.hits.filter { it.kind != "top" } else model.hits
    if (top != null) item("top") { TopResult(top) }
    val tracks = rest.filter { it.isTrack }
    fun play(hit: SearchHit) { val all = tracks.map { it.entry() }; if (model.scope == "songs") Player.playRadio(hit.entry()) else Player.play(all, tracks.indexOf(hit).coerceAtLeast(0), tr("Search")) }
    if (model.scope == "all" && model.source == SearchModel.Source.YouTube) {
        val kinds = listOf("Songs" to tracks) + listOf("ARTIST" to "Artists", "ALBUM" to "Albums", "PLAYLIST" to "Playlists").map { (type, name) -> name to rest.filter { it.isBrowse && it.browseType.equals(type, true) } } + ("More" to rest.filter { it.isBrowse && it.browseType?.uppercase() !in setOf("ARTIST", "ALBUM", "PLAYLIST") })
        for ((name, hits) in kinds) if (hits.isNotEmpty()) { item("s:$name") { Text(tr(name), Type.title3.bold, modifier = Modifier.padding(start = 24.dp, top = 16.dp, bottom = 6.dp)) }; items(hits.keyed { "$name:${it.key}" }, key = { it.first }) { (_, hit) -> Hit(hit) { play(hit) } } }
    } else { item("gap") { Box(Modifier.height(10.dp)) }; items(rest.keyed { "a:${it.key}" }, key = { it.first }) { (_, hit) -> Hit(hit) { play(hit) } } }
    if (model.next != null) item("more:${model.hits.size}") { LaunchedEffect(Unit) { model.more() }; Box(Modifier.padding(horizontal = 24.dp)) { SkeletonRow() } }
}

@Composable
private fun TopResult(hit: SearchHit) = Column(Modifier.padding(horizontal = 24.dp).padding(top = 16.dp, bottom = 8.dp), Arrangement.spacedBy(10.dp)) {
    val now = playingOf(hit.videoId)
    fun play() { if (hit.isTrack) { Recents.add(hit); if (now != null) Player.toggle() else Player.playRadio(hit.entry()) } else Pages.browse(hit.browseId.orEmpty(), hit.title) }
    Text(tr("Top result"), Type.headline)
    Column(Modifier.fillMaxWidth().clip(rounded(14.dp)).background(colors.label.copy(alpha = 0.06f)).held({ Actions.card(hit.item()) }) { play() }.padding(14.dp), Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(hit.thumbnailUrl, 72.dp, radius = 10.dp, circle = hit.browseType.equals("ARTIST", true))
            Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) { Text(hit.title, Type.headline, modifier = Modifier.weight(1f, false), lines = 2); if (hit.isExplicit == true) ExplicitMark() }
                if (hit.subtitle.isNotEmpty()) Text(hit.subtitle, Type.subheadline, colors.secondary, lines = 1)
                hit.albumName?.takeIf { it.isNotEmpty() }?.let { album -> Text(album, Type.subheadline, colors.accent, Modifier.tap { hit.albumId?.let { Pages.browse(it, album) } ?: SearchModel.go("${hit.subtitle} $album") }, lines = 1) }
            }
            MenuButton({ Actions.card(hit.item()) }, Modifier.size(36.dp), label = tr("More")) { SymbolIcon("ellipsis", 16.dp, tint = colors.secondary) }
        }
        if (hit.isTrack) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CapsuleButton(tr(if (now == true) "Pause" else "Play"), symbol = if (now == true) "pause.fill" else "play.fill", look = if (now != null) ButtonLook.Tinted else ButtonLook.Gray, height = 36.dp, style = Type.callout.semibold) { play() }
            CapsuleButton(tr("Add to Playlist"), symbol = "text.badge.plus", look = ButtonLook.Gray, height = 36.dp, style = Type.callout.semibold) { PlaylistSheets.pick(listOf(hit.videoId!!), hit.title) }
        }
    }
}

/** What the phone and the account already have. */
private fun LazyListScope.library(term: String) {
    if (term.isEmpty()) { item { EmptyState("bch-library", tr("Search your library"), tr("Songs, albums, artists and playlists you saved, downloads and music on this phone.")) }; return }
    val words = term.lowercase().split(' ').filter { it.isNotEmpty() }
    fun fits(vararg text: String?) = words.all { word -> text.any { it?.contains(word, true) == true } }
    val songs = (LikedSongs.songs + LibraryModel.songs + LibraryModel.history + Downloads.entries).distinctBy { it.id }.filter { fits(it.title, it.artist, it.albumName) }
    val device = LocalMusic.tracks.map { it.entry }.filter { fits(it.title, it.artist, it.albumName) }
    val cards = listOf("Albums", "Artists", "Playlists").map { it to LibraryModel.shelf(it).filter { item -> fits(item.title, item.subtitle) } }.filter { it.second.isNotEmpty() }
    if (songs.isEmpty() && device.isEmpty() && cards.isEmpty()) { item { EmptyState("bch-search", tr("No results"), tr("Nothing found for “%@”.", term)) }; return }
    if (songs.isNotEmpty()) { header("Songs"); songs(songs, tr("Library"), "search:library") }
    if (device.isNotEmpty()) { header("On Device"); items(device, key = { "d:${it.id}" }) { song -> SongRow(song, Modifier.padding(horizontal = 16.dp)) { Player.play(device, device.indexOf(song), tr("On Device")) } } }
    for ((name, all) in cards) { header(name); items(all.keyed { "$name:${it.browseId}" }, key = { it.first }) { (_, it) -> Hit(SearchHit("browse", null, it.title, it.subtitle, it.thumbnailUrl, browseId = it.browseId, browseType = name.dropLast(1).uppercase())) { } } }
}
