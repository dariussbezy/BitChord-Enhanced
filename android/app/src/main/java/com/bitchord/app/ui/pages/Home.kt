package com.bitchord.app.ui.pages

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.bitchord.app.ui.root.said
import com.bitchord.app.data.Auth
import com.bitchord.app.data.Files
import com.bitchord.app.data.Haptic
import com.bitchord.app.data.Haptics
import com.bitchord.app.data.Listening
import com.bitchord.app.data.Prefs
import com.bitchord.app.data.YouTube
import com.bitchord.app.player.Player
import com.bitchord.app.ui.kit.CapsuleShape
import com.bitchord.app.ui.kit.EmptyState
import com.bitchord.app.ui.kit.Motion
import com.bitchord.app.ui.kit.RoundButton
import com.bitchord.app.ui.kit.Skeleton
import com.bitchord.app.ui.kit.SkeletonRow
import com.bitchord.app.ui.kit.Spinner
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.colors
import com.bitchord.app.ui.kit.medium
import com.bitchord.app.ui.kit.tap
import com.bitchord.app.ui.kit.tr
import com.bitchord.app.ui.root.ListPage
import com.music.bitchord.data.model.HomeChip
import com.music.bitchord.data.model.HomeFeed
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.ShelfItem
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** The front page: what YouTube has for the listener, and what the phone knows of them. */
object HomeModel {
    var shelves by mutableStateOf<List<HomeShelf>?>(null); private set
    var chips by mutableStateOf<List<HomeChip>>(emptyList()); private set
    var error by mutableStateOf<String?>(null); private set
    var loading by mutableStateOf(false); private set
    var chip by mutableStateOf<HomeChip?>(null); private set
    var chipShelves by mutableStateOf<List<HomeShelf>?>(null); private set
    var chipError by mutableStateOf<String?>(null); private set
    var recap by mutableStateOf<com.music.bitchord.data.model.RecapPage?>(null); private set
    var local by mutableStateOf<List<HomeShelf>>(emptyList()); private set
    private var next: String? = null
    private var chipNext: String? = null
    private var job: Job? = null
    private var chipJob: Job? = null
    private var epoch = -1
    private var loadedAt = 0L
    private val seen = HashSet<String>()


    fun load(force: Boolean = false) {
        if (!force && epoch == Auth.sessionEpoch && shelves != null && System.currentTimeMillis() - loadedAt < 3 * 3_600_000) return
        if (job?.isActive == true && !force) return
        if (epoch != Auth.sessionEpoch) { shelves = null; chips = emptyList(); recap = null }
        epoch = Auth.sessionEpoch
        job?.cancel()
        // Yesterday's page is there at once; today's takes its place.
        if (shelves == null) Files.read("home.json", HomeFeed.serializer())?.takeIf { Prefs.string("home_for") == Auth.accountName.orEmpty() }?.let { shelves = it.shelves; chips = it.chips }
        job = Player.scope.launch {
            loading = true; error = null
            val fresh = ArrayList<HomeShelf>()
            try {
                YouTube.front(true) { feed, whole ->
                    fresh.clear(); feed.shelves.forEach { if (!repeats(it, fresh)) fresh += it }
                    chips = feed.chips; next = feed.continuation; feed.recap?.let { recap = it }
                    if (whole || shelves == null || fresh.size >= (shelves?.size ?: 0)) shelves = fresh.toList()
                }
                loadedAt = System.currentTimeMillis(); seen.clear()
                Files.write("home.json", HomeFeed.serializer(), HomeFeed(shelves.orEmpty().take(12), null, chips)); Prefs.put("home_for", Auth.accountName.orEmpty())
                more()
            } catch (e: CancellationException) { throw e } catch (e: Exception) { Auth.reportIfExpired(e.message); if (shelves == null) error = said(e) } finally { loading = false }
        }
        Player.scope.launch { local = localShelves() }
        TopPicks.load(force)
    }

