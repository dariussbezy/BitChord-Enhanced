package com.bitchord.app.ui.pages

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bitchord.app.data.Auth
import com.bitchord.app.data.YouTube
import com.bitchord.app.player.Player
import com.bitchord.app.player.QueueEntry
import com.bitchord.app.ui.kit.CapsuleShape
import com.bitchord.app.ui.kit.Cover
import com.bitchord.app.ui.kit.LocalReduceMotion
import com.bitchord.app.ui.kit.Motion
import com.bitchord.app.ui.kit.Pressable
import com.bitchord.app.ui.kit.SymbolIcon
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.rounded
import com.bitchord.app.ui.kit.semibold
import com.bitchord.app.ui.kit.systemBottom
import com.bitchord.app.ui.kit.systemTop
import com.bitchord.app.ui.kit.tap
import com.bitchord.app.ui.kit.tr
import com.bitchord.app.ui.player.Backdrops
import com.bitchord.app.ui.root.Actions
import com.music.bitchord.data.model.RecapBadge
import com.music.bitchord.data.model.RecapEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot

/** A look back told page after page, each for a few seconds. */
object RecapStory {
    var open by mutableStateOf<RecapEntry?>(null)
    /** Songs to tell of without asking YouTube: for the tests that draw the screens. */
    var sample: List<QueueEntry>? = null
}

private enum class Leaf(val seconds: Float) { Opening(6f), Count(6f), TopSong(11f), TopFive(9f), Artists(9f), Badges(9f), Seasons(9f), Before(9f), Playlist(10f), Summary(10f) }
private class Named(val name: String, val count: Int, val art: String?)

private fun yearOf(vararg texts: String): Int? = texts.firstNotNullOfOrNull { Regex("\\b(19|20)\\d{2}\\b").find(it)?.value?.toInt() }

@Composable
fun RecapStoryHost() = AnimatedVisibility(RecapStory.open != null, enter = fadeIn(Motion.smooth(0.3)) + scaleIn(Motion.smooth(0.35), 0.94f), exit = fadeOut(Motion.smooth(0.25)) + scaleOut(Motion.smooth(0.3), 0.94f)) {
    var entry by remember { mutableStateOf(RecapStory.open) }
    RecapStory.open?.let { if (it != entry) entry = it }
    entry?.let { one -> androidx.compose.runtime.key(one.browseId) { Story(one) { RecapStory.open = null } } }
}

