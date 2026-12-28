package com.bitchord.app.ui.pages

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bitchord.app.data.Haptic
import com.bitchord.app.data.Haptics
import com.bitchord.app.data.YouTube
import com.bitchord.app.player.Player
import com.bitchord.app.player.QueueEntry
import com.bitchord.app.ui.kit.Glyph
import com.bitchord.app.ui.kit.Metrics
import com.bitchord.app.ui.kit.Pressable
import com.bitchord.app.ui.kit.Spinner
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Toast
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.rounded
import com.bitchord.app.ui.kit.tr
import com.bitchord.app.ui.root.ListPage
import com.bitchord.app.ui.root.LocalStack
import com.music.bitchord.data.model.HomeShelf
import java.time.LocalTime
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** What one may be in the mood for: its words, its colours, and where YouTube keeps the music for it. */
enum class Mood(val word: String, private val said: String, val category: String, val params: String, back: Long, line: Long, val hints: List<String>) {
    Energy("Energy", "Upbeat hits to power through", "Energize", "ggMPOg1uX2lRZUZiMnNrQnJW", 0xFF1FBD38, 0xFFE3F5A3, listOf()),
    Relax("Relax", "Unwind with calm favourites", "Chill", "ggMPOg1uX1JOQWZFeDByc2Jm", 0xFF30B0F2, 0xFFB5E8FF, listOf("unwind", "peaceful", "relaxing", "laidback")),
    FeelingBlue("Feeling Blue", "Songs for a quiet moment", "Sad", "ggMPOg1uX3NISTh4UmtWcFgz", 0xFF263BB2, 0xFF6BC4FF, listOf("sad", "melanchol", "lonely")),
    FeelGood("Feel Good", "Happy tunes to lift your mood", "Feel good", "ggMPOg1uXzZQbDB5eThLRTQ3", 0xFFF2A800, 0xFFFFE8A1, listOf()),
    Focus("Focus", "Concentration-friendly picks", "Focus", "ggMPOg1uX0NvNGNhWThMYWRh", 0xFFF28500, 0xFFFFD6A3, listOf()),
    Heartbreak("Heartbreak", "For when you need a good cry", "Sad", "ggMPOg1uX3NISTh4UmtWcFgz", 0xFFEB3621, 0xFFFFA68F, listOf("heartbreak", "breakup", "break-up", "broken", "heartache")),
    Love("Love", "Romantic tracks for two", "Romance", "ggMPOg1uX1JCQnB2QXVYVEIz", 0xFFF24CA1, 0xFFFFB8DB, listOf()),
    AfterHours("After Hours", "Late-night sounds for after dark", "Chill", "ggMPOg1uX1JOQWZFeDByc2Jm", 0xFF3B1F78, 0xFFC9B5FF, listOf("deep grooves", "electronic", "jazz", "r&b")),
    AloneTime("Alone Time", "Music for your own company", "Chill", "ggMPOg1uX1JOQWZFeDByc2Jm", 0xFF2B6E8C, 0xFFA8E3F5, listOf("mellow", "acoustic", "laidback")),
    Chill("Chill", "Laid-back tracks to settle into", "Chill", "ggMPOg1uX1JOQWZFeDByc2Jm", 0xFF128A87, 0xFFA6F0E6, listOf("chill", "chilled")),
    Commuting("Commuting", "Sounds for the ride there and back", "Commute", "ggMPOg1uX044Z2o5WERLckpU", 0xFF17855E, 0xFFA8F0D1, listOf()),
    EatingCooking("Eating & Cooking", "Kitchen and table company", "Chill", "ggMPOg1uX1JOQWZFeDByc2Jm", 0xFFD9611A, 0xFFFFD4A8, listOf("coffee", "soul", "jazz", "r&b")),
    Evening("Evening", "Wind down as the day ends", "Chill", "ggMPOg1uX1JOQWZFeDByc2Jm", 0xFF293B8C, 0xFFB8C7FF, listOf("unwind", "acoustic", "laidback", "jazz")),
    Fitness("Fitness", "Push through the next rep", "Workout", "ggMPOg1uXzIxYkNac21YZ2Z0", 0xFF8CB014, 0xFFF0FFA8, listOf("gym", "cardio", "essentials")),
    Gaming("Gaming", "Fuel for the next level", "Gaming", "ggMPOg1uX3NmUVV4Vzl3WGQ0", 0xFF249929, 0xFFB8FFB0, listOf()),
    Home("Home", "Easy listening for home", "Chill", "ggMPOg1uX1JOQWZFeDByc2Jm", 0xFF0D8A6B, 0xFFA8F2DB, listOf("coffee shop", "chill pop", "laidback")),
    Morning("Morning", "Start the day on the right note", "Feel good", "ggMPOg1uXzZQbDB5eThLRTQ3", 0xFFF08C1A, 0xFFFFE3A6, listOf("happy", "confident", "pop")),
    Motivation("Motivation", "Get moving and stay moving", "Energize", "ggMPOg1uX2lRZUZiMnNrQnJW", 0xFFBF1F4A, 0xFFFFB2C7, listOf("motivation", "power", "beast")),
    Outdoors("Outdoors", "Tracks for fresh air", "Workout", "ggMPOg1uXzIxYkNac21YZ2Z0", 0xFF4C8A1F, 0xFFD4F5A8, listOf("outdoor", "running")),
    Party("Party", "Turn it up and dance", "Party", "ggMPOg1uX2w1aW1CRDFTSUNo", 0xFFC2297A, 0xFFFFBFE0, listOf()),
    Sleep("Sleep", "Drift off to these", "Sleep", "ggMPOg1uX1MxaFQ3Z0JMZkN4", 0xFF26266E, 0xFFC2C7FF, listOf()),
    Social("Social", "Good times with good company", "Party", "ggMPOg1uX2w1aW1CRDFTSUNo", 0xFFE04F7A, 0xFFFFD1DE, listOf("party today", "chill party", "throwback")),
    Sports("Sports", "Game-day energy", "Energize", "ggMPOg1uX2lRZUZiMnNrQnJW", 0xFF1C6BD1, 0xFFB8D9FF, listOf("beast", "power", "hip-hop")),
    Summertime("Summertime Sounds", "Warm-weather favourites", "Feel good", "ggMPOg1uXzZQbDB5eThLRTQ3", 0xFFFF8C00, 0xFFFFE6A8, listOf("dance", "kicking back", "feel-good pop")),
    Holiday("Holiday", "Festive sounds for the season", "Feel good", "ggMPOg1uXzZQbDB5eThLRTQ3", 0xFFC72929, 0xFFFFC7C7, listOf("throwback", "happy")),
    Weekend("Weekend", "Make the weekend count", "Party", "ggMPOg1uX2w1aW1CRDFTSUNo", 0xFF7A3DC2, 0xFFE3CCFF, listOf("party today", "dance")),
    Wellbeing("Wellbeing", "Breathe in, breathe out", "Chill", "ggMPOg1uX1JOQWZFeDByc2Jm", 0xFF36A88A, 0xFFC7F7E6, listOf("mindfulness", "meditation", "yoga")),
    Work("Work", "Focus for the workday", "Focus", "ggMPOg1uX0NvNGNhWThMYWRh", 0xFF3D63C9, 0xFFC4D1FF, listOf("flow", "instrumental", "reading"));

