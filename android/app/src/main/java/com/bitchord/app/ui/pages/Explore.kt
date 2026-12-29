package com.bitchord.app.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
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
import com.bitchord.app.ui.kit.keyed
import com.bitchord.app.ui.root.said
import com.bitchord.app.data.Auth
import com.bitchord.app.data.Files
import com.bitchord.app.data.YouTube
import com.bitchord.app.player.Player
import com.bitchord.app.player.QueueEntry
import com.bitchord.app.ui.kit.CoverFill
import com.bitchord.app.ui.kit.EmptyState
import com.bitchord.app.ui.kit.Glyph
import com.bitchord.app.ui.kit.Pressable
import com.bitchord.app.ui.kit.Skeleton
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.bold
import com.bitchord.app.ui.kit.colors
import com.bitchord.app.ui.kit.held
import com.bitchord.app.ui.kit.rounded
import com.bitchord.app.ui.kit.semibold
import com.bitchord.app.ui.kit.tr
import com.bitchord.app.ui.player.Backdrop
import com.bitchord.app.ui.player.Backdrops
import com.bitchord.app.ui.root.Actions
import com.bitchord.app.ui.root.ListPage
import com.bitchord.app.ui.root.LocalStack
import com.bitchord.app.ui.root.Navigation
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.MoodGenre
import com.music.bitchord.data.model.MoodGenreSection
import com.music.bitchord.data.model.ShelfItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** YouTube's moods and genres, for Explore and for the search page. */
object Moods {
    var sections by mutableStateOf<List<MoodGenreSection>?>(null); private set
    var error by mutableStateOf<String?>(null); private set
    val covers = mutableStateMapOf<String, String>()
    private val kind = kotlinx.serialization.builtins.MapSerializer(kotlinx.serialization.serializer<String>(), kotlinx.serialization.serializer<String>())
    private var job: Job? = null
    fun key(mood: MoodGenre) = "${mood.browseId}|${mood.params}"

    fun load(force: Boolean = false) {
        if (!force && sections != null || job?.isActive == true) return
        if (covers.isEmpty()) Files.read("mood-covers.json", kind)?.let(covers::putAll)
        error = null
        job = Player.scope.launch {
            try { sections = YouTube.moods() } catch (e: CancellationException) { throw e } catch (e: Exception) { if (sections == null) error = said(e); return@launch }
            val gate = Semaphore(4)
            coroutineScope { for (mood in sections.orEmpty().flatMap { it.items }) if (mood.thumbnailUrl == null && key(mood) !in covers) async { gate.withPermit { runCatching { YouTube.moodCover(mood.browseId, mood.params) }.getOrNull()?.let { covers[key(mood)] = it } } } }
            Files.write("mood-covers.json", kind, covers.toMap())
        }
    }
}

object ExploreModel {
    var shelves by mutableStateOf<List<HomeShelf>?>(null); private set
    var error by mutableStateOf<String?>(null); private set
    private var job: Job? = null
    private var epoch = -1
    fun load(force: Boolean = false) {
        if (!force && shelves != null && epoch == Auth.sessionEpoch || !force && job?.isActive == true) return
        epoch = Auth.sessionEpoch; job?.cancel(); error = null
        job = Player.scope.launch { try { YouTube.front(false) { feed, _ -> shelves = feed.shelves } } catch (e: CancellationException) { throw e } catch (e: Exception) { if (shelves == null) error = said(e) } }
    }
}

@Composable
fun ExplorePage() {
    LaunchedEffect(Auth.sessionEpoch) { ExploreModel.load(); Moods.load() }
    ListPage(tr("Explore"), trailing = { AccountButton() }, spacing = 28.dp) {
        val shelves = ExploreModel.shelves
        if (shelves != null) items(shelves.keyed { it.title }, key = { it.first }) { Shelf(it.second) }
        else if (ExploreModel.error != null) item { EmptyState("square.grid.2x2", tr("Couldn't load"), ExploreModel.error!!, button = tr("Retry")) { ExploreModel.load(true) } }
        else items(2) { SkeletonShelf() }
        for ((id, section) in Moods.sections.orEmpty().keyed { "m:${it.title}" }) {
            item(id) { Heading(section.title, Modifier.padding(horizontal = 20.dp)) }
            grid(section.items, 2, 12.dp) { mood, side -> MoodCard(mood, side) }
        }
    }
}