@Composable
private fun Story(entry: RecapEntry, close: () -> Unit) {
    var songs by remember { mutableStateOf<List<QueueEntry>?>(null) }; var failed by remember { mutableStateOf(false) }; var again by remember { mutableIntStateOf(0) }
    LaunchedEffect(again) { failed = false; try { songs = RecapStory.sample ?: YouTube.songs(entry.browseId).second } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true } }
    val all = songs.orEmpty(); val artists = remember(songs) { all.filter { it.artist.isNotEmpty() }.groupBy { it.artist }.map { (name, group) -> Named(name, group.size, group.firstNotNullOfOrNull { it.thumbnailUrl }) }.filter { it.count >= 2 }.sortedByDescending { it.count } }
    val about = HomeModel.recap
    val badges = remember(about) { about?.badges.orEmpty().filter { yearOf(it.detail, it.date) == entry.year }.take(5) }
    val seasons = remember(about) { if (entry.yearly) about?.recaps.orEmpty().filter { !it.yearly && it.year == entry.year }.take(4) else emptyList() }
    val last = remember(about) { if (entry.yearly) about?.recaps.orEmpty().firstOrNull { it.yearly && it.year != null && it.year == entry.year?.minus(1) } else null }
    var before by remember { mutableStateOf<List<QueueEntry>>(emptyList()) }
    LaunchedEffect(last) { if (last != null) try { before = YouTube.songs(last.browseId).second.take(5) } catch (e: CancellationException) { throw e } catch (_: Exception) { } }
    val leaves = remember(songs, artists, badges, seasons, before) { listOfNotNull(Leaf.Opening, Leaf.Count.takeIf { all.size >= 5 }, Leaf.TopSong.takeIf { all.isNotEmpty() }, Leaf.TopFive.takeIf { all.size >= 5 }, Leaf.Artists.takeIf { artists.size >= 2 }, Leaf.Badges.takeIf { badges.isNotEmpty() }, Leaf.Seasons.takeIf { seasons.isNotEmpty() }, Leaf.Before.takeIf { before.size >= 5 && all.size >= 5 }, Leaf.Playlist, Leaf.Summary.takeIf { all.isNotEmpty() }) }
    var leaf by remember { mutableStateOf(Leaf.Opening) }; var held by remember { mutableStateOf(false) }; var scratching by remember { mutableStateOf(false) }; var done by remember { mutableFloatStateOf(0f) }; var pulled by remember { mutableFloatStateOf(0f) }
    val order by rememberUpdatedState(leaves)
    val move = remember { { by: Int -> val at = order.indexOf(leaf) + by; if (at >= order.size) close() else { leaf = order[at.coerceAtLeast(0)]; done = 0f } } }
    LaunchedEffect(leaf, held, scratching, songs) {
        if (held || scratching || songs == null) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (done < 1f) { val now = withFrameNanos { it }; done += (now - last) / 1e9f / leaf.seconds; last = now }
        move(1)
    }
    BackHandler { close() }
    Box(Modifier.fillMaxSize().graphicsLayer { translationY = pulled; alpha = 1f - (pulled / size.height).coerceIn(0f, 0.6f) }.background(Color.Black).pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(); held = true; val began = System.currentTimeMillis(); var far = Offset.Zero
            drag(down.id) { far = it.position - down.position; pulled = if (far.y > 20 && far.y > kotlin.math.abs(far.x)) far.y else 0f }
            held = false
            if (far.y > 220 && far.y > kotlin.math.abs(far.x)) close()
            else { pulled = 0f; if (kotlin.math.abs(far.x) > 120) move(if (far.x < 0) 1 else -1) else if (far.getDistance() < 24 && System.currentTimeMillis() - began < 320 && !scratching) move(if (down.position.x < size.width * 0.3f) -1 else 1) }
        }
    }) {
        val art = when (leaf) { Leaf.TopSong -> all.firstOrNull()?.thumbnailUrl; Leaf.TopFive -> all.getOrNull(1)?.thumbnailUrl; Leaf.Artists -> artists.firstOrNull()?.art; Leaf.Badges -> badges.firstOrNull()?.imageUrl; Leaf.Seasons -> seasons.firstOrNull()?.coverUrl; Leaf.Before -> last?.coverUrl; else -> null } ?: entry.coverUrl
        Rays(art)
        AnimatedContent(leaf, Modifier.fillMaxSize().padding(top = systemTop() + 64.dp, bottom = systemBottom() + 16.dp), transitionSpec = { (fadeIn(Motion.smooth(0.55)) + scaleIn(Motion.smooth(0.55), 1.08f)) togetherWith (fadeOut(Motion.smooth(0.4)) + scaleOut(Motion.smooth(0.55), 0.92f)) }, label = "leaf") { now ->
            Column(Modifier.fillMaxSize().padding(horizontal = 26.dp), Arrangement.spacedBy(26.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                if (failed) { Head(tr("Couldn't load this Recap's songs."), 22); Pill(tr("Try Again"), "arrow.clockwise", true) { again++ } }
                else when (now) {
                    Leaf.Opening -> Opening(entry, all.size); Leaf.Count -> Count(all); Leaf.TopSong -> TopSong(all.first(), entry) { scratching = it }
                    Leaf.TopFive -> TopFive(all.take(5)); Leaf.Artists -> Artists(artists, all.size)
                    Leaf.Badges -> Badges(badges); Leaf.Seasons -> Seasons(seasons) { RecapStory.open = it }; Leaf.Before -> Before(last?.year ?: 0, before, entry.year ?: 0, all.take(5))
                    Leaf.Playlist -> Playlist(entry, all, close); Leaf.Summary -> Summary(entry, all.take(5), artists)
                }
            }
        }
        Column(Modifier.fillMaxWidth().padding(top = systemTop() + 10.dp, start = 14.dp, end = 14.dp), Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { val at = leaves.indexOf(leaf); leaves.forEachIndexed { i, _ -> Box(Modifier.weight(1f).height(3.dp).clip(CapsuleShape).background(Color.White.copy(alpha = 0.28f)).drawWithContent { drawRect(Color.White, size = Size(size.width * (if (i < at) 1f else if (i == at) done.coerceIn(0f, 1f) else 0f), size.height)) }) } }
            Row(Modifier.fillMaxWidth(), Arrangement.End) { Pressable(close, Modifier.size(38.dp).background(Color.White.copy(alpha = 0.18f), CapsuleShape), label = tr("Close")) { SymbolIcon("xmark", 14.dp, tint = Color.White) } }
        }
    }
}