    val title: String get() = tr(word)
    val line: String get() = tr(said)
    val back = Color(back); val ink = Color(line)

    companion object {
        const val PAGE = "FEmusic_moods_and_genres_category"
        val core = listOf(Energy, Relax, FeelingBlue, FeelGood, Focus, Heartbreak, Love)

        /** What suits the hour, mostly. */
        fun now(): Mood = when (LocalTime.now().hour) {
            in 5..8 -> listOf(Energy, FeelGood, Focus); in 9..11 -> listOf(Focus, FeelGood, Energy); in 12..16 -> listOf(FeelGood, Focus, Energy, Relax)
            in 17..19 -> listOf(Energy, FeelGood, Relax); in 20..22 -> listOf(Love, Relax, Heartbreak, FeelGood); else -> listOf(Relax, FeelingBlue, Heartbreak, Love)
        }.let { if (Math.random() < 0.7) it.random() else entries.random() }
    }
}

/** A mood's own radio: songs out of three of its playlists, picked by the hour and the country. */
object MoodStation {
    private val here: List<String> get() = when (Locale.getDefault().country) {
        "IN" -> listOf("bollywood", "indian", "hindi", "punjabi", "desi"); "PK" -> listOf("pakistani", "urdu", "punjabi"); "KR" -> listOf("k-pop", "korean"); "JP" -> listOf("j-pop", "japanese")
        "BR" -> listOf("brazil", "sertanejo", "funk"); "MX", "ES", "AR", "CO", "CL", "PE" -> listOf("latin", "latino", "reggaeton"); else -> emptyList()
    }

