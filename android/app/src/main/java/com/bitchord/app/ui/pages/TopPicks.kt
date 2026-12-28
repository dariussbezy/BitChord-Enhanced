package com.bitchord.app.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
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
import com.bitchord.app.data.Auth
import com.bitchord.app.data.Files
import com.bitchord.app.data.Haptic
import com.bitchord.app.data.Haptics
import com.bitchord.app.data.Listening
import com.bitchord.app.data.Prefs
import com.bitchord.app.data.YouTube
import com.bitchord.app.player.Player
import com.bitchord.app.player.QueueEntry
import com.bitchord.app.ui.kit.Cover
import com.bitchord.app.ui.kit.CoverFill
import com.bitchord.app.ui.kit.Metrics
import com.bitchord.app.ui.kit.Pressable
import com.bitchord.app.ui.kit.Spinner
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Toast
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.colors
import com.bitchord.app.ui.kit.rounded
import com.bitchord.app.ui.kit.semibold
import com.bitchord.app.ui.kit.tr
import com.bitchord.app.ui.root.ListPage
import com.bitchord.app.ui.root.LocalStack
import com.bitchord.app.ui.root.Pages
import com.music.bitchord.data.innertube.PageWords
import com.music.bitchord.data.model.DetailPage
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

enum class PickKind { Release, Personal, Mood, Similar, Artist, NewMix, Discovery }

@Serializable
data class Pick(
    val kind: PickKind, val title: String = "", val subtitle: String = "", val art: String? = null, val browseId: String? = null, val seed: String? = null, val seedTitle: String = "", val seedArtist: String = "",
    val mood: Mood? = null, val artist: String? = null, val artistId: String? = null, val more: List<String> = emptyList(),
)

/** A handful of things chosen for the listener, new each hour. */
object TopPicks {
    @Serializable private data class Kept(val hour: Long, val picks: List<Pick>, val recent: List<String> = emptyList(), val liking: Map<String, Double> = emptyMap(), val who: String = "")
    var picks by mutableStateOf<List<Pick>>(emptyList()); private set
    private var kept: Kept? = null
    private var job: Job? = null

    fun load(force: Boolean) {
        val who = Auth.accountName.orEmpty()
        val saved = kept ?: Files.read("picks.json", Kept.serializer()).also { kept = it }
        if (saved != null && saved.who == who) picks = saved.picks
        val hour = System.currentTimeMillis() / 3_600_000
        if (!force && saved?.hour == hour && saved.who == who && picks.isNotEmpty() || job?.isActive == true) return
        job = Player.scope.launch {
            try {
                // The shelves of the front page have the listener's mixes.
                for (i in 0 until 40) { if (HomeModel.shelves != null && !HomeModel.loading) break; delay(500) }
                val shelves = HomeModel.shelves.orEmpty()
                val history = if (Auth.signedIn) runCatching { YouTube.history() }.getOrDefault(emptyList()) else emptyList()
                val built = build(shelves, history, if (saved?.who == who) saved else null)
                if (built.picks.isEmpty()) return@launch
                kept = built.copy(hour = hour, who = who); picks = built.picks; Files.write("picks.json", Kept.serializer(), kept!!)
            } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        }
    }

    private class Artist(val name: String, val id: String, val art: String?)
    private class Known(val artist: Artist, val page: DetailPage) { val name = page.title.ifEmpty { artist.name }; val art = page.thumbnailUrl ?: artist.art; val top = page.songs.firstOrNull() }
    private fun plain(name: String) = name.trim().replace(" - Topic", "", true).lowercase()