/** A mood's card: its cover in the card's own colour, and a stripe at the side. */
@Composable
fun MoodCard(mood: MoodGenre, width: Dp, small: Boolean = false) {
    val stack = LocalStack.current
    val palette = listOf(0xFFE82E59, 0xFFFA781F, 0xFFE8AB0A, 0xFF2B9678, 0xFF148CBD, 0xFF6166D4, 0xFFA84FAD, 0xFFC73B30)
    val accent = Color(palette[((mood.title.fold(0) { h, c -> h * 31 + c.code } and 0x7fffffff) % palette.size)])
    val url = mood.thumbnailUrl ?: Moods.covers[Moods.key(mood)]
    val shape = rounded(if (small) 13.dp else 18.dp)
    Pressable({ stack?.push { MoodPage(mood) } }, Modifier.size(width, width / if (small) 1.75f else 1.72f).clip(shape).background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.85f), accent))).border(0.5.dp, Color.White.copy(alpha = 0.12f), shape), scale = 0.97f, label = mood.title) {
        if (url != null) CoverFill(url, width, Modifier.matchParentSize())
        Box(Modifier.matchParentSize().background(accent.copy(alpha = if (url == null) 0f else 0.24f)))
        if (!small) Box(Modifier.align(Alignment.CenterStart).fillMaxHeight().fillMaxWidth(0.28f).background(Brush.horizontalGradient(listOf(accent.copy(alpha = 0.7f), Color.Transparent))))
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.62f))))
        Text(tr(mood.title), if (small) Type.headline else Type.headline.bold, Color.White, Modifier.align(Alignment.BottomStart).padding(14.dp), lines = 2)
    }
}