    suspend fun play(mood: Mood) {
        try {
            val songs = songs(mood)
            if (songs.isEmpty()) return Toast.show(tr("No playlists for this mood right now"), Toast.Kind.Info)
            Player.play(songs, 0, mood.title, "mood:${mood.name}", true, anywhere = true)
        } catch (e: CancellationException) { throw e } catch (_: Exception) { Toast.failure(tr("Couldn't play this mood")) }
    }

    private suspend fun songs(mood: Mood): List<QueueEntry> = coroutineScope {
        val params = runCatching { YouTube.moods().flatMap { it.items }.firstOrNull { it.title.equals(mood.category, true) }?.params }.getOrNull() ?: mood.params
        fun lists(shelf: HomeShelf) = shelf.items.filter { it.browseId?.startsWith("VL") == true }
        val shelves = YouTube.mood(Mood.PAGE, params).shelves.filter { lists(it).isNotEmpty() }
        if (shelves.isEmpty()) return@coroutineScope emptyList()
        fun score(shelf: HomeShelf) = shelf.title.lowercase().let { title -> 2 * mood.hints.count { it in title } + here.count { it in title } }
        val best = shelves.maxOf(::score)
        val chosen = lists(shelves.filter { score(it) == best }.random()).take(6).shuffled().take(3)
        chosen.map { async { runCatching { YouTube.page(it.browseId!!) }.getOrNull() } }.awaitAll().filterNotNull()
            .flatMap { page -> page.songs.map { QueueEntry.from(it).let { song -> if (song.thumbnailUrl == null) song.copy(thumbnailUrl = page.thumbnailUrl) else song } } }
            .distinctBy { it.id }.shuffled().take(60)
    }
}

@Composable
fun MoodTile(mood: Mood, side: Dp) {
    var busy by remember { mutableStateOf(false) }
    Column(Modifier.width(side), Arrangement.spacedBy(10.dp)) {
        Pressable({ if (!busy) { Haptics.play(Haptic.Tap); busy = true; Player.scope.launch { try { MoodStation.play(mood) } finally { busy = false } } } }, Modifier.size(side).clip(rounded(12.dp)), scale = 0.97f, fade = 0.85f, label = mood.title) {
            MoodPicture(mood, Modifier.matchParentSize())
            Glyph("bch-logo", 16.6.dp, 11.dp, Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 8.dp), Color.White)
            if (busy) Spinner(24.dp, Color.White)
        }
        Text(mood.title, Type.itemTitle, lines = 1)
    }
}

@Composable
fun MoodShelf() {
    val stack = LocalStack.current
    val moods = remember { Mood.core.shuffled() }
    Column(verticalArrangement = Arrangement.spacedBy(Metrics.headingSpacing)) {
        Heading("Find Your Mood", Modifier.padding(horizontal = 24.dp)) { stack?.push { MoodsPage() } }
        Sideways { items(moods) { MoodTile(it, Metrics.shelfCard) } }
    }
}

@Composable
private fun MoodsPage() = ListPage(tr("Find Your Mood"), spacing = 20.dp) { grid(Mood.entries, 2, 12.dp) { mood, side -> MoodTile(mood, side) } }

/** The mood's drawing: one line, one colour, on another. */
@Composable
fun MoodPicture(mood: Mood, modifier: Modifier) = Canvas(modifier) {
    drawRect(mood.back)
    val side = size.width * 0.7f
    Emblem(this, (size.width - side) / 2, (size.width - side) / 2, side, mood.ink, size.width * 2f / 150f).draw(mood)
}