    private suspend fun build(shelves: List<HomeShelf>, history: List<Song>, before: Kept?): Kept = coroutineScope {
        val heard = Listening.merged(listOf(Listening.months().last())).sortedByDescending { it.ms }
        val mixes = mixes(shelves)
        // Whom the listener likes: what was heard lately counts most, and what was liked before fades.
        val liking = HashMap<String, Double>()
        before?.liking?.forEach { (id, much) -> liking[id] = much * 0.6 }
        val artists = LinkedHashMap<String, Artist>(); val points = HashMap<String, Double>()
        fun credit(id: String?, name: String, art: String?, much: Double) { if (id == null || !id.startsWith("UC") || name.isBlank() || name.equals("Various Artists", true)) return; artists.getOrPut(id) { Artist(name.trim(), id, art) }; points.merge(id, much, Double::plus) }
        history.forEachIndexed { i, song -> val late = 1.0 - i / history.size.toDouble(); credit(song.artistId, song.artist, song.thumbnailUrl, 1 + late * 0.5); song.artistId?.let { liking.merge(it, 1 + late * 0.75, Double::plus) } }
        Listening.artists(heard).take(10).let { top -> top.forEachIndexed { i, it -> val much = (top.size - i) * 0.5 + minOf(it.plays, 50) * 0.2; credit(it.id, it.name, it.art, much); it.id?.let { id -> liking.merge(id, much, Double::plus) } } }
        shelves.flatMap { it.items }.forEach { credit(it.browseId, it.title, it.thumbnailUrl, 0.35) }
        val ranked = artists.values.sortedByDescending { (points[it.id] ?: 0.0) + (liking[it.id] ?: 0.0) * 1.5 }.take(10)
        val shown = before?.recent.orEmpty().toSet()
        val chosen = (weighted(ranked.filter { "artist:${it.id}" !in shown }) + weighted(ranked.filter { "artist:${it.id}" in shown })).take(3)
        val known = chosen.map { async { runCatching { YouTube.artist(it.id) }.getOrNull()?.let { page -> Known(it, page) } } }.awaitAll().filterNotNull().distinctBy { plain(it.name) }

        fun station(kind: PickKind, id: String, title: String, artist: String, art: String?) = Pick(kind, art = art, seed = id, seedTitle = title, seedArtist = artist)
        val own = mixes["supermix"]?.let { Pick(PickKind.Personal, art = it.thumbnailUrl, browseId = it.browseId) } ?: heard.firstOrNull { !it.id.startsWith("/") }?.let { station(PickKind.Personal, it.id, it.title, it.artist, it.art) }
            ?: history.firstOrNull()?.let { station(PickKind.Personal, it.videoId, it.title, it.artist, it.thumbnailUrl) } ?: shelves.flatMap { it.items }.firstOrNull { !it.videoId.isNullOrEmpty() }?.let { station(PickKind.Personal, it.videoId!!, it.title, it.subtitle, it.thumbnailUrl) }
        fun similar(it: Known) = it.top?.let { top -> Pick(PickKind.Similar, it.name, art = it.art, browseId = it.artist.id, seed = top.videoId, seedTitle = top.title, seedArtist = top.artist, artist = it.name, artistId = it.artist.id,
            more = it.page.sections.flatMap { s -> s.items }.filter { i -> i.browseId?.startsWith("UC") == true && i.browseId != it.artist.id }.mapNotNull { i -> i.thumbnailUrl }.distinct().take(2)) }
        fun featured(it: Known) = it.top?.let { top -> Pick(PickKind.Artist, it.name, it.page.monthlyListenerCount ?: it.page.subscriberCountText.orEmpty(), it.art, it.artist.id, top.videoId, top.title, top.artist, artist = it.name, artistId = it.artist.id) }
        val lead = release(shelves, known, shown)
        val mood = Mood.now()
        val rest = listOfNotNull(
            own, Pick(PickKind.Mood, mood = mood), known.getOrNull(0)?.let(::similar), known.getOrNull(1)?.let(::featured), mixes["new release"]?.let { Pick(PickKind.NewMix, it.title, it.subtitle, it.thumbnailUrl, it.browseId) }, known.getOrNull(2)?.let(::similar),
            mixes["discover"]?.let { Pick(PickKind.Discovery, art = it.thumbnailUrl, browseId = it.browseId) } ?: known.firstOrNull()?.top?.let { station(PickKind.Discovery, it.videoId, it.title, it.artist, known.first().art) },
        ).let { all -> val used = HashSet<String>().apply { lead?.artist?.let { add(plain(it)) } }; all.filter { it.artist == null || used.add(plain(it.artist)) } }.shuffled()
        val picks = (listOfNotNull(lead) + rest).take(8)
        Kept(0, picks, (picks.map(::sign) + picks.mapNotNull { it.artistId?.let { id -> "artist:$id" } } + before?.recent.orEmpty()).distinct().take(60), liking.entries.sortedByDescending { it.value }.take(200).associate { it.key to it.value })
    }

    private fun sign(pick: Pick) = "${pick.kind}:${pick.browseId ?: pick.seed ?: pick.mood ?: pick.title}"
    private fun <T> weighted(from: List<T>): List<T> { val pool = from.toMutableList(); val out = ArrayList<T>(); while (pool.isNotEmpty()) { var roll = Math.random() * pool.size * (pool.size + 1) / 2; var at = pool.size - 1; for (i in pool.indices) { roll -= pool.size - i; if (roll <= 0) { at = i; break } }; out += pool.removeAt(at) }; return out }