@Composable
fun MoodPage(mood: MoodGenre) {
    var shelves by remember { mutableStateOf<List<HomeShelf>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var again by remember { mutableStateOf(0) }
    LaunchedEffect(again) { error = null; try { shelves = YouTube.mood(mood.browseId, mood.params).shelves } catch (e: CancellationException) { throw e } catch (e: Exception) { error = said(e) } }
    ListPage(tr(mood.title), spacing = 28.dp) {
        val all = shelves
        if (error != null) item { EmptyState("bch-music-note", tr("Couldn't load"), error!!, button = tr("Retry")) { again++ } }
        else if (all == null) items(3) { SkeletonShelf() } else if (all.size == 1) cards(all[0].items) else items(all.keyed { it.title }, key = { it.first }) { Shelf(it.second) }
    }
}

// ---- Radio -----------------------------------------------------------------

object RadioModel {
    class Mixes(val stations: List<ShelfItem>, val yours: List<ShelfItem>, val moods: List<HomeShelf>) { val empty get() = stations.isEmpty() && yours.isEmpty() && moods.isEmpty() }
    var mixes by mutableStateOf<Mixes?>(null)
    var error by mutableStateOf<String?>(null); private set
    private var epoch = -1
    private var job: Job? = null
    fun load(force: Boolean = false) {
        if (!Auth.signedIn || !force && epoch == Auth.sessionEpoch && (mixes != null || job?.isActive == true)) return
        if (epoch != Auth.sessionEpoch) mixes = null
        epoch = Auth.sessionEpoch; error = null; job?.cancel()
        job = Player.scope.launch { try { mixes = group(YouTube.madeForYou().shelves.flatMap { it.items }) } catch (e: CancellationException) { throw e } catch (e: Exception) { Auth.reportIfExpired(e.message); if (mixes == null) error = said(e) } }
    }

    private val signature = listOf("my supermix", "discover mix", "new release mix", "replay mix", "archive mix", "liked music")
    private val supermix = Regex("^(.+?)\\s+supermix$", RegexOption.IGNORE_CASE)
    private val numbered = Regex("^(.+?)\\s+mix\\s*(\\d+)$", RegexOption.IGNORE_CASE)
    fun group(all: List<ShelfItem>): Mixes {
        val stations = ArrayList<Pair<Int, ShelfItem>>(); val yours = ArrayList<ShelfItem>(); val moods = LinkedHashMap<String, ArrayList<Pair<Int, ShelfItem>>>()
        for (mix in all.distinctBy { it.browseId ?: it.title }) {
            val name = mix.title.trim(); val rank = signature.indexOf(name.lowercase())
            val one = supermix.find(name); val many = numbered.find(name)
            if (rank >= 0) stations += rank to mix
            else if (one != null) moods.getOrPut(one.groupValues[1]) { ArrayList() } += 0 to mix
            else if (many != null && !many.groupValues[1].equals("my", true)) moods.getOrPut(many.groupValues[1]) { ArrayList() } += (many.groupValues[2].toIntOrNull() ?: Int.MAX_VALUE) to mix
            else yours += mix
        }
        return Mixes(stations.sortedBy { it.first }.map { it.second }, yours, moods.map { (name, items) -> HomeShelf(name, items.sortedBy { it.first }.map { it.second }) })
    }
}

@Composable
fun RadioPage() {
    LaunchedEffect(Auth.sessionEpoch) { RadioModel.load() }
    ListPage(tr("Radio"), trailing = { AccountButton() }, spacing = 26.dp) {
        val mixes = RadioModel.mixes
        if (!Auth.signedIn) item { SignInCard(Modifier.padding(horizontal = 16.dp)) }
        else if (RadioModel.error != null) item { EmptyState("dot.radiowaves.left.and.right", tr("Couldn't load"), RadioModel.error!!, button = tr("Retry")) { RadioModel.load(true) } }
        else if (mixes == null) items(3) { SkeletonShelf(16.dp) }
        else if (mixes.empty) item { EmptyState("dot.radiowaves.left.and.right", tr("Radio"), tr("No mixes yet. Keep listening and YouTube Music will make some for you.")) }
        else {
            if (mixes.stations.isNotEmpty()) item("stations") { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { for (row in mixes.stations.chunked(3)) androidx.compose.foundation.layout.BoxWithConstraints(Modifier.padding(horizontal = 16.dp)) { val side = (maxWidth - 24.dp) / 3; androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { for (mix in row) Station(mix, side) } } } }
            if (mixes.yours.isNotEmpty()) item("yours") { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { Text(tr("Your Mixes"), Type.sectionTitle, modifier = Modifier.padding(horizontal = 16.dp)); Sideways(16.dp) { items(mixes.yours) { MixCard(it) } } } }
            items(mixes.moods.keyed { "m:${it.title}" }, key = { it.first }) { Shelf(it.second, inset = 16.dp) }
        }
    }
}

@Composable
private fun Station(mix: ShelfItem, side: Dp) = Box(Modifier.size(side).clip(rounded(12.dp)).border(0.5.dp, colors.label.copy(alpha = 0.1f), rounded(12.dp)).held({ Actions.card(mix) }) { open(mix) }) {
    CoverFill(mix.thumbnailUrl, side, Modifier.fillMaxSize())
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.18f), 0.6f to Color.Black.copy(alpha = 0.18f), 1f to Color.Black.copy(alpha = 0.5f))))
    Glyph("bch-logo", side * 0.42f, side * 0.42f * 484 / 730, Modifier.align(Alignment.Center).padding(bottom = 10.dp), Color.White)
    Text(mix.title, Type.caption.semibold, Color.White, Modifier.align(Alignment.BottomCenter).padding(horizontal = 8.dp, vertical = 9.dp), lines = 1)
}

@Composable
private fun MixCard(mix: ShelfItem) {
    var backdrop by remember(mix.thumbnailUrl) { mutableStateOf<Backdrop?>(null) }
    LaunchedEffect(mix.thumbnailUrl) { if (mix.thumbnailUrl != null) backdrop = Backdrops.of(QueueEntry("page:${mix.browseId}", mix.title, "", "", mix.thumbnailUrl)) }
    val wash = Backdrops.tint(backdrop, colors.dark)?.wash ?: colors.secondary.copy(alpha = 0.14f)
    Column(Modifier.width(240.dp).clip(rounded(14.dp)).background(wash).border(0.5.dp, colors.label.copy(alpha = 0.1f), rounded(14.dp)).held({ Actions.card(mix) }) { open(mix) }) {
        CoverFill(mix.thumbnailUrl, 240.dp, Modifier.size(240.dp))
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp).heightIn(min = 62.dp), Arrangement.spacedBy(2.dp)) { Text(mix.title, Type.headline, lines = 1); Text(mix.subtitle, Type.subheadline, colors.secondary, lines = 2) }
    }
}