/** The cover's colours, and rays that turn slowly over them. */
@Composable
private fun Rays(url: String?) {
    var ink by remember { mutableStateOf(listOf(Color.Black, Color.Black, Color.Black)) }
    LaunchedEffect(url) { if (url != null) ink = Backdrops.of(QueueEntry("page:$url", "", "", "", url)).let { (listOf(it.base) + it.blobs).take(4) } }
    val a by androidx.compose.animation.animateColorAsState(ink[0], Motion.smooth(1.1), label = "a"); val b by androidx.compose.animation.animateColorAsState(ink.getOrElse(1) { ink[0] }, Motion.smooth(1.1), label = "b"); val c by androidx.compose.animation.animateColorAsState(ink.getOrElse(2) { ink[0] }, Motion.smooth(1.1), label = "c")
    val turn = if (LocalReduceMotion.current) null else rememberInfiniteTransition(label = "rays").animateFloat(0f, 360f, infiniteRepeatable(tween(140_000, easing = LinearEasing)), label = "turn")
    Canvas(Modifier.fillMaxSize()) {
        drawRect(Brush.linearGradient(listOf(b, a, c)))
        val reach = hypot(size.width, size.height) / 2; val paint = Brush.radialGradient(listOf(Color.White.copy(alpha = 0.2f), Color.Transparent), center, reach)
        rotate(turn?.value ?: 0f) { for (ray in 0 until 18) drawArc(paint, ray * 20f, 10f, true, center - Offset(reach, reach), Size(reach * 2, reach * 2), blendMode = BlendMode.Plus) }
        drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.3f), Color.Black.copy(alpha = 0.18f), Color.Black.copy(alpha = 0.42f))))
    }
}

/** Comes to its place a little after the one before it. */
@Composable
private fun Modifier.arrives(order: Float, x: Dp = 0.dp, y: Dp = 34.dp, small: Float = 0.94f, turn: Float = 0f): Modifier {
    val still = LocalReduceMotion.current; val at = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(Unit) { delay((150 + order * 110).toLong()); at.animateTo(1f, Motion.spring(0.62, 0.74)) }
    return graphicsLayer { val left = 1 - at.value; translationX = x.toPx() * left; translationY = y.toPx() * left; scaleX = small + (1 - small) * at.value; scaleY = scaleX; rotationY = turn * left; cameraDistance = 14 * density; alpha = at.value.coerceIn(0f, 1f) }
}

@Composable
private fun Head(text: String, size: Int, modifier: Modifier = Modifier, align: TextAlign = TextAlign.Center) = Text(text, Type.largeTitle.copy(fontSize = size.sp, lineHeight = (size * 1.12f).sp, fontWeight = FontWeight.Black), Color.White, modifier, align, lines = 3, shrink = 0.55f)
@Composable
private fun Said(text: String, size: Int, alpha: Float = 0.8f, weight: FontWeight = FontWeight.SemiBold, modifier: Modifier = Modifier, align: TextAlign = TextAlign.Center) = Text(text, Type.body.copy(fontSize = size.sp, lineHeight = (size * 1.25f).sp, fontWeight = weight), Color.White.copy(alpha = alpha), modifier, align, lines = 2)