    private suspend fun mixes(shelves: List<HomeShelf>): Map<String, ShelfItem> {
        fun find(all: List<HomeShelf>): Map<String, ShelfItem> {
            val found = HashMap<String, ShelfItem>()
            val mixes = all.flatMap { it.items }.filter { it.browseId?.removePrefix("VL")?.startsWith("RDTMAK") == true }
            for (mix in mixes) listOf("supermix", "discover", "new release").firstOrNull { it in mix.title.lowercase() }?.let { found.putIfAbsent(it, mix) }
            if (found.isEmpty() && mixes.isNotEmpty()) found["supermix"] = mixes.first()
            return found
        }
        val here = find(shelves)
        if (here.size == 3 || !Auth.signedIn) return here
        return find(runCatching { YouTube.madeForYou().shelves }.getOrDefault(emptyList())) + here
    }

    private val year = Regex("\\b(19|20)\\d{2}\\b")
    private fun release(shelves: List<HomeShelf>, known: List<Known>, shown: Set<String>): Pick? {
        class New(val year: Int, val single: Boolean, val item: ShelfItem, val artist: String, val id: String?, val rank: Int)
        fun new(item: ShelfItem, artist: String, id: String?, rank: Int) = New(year.find(item.subtitle)?.value?.toInt() ?: 0, item.subtitle.split("•").any { PageWords.kind(it.trim()).let { k -> k == "single" || k == "ep" } }, item, artist, id, rank)
        val all = known.flatMapIndexed { rank, it -> it.page.sections.mapNotNull { s -> s.items.firstOrNull { i -> i.browseId?.startsWith("MPRE") == true } }.map { i -> new(i, it.name, it.artist.id, rank) } }
            .ifEmpty { shelves.mapIndexedNotNull { rank, s -> s.items.firstOrNull { it.browseId?.startsWith("MPRE") == true }?.let { new(it, it.subtitle.split("•").map(String::trim).firstOrNull { part -> part.isNotEmpty() && !PageWords.isRelease(part) }.orEmpty(), null, rank) } } }
            .sortedWith(compareByDescending<New> { it.year }.thenByDescending { it.single }.thenBy { it.rank })
        val best = all.firstOrNull { "Release:${it.item.browseId}" !in shown } ?: all.firstOrNull() ?: return null
        return Pick(PickKind.Release, best.item.title, best.item.subtitle, best.item.thumbnailUrl, best.item.browseId, artist = best.artist.ifEmpty { null }, artistId = best.id)
    }

    // ---- Playing one -------------------------------------------------------

    private fun seed(pick: Pick) = pick.seed?.let { QueueEntry(it, pick.seedTitle, pick.seedArtist, "yt:$it", pick.art, artistId = pick.artistId) }
    private fun entry(song: Song, art: String?) = QueueEntry.from(song).let { if (it.thumbnailUrl == null) it.copy(thumbnailUrl = art) else it }