    /** The same lists under another name are one shelf too many. */
    private fun repeats(shelf: HomeShelf, shown: List<HomeShelf>): Boolean {
        val ids = shelf.items.mapNotNull { it.browseId }.toSet()
        return ids.isNotEmpty() && shown.any { other -> val shared = other.items.mapNotNull { it.browseId }.toSet().count { it in ids }; shared > 0 && shared * 5 >= 3 * minOf(shelf.items.size, other.items.size) }
    }

    private var moreJob: Job? = null
    fun more() {
        if (moreJob?.isActive == true) return
        moreJob = Player.scope.launch {
            try {
                if (chip != null) {
                    val token = chipNext ?: return@launch; chipNext = null
                    val feed = YouTube.moreHome(token); chipShelves = chipShelves.orEmpty() + feed.shelves.filter { new -> chipShelves.orEmpty().none { it.title == new.title } }; chipNext = feed.continuation?.takeIf { it != token && feed.shelves.isNotEmpty() }
                } else {
                    val token = next?.takeIf { seen.add(it) } ?: return@launch; next = null
                    val feed = YouTube.moreHome(token); val now = shelves.orEmpty()
                    val added = feed.shelves.filter { new -> now.none { it.title.equals(new.title, true) } && !repeats(new, now) }
                    shelves = now + added; next = feed.continuation?.takeIf { added.isNotEmpty() }
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        }
    }
    val hasMore: Boolean get() = if (chip != null) chipNext != null else next != null

    fun choose(new: HomeChip?) {
        chipJob?.cancel(); chipError = null; chipNext = null
        chip = new?.takeIf { it != chip }
        val wanted = chip ?: return
        chipShelves = null
        chipJob = Player.scope.launch { try { val feed = YouTube.chip(wanted.params); chipShelves = feed.shelves.distinctBy { it.title.lowercase() }; chipNext = feed.continuation } catch (e: CancellationException) { throw e } catch (e: Exception) { chipError = said(e) } }
    }

    /** Shelves out of what was heard on this phone. */
    private suspend fun localShelves(): List<HomeShelf> {
        val today = LocalDate.now()
        fun card(track: Listening.Track) = ShelfItem(track.title, track.artist, track.art, track.id)
        val often = Listening.since(today.minusDays(6)).filter { it.plays >= 2 && !it.id.startsWith("/") }.sortedWith(compareByDescending<Listening.Track> { it.plays }.thenByDescending { it.ms }).take(20)
        val back = Listening.since(today.minusDays(14)).filter { it.albumId?.startsWith("MPRE") == true && it.last != null }.groupBy { it.albumId!! }
            .mapValues { (_, songs) -> songs.maxBy { it.last!! } }.filter { System.currentTimeMillis() - it.value.last!! > 3 * 86_400_000.0 }.entries.sortedByDescending { it.value.last }.take(10)
        val more = Listening.artists(Listening.since(today.minusDays(21))).filter { it.id?.startsWith("UC") == true }.take(5).let { if (it.isEmpty()) null else it[today.dayOfYear % it.size] }?.let { artist ->
            runCatching { YouTube.artist(artist.id!!) }.getOrNull()?.sections?.flatMap { it.items }?.filter { it.browseId?.startsWith("UC") == true && it.browseId != artist.id }?.distinctBy { it.browseId }?.take(10)?.takeIf { it.size >= 2 }?.let { HomeShelf(tr("More Like %@", artist.name), it) }
        }
        return listOfNotNull(
            if (often.size >= 3) HomeShelf(tr("On Repeat"), often.map(::card), tr("Your most played this week"), "LIST") else null,
            if (back.size >= 2) HomeShelf(tr("Jump Back In"), back.map { (id, song) -> ShelfItem(song.album.orEmpty(), song.artist, song.art, null, id) }, tr("Pick up where you left off")) else null, more,
        )
    }
}

private fun greeting(): String {
    val name = Prefs.string("listen_together_nickname").trim()
    if (name.isEmpty()) return tr("Listen Now")
    return when (LocalTime.now().hour) { in 5..11 -> tr("Good morning, %@", name); in 12..16 -> tr("Good afternoon, %@", name); else -> tr("Good evening, %@", name) }
}

@Composable
fun HomePage() {
    LaunchedEffect(Auth.sessionEpoch) { HomeModel.load(); com.bitchord.app.ui.settings.Updates.look() }
    ListPage(greeting(), trailing = { RoundButton("slider.horizontal.3", tr("Customize Home"), { HomeOrder.edit { HomeOrder.natural(HomeModel.shelves.orEmpty(), TopPicks.picks.isNotEmpty(), HomeModel.local) } }); AccountButton() }, spacing = 32.dp) {
        val model = HomeModel
        if (model.chips.isNotEmpty()) item("chips") { Chips(model.chips, model.chip) { model.choose(it) } }
        val chosen = model.chip
        if (chosen != null) {
            val shelves = model.chipShelves
            if (model.chipError != null) item("chip-error") { EmptyState("bch-music-note", tr("Couldn't load"), model.chipError!!, button = tr("Retry")) { model.choose(null); model.choose(chosen) } }
            else if (shelves == null) items(3) { SkeletonShelf() } else shelves(shelves, first = false)
        } else {
            if (com.bitchord.app.ui.settings.Updates.offered != null) item("updates") { com.bitchord.app.ui.settings.UpdateCard(Modifier.padding(horizontal = 24.dp)) }
            if (!Auth.signedIn) item("sign-in") { SignInCard(Modifier.padding(horizontal = 24.dp)) }
            val shelves = model.shelves
            if (shelves == null) {
                if (model.error != null) item("error") { EmptyState("bch-music-note", tr("Your feed couldn't load"), model.error!!, button = tr("Retry")) { model.load(true) } } else items(3) { SkeletonShelf() }
            } else {
                val local = model.local; val byKey = shelves.associateBy { HomeOrder.key(it.title) }
                val lead = shelves.firstOrNull { !it.layout.equals("LIST", true) }
                val parts = HomeOrder.shown(HomeOrder.natural(shelves, TopPicks.picks.isNotEmpty(), local))
                items(parts, key = { it.key }, contentType = { byKey[it.key]?.layout ?: it.key }) { part ->
                    val shelf = byKey[part.key]
                    when {
                        part.key == HomeOrder.PICKS -> TopPicksShelf(); part.key == HomeOrder.MOODS -> MoodShelf()
                        part.key.startsWith("local:") -> local.getOrNull(part.key.removePrefix("local:").toInt())?.let { Shelf(it, preferSong = true) }
                        shelf == null -> Unit
                        HomeOrder.speedDial && HomeOrder.isDial(shelf) -> SpeedDial(shelf)
                        else -> Shelf(shelf, preferSong = true, hero = shelf === lead)
                    }
                }
                if (model.hasMore) item("more:${shelves.size}") { LaunchedEffect(Unit) { model.more() }; SkeletonShelf() }
            }
        }
    }
}

private fun LazyListScope.shelves(all: List<HomeShelf>, first: Boolean) {
    items(all) { Shelf(it, preferSong = true) }
    if (HomeModel.hasMore) item("more:${all.size}") { LaunchedEffect(Unit) { HomeModel.more() }; Box(Modifier.fillMaxWidth().height(60.dp), contentAlignment = Alignment.Center) { Spinner() } }
}

/** Moods to pick from, over the shelves. */
@Composable
private fun Chips(chips: List<HomeChip>, chosen: HomeChip?, onChoose: (HomeChip) -> Unit) = LazyRow(contentPadding = PaddingValues(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    items(chips) { chip -> Chip(tr(chip.title), chip == chosen) { onChoose(chip) } }
}

@Composable
fun Chip(title: String, on: Boolean, onTap: () -> Unit) {
    val fill by animateColorAsState(if (on) colors.label else colors.label.copy(alpha = 0.1f), Motion.snappy(0.2), label = "chip")
    val ink by animateColorAsState(if (on) colors.background else colors.label, Motion.snappy(0.2), label = "ink")
    Box(Modifier.background(fill, CapsuleShape).tap { Haptics.play(Haptic.Select); onTap() }.padding(horizontal = 14.dp, vertical = 8.dp)) { Text(title, Type.subheadline.medium, ink, lines = 1) }
}