@Composable
private fun Pill(title: String, symbol: String, filled: Boolean = false, modifier: Modifier = Modifier, onTap: () -> Unit) = Pressable(onTap, modifier.fillMaxWidth().height(50.dp).background(Color.White.copy(alpha = if (filled) 1f else 0.2f), CapsuleShape)) {
    val ink = if (filled) Color.Black else Color.White
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { SymbolIcon(symbol, 17.dp, tint = ink); Text(title, Type.headline, ink, lines = 1) }
}
private fun Modifier.card() = background(Color.White.copy(alpha = 0.13f), rounded(18.dp)).border(0.5.dp, Color.White.copy(alpha = 0.14f), rounded(18.dp))

@Composable
private fun Opening(entry: RecapEntry, count: Int) {
    val sway = if (LocalReduceMotion.current) null else rememberInfiniteTransition(label = "sway").animateFloat(-2f, 2f, infiniteRepeatable(tween(3_000), RepeatMode.Reverse), label = "by")
    Box(Modifier.arrives(0f, y = 120.dp, small = 0.3f, turn = -140f).graphicsLayer { rotationZ = sway?.value ?: 0f }) { Cover(entry.coverUrl, 270.dp, radius = 30.dp) }
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) { Head(entry.title, 40, Modifier.arrives(3f)); if (count > 0) Said(songCount(count), 20, 0.85f, modifier = Modifier.arrives(5f)) }
}

@Composable
private fun Count(songs: List<QueueEntry>) = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    val covers = remember { songs.mapNotNull { it.thumbnailUrl }.distinct() }; val up = remember { Animatable(0f) }; val drift = remember { Animatable(-1f) }
    LaunchedEffect(Unit) { launch { drift.animateTo(1f, tween(9_000, easing = LinearEasing)) }; delay(350); up.animateTo(1f, Motion.smooth(1.8)) }
    Column(Modifier.requiredWidth(760.dp).graphicsLayer { rotationZ = -9f; alpha = 0.38f; compositingStrategy = CompositingStrategy.ModulateAlpha }, Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) { for (row in 0 until 6) Row(Modifier.graphicsLayer { translationX = 60.dp.toPx() * drift.value * if (row % 2 == 0) 1 else -1 }, Arrangement.spacedBy(10.dp)) { for (at in 0 until 6) if (covers.isNotEmpty()) Cover(covers[(row * 6 + at) % covers.size], 116.dp, radius = 14.dp) } }
    Column(horizontalAlignment = Alignment.CenterHorizontally) { Head("${(songs.size * up.value).toInt()}", 130); Head(songCount(songs.size).filterNot { it.isDigit() }.trim(), 30) }
}

@Composable
private fun TopSong(song: QueueEntry, entry: RecapEntry, onScratch: (Boolean) -> Unit) {
    var seen by remember { mutableStateOf(false) }; var touched by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(4_000); if (!touched) seen = true }
    Box(Modifier.size(280.dp).arrives(1f, small = 0.7f, turn = 60f), contentAlignment = Alignment.Center) {
        Cover(song.thumbnailUrl ?: entry.coverUrl, 280.dp, radius = 28.dp)
        AnimatedVisibility(!seen, exit = fadeOut(Motion.smooth(0.4)) + scaleOut(Motion.smooth(0.45), 1.12f)) { Foil(song.thumbnailUrl, { touched = true; onScratch(it) }) { onScratch(false); seen = true } }
    }
    Column(Modifier.height(170.dp).arrives(0f), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
        Head(tr("Your top song"), if (seen) 20 else 34)
        AnimatedVisibility(seen, enter = fadeIn(Motion.smooth(0.4)) + scaleIn(Motion.spring(0.55, 0.72), 0.8f)) { Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) { Head(song.title, 34); Said(song.artist, 20, 0.85f) } }
    }
}