    suspend fun play(pick: Pick) {
        val seed = seed(pick)
        try {
            when (pick.kind) {
                PickKind.Release, PickKind.NewMix -> Unit
                PickKind.Similar -> if (seed != null) Player.playRadio(seed, tr("Top Picks")) else artist(pick)
                PickKind.Artist -> artist(pick)
                PickKind.Mood -> MoodStation.play(pick.mood ?: return)
                PickKind.Personal, PickKind.Discovery -> if (!pick.browseId.isNullOrEmpty()) mix(pick) else if (seed != null) Player.playRadio(seed, tr("Top Picks"))
            }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { if (seed != null) Player.playRadio(seed, tr("Top Picks")) else Toast.failure(tr("Couldn't play this station")) }
    }

    private suspend fun artist(pick: Pick) {
        val page = YouTube.artist(pick.artistId ?: pick.browseId ?: return)
        val songs = page.songs.map { entry(it, page.thumbnailUrl) }
        if (songs.isEmpty()) seed(pick)?.let { Player.playRadio(it, tr("Top Picks")) } ?: Toast.show(tr("This artist has no playable songs right now"), Toast.Kind.Info)
        else Player.play(songs, 0, pick.artist ?: page.title, page.browseId, true, anywhere = true)
    }

    /** Half the mix itself, half what goes with songs heard lately; for a discovery, nothing the listener knows. */
    private suspend fun mix(pick: Pick) = coroutineScope {
        val page = async { runCatching { YouTube.page(pick.browseId!!) }.getOrNull() }
        val history = if (Auth.signedIn) runCatching { YouTube.history() }.getOrDefault(emptyList()) else emptyList()
        val around = history.take(40).shuffled().take(3).map { async { runCatching { YouTube.radio(it.videoId) }.getOrDefault(emptyList()) } }.awaitAll().flatten()
        val songs = page.await()?.songs.orEmpty()
        val known = if (pick.kind == PickKind.Discovery) (history.map { it.videoId } + Listening.merged().map { it.id }).toSet() else emptySet()
        val core = songs.filter { it.videoId !in known }.shuffled().take(30)
        val extra = around.filter { it.videoId !in known }.shuffled().distinctBy { it.videoId }.filter { new -> core.none { it.videoId == new.videoId } }.take(60 - core.size)
        val station = (core + extra).shuffled().takeIf { it.size >= 12 } ?: songs.shuffled().take(60)
        if (station.isEmpty()) return@coroutineScope Toast.show(tr("This mix is empty right now"), Toast.Kind.Info)
        Player.play(station.map { entry(it, page.await()?.thumbnailUrl) }, 0, title(pick), pick.browseId, true, anywhere = true)
    }

    fun title(pick: Pick): String = when (pick.kind) {
        PickKind.Personal -> Prefs.string("listen_together_nickname").trim().substringBefore(' ').let { if (it.isEmpty()) tr("Your Station") else tr("%@'s Station", it) }
        PickKind.Discovery -> tr("Discovery Station"); PickKind.Similar -> tr("%@ & Similar Artists", pick.artist ?: pick.title); PickKind.Mood -> pick.mood?.title.orEmpty(); else -> pick.title
    }
    fun over(pick: Pick): String = when (pick.kind) {
        PickKind.Personal, PickKind.NewMix, PickKind.Discovery -> tr("Made for You"); PickKind.Mood -> tr("Mood for You"); PickKind.Similar, PickKind.Artist -> tr("Featuring %@", pick.artist ?: pick.title)
        PickKind.Release -> if (pick.artist.isNullOrEmpty()) tr("New release") else tr("New from %@", pick.artist)
    }
}

@Composable
fun TopPicksShelf() {
    val stack = LocalStack.current; val picks = TopPicks.picks
    Column(verticalArrangement = Arrangement.spacedBy(Metrics.headingSpacing)) {
        Heading("Top Picks for You", Modifier.padding(horizontal = 24.dp), onAll = if (picks.size > 3) ({ stack?.push { ListPage(tr("Top Picks for You"), spacing = 14.dp) { grid(TopPicks.picks, 2, 14.dp) { pick, side -> PickCard(pick, side) } } } }) else null)
        BoxWithConstraints { val wide = minOf(maxWidth * 0.6f, 280.dp); Sideways { items(picks) { PickCard(it, wide) } } }
    }
}

@Composable
private fun PickCard(pick: Pick, wide: Dp) {
    var busy by remember { mutableStateOf(false) }
    val tall = wide / 0.75f
    Pressable({
        Haptics.play(Haptic.Tap)
        if (pick.kind == PickKind.Release || pick.kind == PickKind.NewMix) Pages.browse(pick.browseId.orEmpty(), pick.title)
        else if (!busy) { busy = true; Player.scope.launch { try { TopPicks.play(pick) } finally { busy = false } } }
    }, Modifier.size(wide, tall).clip(rounded(12.dp)), scale = 0.97f, fade = 0.88f) {
        if (pick.mood != null) Box(Modifier.matchParentSize().background(pick.mood.back)) { MoodPicture(pick.mood, Modifier.size(wide)) }
        else CoverFill(pick.art, tall, Modifier.matchParentSize())
        if (pick.more.isNotEmpty()) Row(Modifier.align(Alignment.TopEnd).padding(10.dp), Arrangement.spacedBy(5.dp)) { for (art in pick.more) Cover(art, wide * 0.28f, circle = true) }
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.5f).background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f), Color.Black.copy(alpha = 0.85f)))))
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(14.dp), Arrangement.spacedBy(2.dp)) {
            val ink = when (pick.kind) { PickKind.Mood -> pick.mood?.ink ?: Color.White; PickKind.Personal -> Color(0xFFFFD1D9); PickKind.Discovery, PickKind.Similar -> Color(0xFFCCBDFF); else -> Color.White.copy(alpha = 0.62f) }
            Text(TopPicks.over(pick), Type.caption.semibold, ink, lines = 1)
            Text(TopPicks.title(pick), Type.headline, Color.White, lines = 2)
            val under = pick.mood?.line ?: pick.subtitle
            if (under.isNotEmpty()) Text(under, Type.itemSubtitle, Color.White.copy(alpha = 0.78f), lines = 2)
        }
        if (busy) Spinner(26.dp, Color.White)
    }
}