private class Emblem(val on: DrawScope, val left: Float, val top: Float, val side: Float, val ink: Color, width: Float) {
    val pen = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun at(x: Float, y: Float) = Offset(left + side * x, top + side * y)
    val middle = at(0.5f, 0.5f)
    fun path(path: Path, alpha: Float = 1f, stroke: Stroke = pen) = on.drawPath(path, ink, alpha, stroke)
    fun line(a: Offset, b: Offset, alpha: Float = 1f) = on.drawLine(ink, a, b, pen.width, StrokeCap.Round, alpha = alpha)
    fun line(x: Float, y: Float, x2: Float, y2: Float, alpha: Float = 1f) = line(at(x, y), at(x2, y2), alpha)
    fun ring(c: Offset, r: Float, alpha: Float = 1f) = on.drawCircle(ink, side * r, c, alpha, pen)
    fun oval(c: Offset, w: Float, h: Float, alpha: Float = 1f) = on.drawOval(ink, c - Offset(side * w / 2, side * h / 2), Size(side * w, side * h), alpha, pen)
    fun poly(closed: Boolean, vararg xy: Float) = Path().apply { for (i in xy.indices step 2) at(xy[i], xy[i + 1]).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) }; if (closed) close() }
    fun Path.quad(c: Offset, to: Offset) = quadraticTo(c.x, c.y, to.x, to.y)
    fun curve(n: Int, f: (Float) -> Offset) = Path().apply { for (k in 0..n) f(k / n.toFloat()).let { if (k == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } }
    fun turned(degrees: Float, about: Offset, block: () -> Unit) = on.rotate(degrees, about) { block() }
    fun wave(offset: Float) = sin(2 * PI * offset).toFloat()
    fun edge(share: Float) = (if (share > 0.85f) (1 - share) / 0.15f else if (share < 0.15f) share / 0.15f else 1f).coerceIn(0f, 1f)
    fun around(degrees: Float, r: Float, c: Offset = middle) = Math.toRadians(degrees.toDouble()).let { c + Offset(side * r * cos(it).toFloat(), side * r * sin(it).toFloat()) }
    fun arc(c: Offset, w: Float, h: Float, from: Float, sweep: Float) = curve(64) { t -> Math.toRadians((from + sweep * t).toDouble()).let { c + Offset(side * w / 2 * cos(it).toFloat(), side * h / 2 * sin(it).toFloat()) } }
    fun heart() = Path().apply {
        val r = 0.24f; val low = at(0.5f, 0.92f); moveTo(low.x, low.y); val a = at(0.28f - r * 0.707f, 0.3f + r * 0.707f); lineTo(a.x, a.y)
        arcTo(Rect(at(0.28f, 0.3f), side * r), 135f, 195f, false); arcTo(Rect(at(0.72f, 0.3f), side * r), 210f, 195f, false); close()
    }

    fun draw(mood: Mood) {
        when (mood) {
            Mood.Energy -> path(poly(true, 0.486f, 0.123f, 0.886f, 0.123f, 0.532f, 0.509f, 0.877f, 0.509f, 0.114f, 0.895f, 0.409f, 0.614f, 0.105f, 0.614f))
            Mood.Relax -> listOf(Triple(0.17f, 0.44f, 0.18f), Triple(0.38f, 0.68f, 0.28f), Triple(0.66f, 0.84f, 0.36f)).forEachIndexed { i, (y, w, h) -> val sway = wave(i * 0.22f); val c = at(0.5f + 0.015f * sway, y); turned(4 * sway, c) { oval(c, w, h) } }
            Mood.FeelingBlue -> path(curve(320) { t -> val a = PI + t * 5.5 * 2 * PI; at(0.5f + 0.38f * (1 - 0.72f * t) * cos(a).toFloat(), 0.1f + 0.78f * t + 0.075f * (1 - 0.55f * t) * sin(a).toFloat()) })
            Mood.FeelGood -> path(Path().apply { val a = at(0.5f, 0.06f); moveTo(a.x, a.y); quad(at(0.56f, 0.44f), at(0.94f, 0.5f)); quad(at(0.56f, 0.56f), at(0.5f, 0.94f)); quad(at(0.44f, 0.56f), at(0.06f, 0.5f)); quad(at(0.44f, 0.44f), a); close() })
            Mood.Focus -> for (i in 1..4) ring(middle, 0.5f * i / 4, if (i == 4) 1f else edge(i / 4f))
            Mood.Heartbreak -> path(heart(), stroke = Stroke(pen.width, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(side * 0.075f, side * 0.055f))))
            Mood.Love -> path(heart())
            Mood.AfterHours -> {
                val c = at(0.42f, 0.52f); val b = at(0.59f, 0.418f); val disc = Path().apply { addOval(Rect(c, side * 0.34f)) }; val bite = Path().apply { addOval(Rect(b, side * 0.2992f)) }
                on.clipPath(disc) { this@Emblem.path(bite) }; on.clipPath(bite, ClipOp.Difference) { this@Emblem.path(disc) }
                listOf(Triple(0.8f, 0.22f, 0.07f), Triple(0.86f, 0.58f, 0.05f), Triple(0.68f, 0.82f, 0.04f)).forEachIndexed { i, (x, y, r) ->
                    val m = at(x, y); val d = side * r; val s = d * 0.12f
                    path(Path().apply { moveTo(m.x, m.y - d); quadraticTo(m.x + s, m.y - s, m.x + d, m.y); quadraticTo(m.x + s, m.y + s, m.x, m.y + d); quadraticTo(m.x - s, m.y + s, m.x - d, m.y); quadraticTo(m.x - s, m.y - s, m.x, m.y - d); close() }, 0.25f + 0.75f * (0.5f + 0.5f * wave(i / 3f)))
                }
            }
            Mood.AloneTime -> for (i in 1..3) oval(at(0.5f, 0.55f), i / 4f, i / 4f * 0.42f, edge(i / 4f))
            Mood.Chill -> on.clipRect(left, top, left + side, top + side) { listOf(0.32f, 0.5f, 0.68f).forEachIndexed { row, y -> this@Emblem.path(curve(80) { u -> at(u, y + 0.05f * sin(2 * PI * (u / 0.33 - row * 0.15)).toFloat()) }) } }
            Mood.Commuting -> { line(0.06f, 0.95f, 0.44f, 0.14f); line(0.94f, 0.95f, 0.56f, 0.14f); line(0.15f, 0.14f, 0.85f, 0.14f); for (k in 0..4) { val u = k / 5f; val y = 0.18f + 0.77f * u * u; line(0.5f, y, 0.5f, minOf(y + 0.02f + 0.08f * u, 0.95f), edge(u)) } }
            Mood.EatingCooking -> { path(arc(at(0.5f, 0.6f), 0.76f, 0.7f, 0f, 180f)); line(0.05f, 0.6f, 0.95f, 0.6f); listOf(0.36f, 0.5f, 0.64f).forEachIndexed { i, x -> val rise = i / 3f; path(curve(30) { u -> at(x + 0.035f * sin(2 * PI * (u * 1.2 + rise)).toFloat(), 0.5f - 0.3f * u - 0.1f * rise) }, sin(PI * rise).toFloat()) } }
            Mood.Evening -> { line(0.04f, 0.62f, 0.96f, 0.62f); line(0.2f, 0.73f, 0.8f, 0.73f); line(0.36f, 0.84f, 0.64f, 0.84f); on.clipRect(bottom = at(0f, 0.62f).y) { ring(at(0.5f, 0.6f), 0.26f) } }
            Mood.Fitness -> { path(poly(false, 0f, 0.55f, 0.28f, 0.55f, 0.36f, 0.42f, 0.44f, 0.76f, 0.52f, 0.18f, 0.6f, 0.84f, 0.67f, 0.55f, 1f, 0.55f), 0.3f); path(poly(false, 0.395f, 0.57f, 0.44f, 0.76f, 0.52f, 0.18f, 0.6f, 0.84f, 0.617f, 0.77f)) }
            Mood.Gaming -> for (s in listOf(0.9f, 0.62f, 0.34f)) on.drawRect(ink, at(0.5f - s / 2, 0.5f - s / 2), Size(side * s, side * s), style = pen)
            Mood.Home -> { path(poly(true, 0.5f, 0.1f, 0.94f, 0.5f, 0.82f, 0.5f, 0.82f, 0.92f, 0.18f, 0.92f, 0.18f, 0.5f, 0.06f, 0.5f)); on.drawRect(ink, at(0.41f, 0.66f), Size(side * 0.18f, side * 0.26f), style = pen); on.drawRect(ink, at(0.27f, 0.56f), Size(side * 0.1f, side * 0.1f), 0.375f); on.drawRect(ink, at(0.27f, 0.56f), Size(side * 0.1f, side * 0.1f), style = pen) }
            Mood.Morning -> { val sun = at(0.5f, 0.665f); line(0.04f, 0.72f, 0.96f, 0.72f); on.clipRect(bottom = at(0f, 0.72f).y) { ring(sun, 0.2f); for (k in 0..8) { val a = 180 + (k + 0.5f) * 20; line(around(a, 0.28f, sun), around(a, 0.38f, sun)) } } }
            Mood.Motivation -> for (k in 1..2) { val u = k / 3f; val y = 0.82f - 0.66f * u; path(poly(false, 0.22f, y + 0.17f, 0.5f, y, 0.78f, y + 0.17f), sin(PI * u).toFloat()) }
            Mood.Outdoors -> { path(poly(false, 0.02f, 0.86f, 0.36f, 0.36f, 0.55f, 0.62f, 0.7f, 0.44f, 0.98f, 0.86f)); line(0.02f, 0.86f, 0.98f, 0.86f); ring(at(0.8f, 0.2f), 0.09f) }
            Mood.Party -> listOf(Triple(0.24f, 0.24f, 0.14f), Triple(0.72f, 0.18f, 0.11f), Triple(0.52f, 0.5f, 0.17f), Triple(0.2f, 0.72f, 0.1f), Triple(0.8f, 0.66f, 0.13f), Triple(0.56f, 0.88f, 0.08f)).forEachIndexed { i, (x, y, r) -> val d = r * (0.85f + 0.15f * wave(i / 6f)); val c = at(x, y); path(Path().apply { for (k in 0..9) around(k * 36f - 90, if (k % 2 == 0) d else d * 0.45f, c).let { if (k == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) }; close() }) }
            Mood.Sleep -> { path(arc(at(0.5f, 0.43f), 0.76f, 0.46f, 10f, 160f)); for (k in 0..4) { val a = Math.toRadians(30.0 + k * 30); val b = at(0.5f + 0.38f * cos(a).toFloat(), 0.43f + 0.23f * sin(a).toFloat()); line(b, b + Offset(side * 0.08f * cos(a).toFloat(), side * 0.1f * sin(a).toFloat())) } }
            Mood.Social -> { ring(at(0.38f, 0.5f), 0.27f); ring(at(0.62f, 0.5f), 0.27f) }
            Mood.Sports -> { ring(middle, 0.44f); on.clipPath(Path().apply { addOval(Rect(middle, side * 0.44f)) }) { ring(middle - Offset(side * 0.55f, 0f), 0.418f); ring(middle + Offset(side * 0.55f, 0f), 0.418f) } }
            Mood.Summertime -> { ring(middle, 0.22f); for (k in 0..11) line(around(k * 30f, 0.31f), around(k * 30f, 0.46f)) }
            Mood.Holiday -> for (k in 0..5) { val a = k * 60f; line(middle, around(a, 0.46f)); for (d in listOf(0.22f, 0.34f)) for (t in listOf(-45f, 45f)) { val b = around(a, d); line(b, around(a + t, 0.1f, b)) } }
            Mood.Weekend -> { ring(middle, 0.46f); ring(middle, 0.16f); on.drawCircle(ink, side * 0.025f, middle); for (r in listOf(0.36f, 0.27f)) for (s in listOf(200f, 20f)) path(arc(middle, r * 2, r * 2, s, 70f)) }
            Mood.Wellbeing -> { val b = at(0.5f, 0.84f); for (a in listOf(-62f, -31f, 0f, 31f, 62f)) turned(a * 0.85f, b) { path(Path().apply { moveTo(b.x, b.y); quad(at(0.66f, 0.52f), at(0.5f, 0.185f)); quad(at(0.34f, 0.52f), b) }) } }
            Mood.Work -> { on.drawRoundRect(ink, at(0.16f, 0.18f), Size(side * 0.68f, side * 0.48f), androidx.compose.ui.geometry.CornerRadius(side * 0.03f), pen); line(0.04f, 0.78f, 0.96f, 0.78f); line(0.16f, 0.66f, 0.04f, 0.78f); line(0.84f, 0.66f, 0.96f, 0.78f); line(0.28f, 0.36f, 0.64f, 0.36f); line(0.28f, 0.48f, 0.55f, 0.48f); line(0.59f, 0.43f, 0.59f, 0.53f) }
        }
    }
}