/** What hides the cover until a finger has rubbed it off. */
@Composable
private fun Foil(art: String?, onTouch: (Boolean) -> Unit, onDone: () -> Unit) {
    val marks = remember { mutableStateListOf<List<Offset>>() }; val cleared = remember { HashSet<Int>() }; val touch by rememberUpdatedState(onTouch); val finish by rememberUpdatedState(onDone)
    Box(Modifier.size(280.dp).clip(rounded(28.dp)).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        for (line in marks) { if (line.isEmpty()) continue; val path = Path().apply { moveTo(line[0].x, line[0].y); lineTo(line[0].x + 0.1f, line[0].y); for (p in line) lineTo(p.x, p.y) }; drawPath(path, Color.White, style = androidx.compose.ui.graphics.drawscope.Stroke(60.dp.toPx(), cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round), blendMode = BlendMode.DstOut) }
    }.pointerInput(Unit) { awaitEachGesture {
        val down = awaitFirstDown(); down.consume(); touch(true); var line = listOf(down.position); marks += line; var far = 0f
        fun clear(at: Offset) { val c = (at.x / size.width * 8).toInt(); val r = (at.y / size.height * 8).toInt(); for (x in c - 1..c + 1) for (y in r - 1..r + 1) if (x in 0..7 && y in 0..7) cleared += y * 8 + x }
        clear(down.position); var over = false
        drag(down.id) { it.consume(); far = maxOf(far, (it.position - down.position).getDistance()); line = line + it.position; marks[marks.lastIndex] = line; clear(it.position); if (!over && cleared.size >= 35) { over = true; finish() } }
        if (!over) { touch(false); if (far < 16) finish() }
    } }, contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxSize().background(Color(0xFF8A8A92))); Cover(art, 280.dp, Modifier.blur(46.dp))
        Box(Modifier.fillMaxSize().background(Brush.linearGradient(0f to Color.White.copy(alpha = 0.5f), 0.35f to Color.White.copy(alpha = 0.1f), 0.55f to Color.White.copy(alpha = 0.45f), 1f to Color.Black.copy(alpha = 0.15f))))
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) { SymbolIcon("hand.tap", 34.dp, tint = Color.White); Said(tr("Scratch to reveal"), 17, 1f, FontWeight.Bold) }
    }
}

@Composable
private fun TopFive(songs: List<QueueEntry>) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
    Head(tr("Your top five"), 32, Modifier.arrives(0f), TextAlign.Start)
    val title = tr("Your top five"); fun play(at: Int) = Player.play(songs, at, title)
    Row(Modifier.fillMaxWidth().arrives(1f, x = (-60).dp, y = 0.dp).tap { play(0) }, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) { Cover(songs[0].thumbnailUrl, 108.dp, radius = 16.dp); Column(Modifier.weight(1f)) { Head("1", 44, align = TextAlign.Start); Said(songs[0].title, 19, 1f, FontWeight.Bold, align = TextAlign.Start); Said(songs[0].artist, 15, 0.8f, FontWeight.Normal, align = TextAlign.Start) } }
    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) { for (at in 1 until songs.size) Row(Modifier.fillMaxWidth().arrives(at + 1f, x = 90.dp, y = 0.dp).card().tap { play(at) }.padding(9.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Box(Modifier.width(32.dp), contentAlignment = Alignment.Center) { Head("${at + 1}", 24) }; Cover(songs[at].thumbnailUrl, 48.dp, radius = 10.dp); Column(Modifier.weight(1f)) { Text(songs[at].title, Type.callout.semibold, Color.White, lines = 1); Text(songs[at].artist, Type.footnote, Color.White.copy(alpha = 0.75f), lines = 1) } } }
}

@Composable
private fun Artists(all: List<Named>, total: Int) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
    Head(tr("Artists in your Recap"), 26, Modifier.arrives(0f)); val first = all.first()
    Box(Modifier.arrives(1f, y = 0.dp, small = 0.2f, turn = 180f).border(3.dp, Color.White.copy(alpha = 0.35f), CapsuleShape)) { Cover(first.art, 176.dp, circle = true) }
    Column(Modifier.arrives(2f), horizontalAlignment = Alignment.CenterHorizontally) { Head(first.name, 28); Said(tr("%@ of your %@ songs", first.count, total), 16, 0.8f, FontWeight.Medium) }
    Column(Modifier.padding(top = 10.dp), Arrangement.spacedBy(9.dp)) { all.drop(1).take(4).forEachIndexed { i, one -> Row(Modifier.fillMaxWidth().arrives(i + 3f, x = if (i % 2 == 0) 90.dp else (-90).dp, y = 0.dp).card().padding(9.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Cover(one.art, 46.dp, circle = true); Column { Text(one.name, Type.callout.semibold, Color.White, lines = 1); Text(tr("%@ of your %@ songs", one.count, total), Type.footnote, Color.White.copy(alpha = 0.8f)) } } } }
}

@Composable
private fun Badges(all: List<RecapBadge>) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
    Head(tr("Your badges"), 32, Modifier.arrives(0f).padding(bottom = 10.dp))
    all.forEachIndexed { i, badge ->
        Row(Modifier.fillMaxWidth().arrives(i + 1f, x = if (i % 2 == 0) (-140).dp else 140.dp, y = 60.dp, turn = 30f).card().padding(12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Box { Cover(badge.imageUrl, 56.dp, circle = true); badge.badgeUrl?.let { Cover(it, 24.dp, Modifier.align(Alignment.BottomEnd).offset(4.dp, 4.dp), circle = true) } }
            Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) { Said(badge.title, 16, 1f, FontWeight.Bold, align = TextAlign.Start); if (badge.detail.isNotEmpty()) Said(badge.detail, 13, 0.8f, FontWeight.Normal, align = TextAlign.Start) }
        }
    }
}

@Composable
private fun Seasons(all: List<RecapEntry>, onOpen: (RecapEntry) -> Unit) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
    Head(tr("Your seasons"), 32, Modifier.arrives(0f).padding(bottom = 10.dp))
    all.forEachIndexed { i, season ->
        var top by remember(season) { mutableStateOf<String?>(null) }
        LaunchedEffect(season) { try { top = YouTube.songs(season.browseId).second.firstOrNull()?.title } catch (e: CancellationException) { throw e } catch (_: Exception) { } }
        Row(Modifier.fillMaxWidth().arrives(i + 1f, y = 160.dp, small = 0.7f, turn = 40f).card().tap { onOpen(season) }.padding(12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Cover(season.coverUrl, if (all.size <= 2) 120.dp else 84.dp, radius = 16.dp)
            Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) { Said(season.title, 17, 1f, FontWeight.Bold, align = TextAlign.Start); (top?.let { tr("Top song: %@", it) } ?: season.songCount?.let { songCount(it) })?.let { Said(it, 14, 0.8f, FontWeight.Normal, align = TextAlign.Start) } }
        }
    }
}

@Composable
private fun Before(year: Int, before: List<QueueEntry>, thisYear: Int, now: List<QueueEntry>) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
    val stayed = remember { before.map { it.id }.intersect(now.map { it.id }.toSet()) }
    for ((side, list) in listOf(-1 to before, 1 to now)) Column(Modifier.weight(1f), Arrangement.spacedBy(12.dp)) {
        Head("${if (side < 0) year else thisYear}", 38, Modifier.arrives(if (side < 0) 0f else 3f, x = (side * 80).dp, y = 0.dp), TextAlign.Start)
        list.forEachIndexed { i, song ->
            Row(Modifier.fillMaxWidth().arrives((if (side < 0) 1f else 4f) + i, x = (side * 90).dp, y = 0.dp).card().padding(7.dp), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
                Cover(song.thumbnailUrl, 50.dp, if (song.id in stayed) Modifier.border(2.5.dp, Color.White, rounded(10.dp)) else Modifier, 10.dp)
                Column(Modifier.weight(1f)) { Said(song.title, 14, 1f, FontWeight.Bold, align = TextAlign.Start); Text(song.artist, Type.caption, Color.White.copy(alpha = 0.75f), lines = 1) }
            }
        }
    }
}

@Composable
private fun Playlist(entry: RecapEntry, songs: List<QueueEntry>, close: () -> Unit) {
    var saved by remember { mutableStateOf(0) }
    Box(Modifier.size(300.dp, 240.dp).arrives(0f, small = 0.6f, turn = 50f).graphicsLayer { rotationZ = -4f }, contentAlignment = Alignment.Center) {
        Box(Modifier.offset(x = 62.dp).arrives(3f, x = (-70).dp, y = 0.dp, small = 1f).size(216.dp).background(Brush.radialGradient(0f to Color.White.copy(alpha = 0.9f), 0.09f to Color.White.copy(alpha = 0.7f), 0.18f to Color.Black, 1f to Color.Black.copy(alpha = 0.85f)), CapsuleShape).border(1.dp, Color.White.copy(alpha = 0.12f), CapsuleShape))
        Cover(entry.coverUrl, 230.dp, Modifier.offset(x = (-28).dp), 22.dp)
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Head(entry.title, 28, Modifier.arrives(1f).padding(bottom = 6.dp))
        Row(Modifier.arrives(2f), Arrangement.spacedBy(12.dp)) { Pill(tr("Play"), "play.fill", true, Modifier.weight(1f)) { if (songs.isNotEmpty()) Player.play(songs, 0, entry.title, entry.browseId); close() }; Pill(tr("Shuffle"), "shuffle", false, Modifier.weight(1f)) { if (songs.isNotEmpty()) Player.play(songs, 0, entry.title, entry.browseId, true, anywhere = true); close() } }
        if (Auth.signedIn) Pill(tr(when (saved) { 1 -> "Saving…"; 2 -> "Saved"; 3 -> "Try Again"; else -> "Save to Library" }), if (saved == 2) "checkmark" else "plus", modifier = Modifier.arrives(3f)) { if (saved != 1 && saved != 2) { saved = 1; Player.scope.launch { saved = if (YouTube.saveToLibrary(entry.browseId, true) == null) 2 else 3 } } }
    }
}

@Composable
private fun Summary(entry: RecapEntry, songs: List<QueueEntry>, artists: List<Named>) {
    Column(Modifier.arrives(1f, y = 200.dp, small = 0.6f, turn = -60f).graphicsLayer { rotationZ = -3f }.width(214.dp).clip(rounded(20.dp)).background(Color.Black.copy(alpha = 0.42f)).border(0.5.dp, Color.White.copy(alpha = 0.2f), rounded(20.dp)).padding(16.dp), Arrangement.spacedBy(9.dp)) {
        Cover(entry.coverUrl, 74.dp, radius = 9.dp); Head(entry.title, 19, align = TextAlign.Start)
        songs.forEachIndexed { i, song -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Text("${i + 1}", Type.subheadline.semibold, Color(0xFFFFD60A), Modifier.width(13.dp)); Cover(song.thumbnailUrl, 26.dp, radius = 4.dp); Column(Modifier.weight(1f)) { Text(song.title, Type.caption.semibold, Color.White, lines = 1); Text(song.artist, Type.caption2, Color.White.copy(alpha = 0.7f), lines = 1) } } }
        artists.firstOrNull()?.takeIf { first -> artists.getOrNull(1)?.count != first.count }?.let { Text(tr("Most songs: %@", it.name), Type.caption, Color.White.copy(alpha = 0.85f), lines = 1) }
        Text("BITCHORD ENHANCED", Type.caption2.semibold, Color.White.copy(alpha = 0.5f))
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Head(tr("That was your Recap"), 28, Modifier.arrives(0f))
        Pill(tr("Share"), "square.and.arrow.up", true, Modifier.arrives(2f)) { Actions.share("${entry.title}\n\n" + songs.mapIndexed { i, song -> "${i + 1}. ${song.title} — ${song.artist}" }.joinToString("\n")) }
        Column(Modifier.fillMaxWidth().arrives(3f).card().tap { Actions.open("https://music.youtube.com/recap") }.padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(3.dp), Alignment.CenterHorizontally) { Said(tr("Full story in YouTube Music"), 16, 1f); Said(tr("Minutes, genres and more are in the YouTube Music app."), 12, 0.75f, FontWeight.Normal) }
    }
}
