package com.bitchord.app.ui.player

import android.graphics.Bitmap
import android.graphics.Color as Pixel
import android.os.Build
import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.bitchord.app.data.Prefs
import com.bitchord.app.player.MovingCovers
import com.bitchord.app.player.Player
import com.bitchord.app.player.QueueEntry
import com.bitchord.app.ui.kit.LocalReduceMotion
import com.bitchord.app.ui.kit.Motion
import com.bitchord.app.ui.kit.MovingPicture
import com.bitchord.app.ui.kit.Pictures
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Everything the player's background is made of for one cover, worked out once from a small copy of it. */
class Backdrop(
    val key: String,
    /** The cover carried on below itself, 32×32. */
    val under: ImageBitmap,
    /** The cover out of focus, for behind the lyrics and the queue. */
    val blurred: ImageBitmap,
    /** The cover a little out of focus: its top is mirrored behind the status bar. */
    val soft: ImageBitmap,
    val base: Color, val blobs: List<Color>,
)

object Backdrops {
    private val made = LruCache<String, Backdrop>(40)

    fun key(entry: QueueEntry?) = entry?.let { it.thumbnailUrl ?: it.id }
    fun ready(entry: QueueEntry?): Backdrop? = key(entry)?.let(made::get)

    suspend fun of(entry: QueueEntry): Backdrop {
        val key = key(entry)!!
        made[key]?.let { return it }
        val cover = Pictures.bitmap(entry.thumbnailUrl, 120)
        return withContext(Dispatchers.Default) { make(key, entry.id, cover) }.also { if (cover != null) made.put(key, it) }
    }

    private fun make(key: String, id: String, cover: Bitmap?): Backdrop {
        val n = 120
        val pixels = IntArray(n * n)
        if (cover != null) Bitmap.createScaledBitmap(cover, n, n, true).getPixels(pixels, 0, n, 0, 0, n, n)
        val colors = if (cover != null) sample(pixels, n) else hashed(id)
        val (base, blobs) = mesh(colors)
        if (cover == null) for (i in pixels.indices) pixels[i] = Pixel.rgb((blobs[(i / n) * 4 / n].red * 255).toInt(), (blobs[(i / n) * 4 / n].green * 255).toInt(), (blobs[(i / n) * 4 / n].blue * 255).toInt())
        return Backdrop(key, under(pixels, n, id), blur(pixels, n, 60, 5), blur(pixels, n, 120, 3), base, blobs)
    }

    /** Three passes of a box are as good as a bell curve. */
    private fun blur(from: IntArray, n: Int, size: Int, radius: Int): ImageBitmap {
        var now = if (size == n) from.copyOf() else IntArray(size * size) { i ->
            val x = i % size * n / size; val y = i / size * n / size; val step = n / size
            var r = 0; var g = 0; var b = 0
            for (dy in 0 until step) for (dx in 0 until step) { val p = from[(y + dy) * n + x + dx]; r += Pixel.red(p); g += Pixel.green(p); b += Pixel.blue(p) }
            Pixel.rgb(r / (step * step), g / (step * step), b / (step * step))
        }
        var next = IntArray(size * size)
        val window = 2 * radius + 1
        repeat(3) {
            for (across in 0..1) {
                val step = if (across == 0) 1 else size; val line = if (across == 0) size else 1
                for (row in 0 until size) {
                    val start = row * line
                    var r = 0; var g = 0; var b = 0
                    fun add(at: Int, sign: Int) { val p = now[start + at.coerceIn(0, size - 1) * step]; r += sign * Pixel.red(p); g += sign * Pixel.green(p); b += sign * Pixel.blue(p) }
                    for (i in -radius..radius) add(i, 1)
                    for (i in 0 until size) { next[start + i * step] = Pixel.rgb(r / window, g / window, b / window); add(i + radius + 1, 1); add(i - radius, -1) }
                }
                val kept = now; now = next; next = kept
            }
        }
        return Bitmap.createBitmap(now, size, size, Bitmap.Config.ARGB_8888).asImageBitmap()
    }

    /** The colours of the cover's foot, spread and turned a little for each song, so that the page goes on where the picture ends. */
    private fun under(pixels: IntArray, n: Int, id: String): ImageBitmap {
        val g = 6; val size = 32
        var grid = Array(g * g) { DoubleArray(3) }
        for (y in 0 until n) for (x in 0 until n) {
            val cell = (n - 1 - y) / 20 * g + x / 20; val p = pixels[y * n + x]
            grid[cell][0] += Pixel.red(p) / 400.0; grid[cell][1] += Pixel.green(p) / 400.0; grid[cell][2] += Pixel.blue(p) / 400.0
        }
        for (i in grid.indices) {
            val rgb = grid[i].map { it / 255 }
            val hi = rgb.max(); val lo = rgb.min(); val light = (hi + lo) / 2; val chroma = hi - lo
            val lifted = max(0.045, light)
            val saturation = if (chroma > 0) chroma / max(1e-6, 1 - abs(2 * light - 1)) else 0.0
            val more = (1 - abs(2 * lifted - 1)) * min(1.0, saturation * 1.12)
            grid[i] = rgb.map { ((lifted + if (chroma > 0) (it - light) * more / chroma else 0.0) * 255).coerceIn(0.0, 255.0) }.toDoubleArray()
        }
        val seed = id.encodeToByteArray().fold(0) { all, byte -> all * 31 + (byte.toInt() and 255) }.toUInt()
        val shift = (seed % 6u).toInt(); val mirror = seed and 1u == 1u
        val turned = grid.copyOf()
        for (y in 1 until g) for (x in 0 until g) turned[y * g + x] = grid[y * g + ((if (mirror) 5 - x else x) + shift) % g]
        grid = turned
        fun smooth(v: Double): Double { val t = v.coerceIn(0.0, 1.0); return t * t * (3 - 2 * t) }
        val out = IntArray(size * size)
        for (y in 0 until size) {
            val fy = (y + 0.5) / size * 6 - 0.5; val y0 = floor(fy).toInt().coerceIn(0, 5); val y1 = min(5, y0 + 1); val wy = smooth(fy - y0)
            for (x in 0 until size) {
                val fx = (x + 0.5) / size * 6 - 0.5; val x0 = floor(fx).toInt().coerceIn(0, 5); val x1 = min(5, x0 + 1); val wx = smooth(fx - x0)
                fun mix(c: Int): Int { val a = grid[y0 * 6 + x0][c] * (1 - wx) + grid[y0 * 6 + x1][c] * wx; val b = grid[y1 * 6 + x0][c] * (1 - wx) + grid[y1 * 6 + x1][c] * wx; return (a * (1 - wy) + b * wy).toInt().coerceIn(0, 255) }
                out[y * size + x] = Pixel.rgb(mix(0), mix(1), mix(2))
            }
        }
        return Bitmap.createBitmap(out, size, size, Bitmap.Config.ARGB_8888).asImageBitmap()
    }

    private fun sample(pixels: IntArray, n: Int): List<Color> {
        val buckets = HashMap<Int, IntArray>()
        for (y in 0 until n step 5) for (x in 0 until n step 5) {
            val p = pixels[y * n + x]; val r = Pixel.red(p); val g = Pixel.green(p); val b = Pixel.blue(p)
            val bucket = buckets.getOrPut((r / 32 shl 10) or (g / 32 shl 5) or (b / 32)) { IntArray(4) }
            bucket[0] += r; bucket[1] += g; bucket[2] += b; bucket[3]++
        }
        return buckets.values.sortedByDescending { it[3] }.take(6).map { Color(it[0] / it[3], it[1] / it[3], it[2] / it[3]) }
    }

    private fun hashed(id: String): List<Color> { val h = (abs(id.hashCode()) % 360).toFloat(); return listOf(0f, 60f, 150f, 210f).map { Color.hsv((h + it) % 360, 0.6f, 0.4f) } }

    private fun hsv(color: Color) = FloatArray(3).also { Pixel.RGBToHSV((color.red * 255).toInt(), (color.green * 255).toInt(), (color.blue * 255).toInt(), it) }

    private fun mesh(sampled: List<Color>): Pair<Color, List<Color>> {
        val distinct = ArrayList<Color>()
        for (color in sampled) {
            val a = hsv(color)
            if (distinct.none { val b = hsv(it); min(abs(a[0] - b[0]), 360 - abs(a[0] - b[0])) < 15 && abs(a[2] - b[2]) < 0.12f }) distinct += color
            if (distinct.size == 4) break
        }
        if (distinct.isEmpty()) distinct += Color(0xFF3A1C71)
        val four = ArrayList(distinct)
        var step = 1
        while (four.size < 4) { val c = hsv(distinct[(four.size - distinct.size) % distinct.size]); four += Color.hsv((c[0] + 24 * step) % 360, c[1], (c[2] + 0.12f * step).coerceIn(0.2f, 0.7f)); step++ }
        val tuned = four.map { val c = hsv(it); Color.hsv(c[0], min(1f, c[1] * 1.35f), c[2].coerceIn(0.28f, 0.58f)) }
        val first = hsv(tuned[0])
        return Color.hsv(first[0], first[1], 0.12f) to tuned
    }

    /** What a page takes from its cover: the wash behind it and the colour of its buttons. */
    class Tint(val wash: Color, val accent: Color)
    fun tint(backdrop: Backdrop?, dark: Boolean): Tint? {
        val best = backdrop?.blobs?.map(::hsv)?.maxByOrNull { it[1] * it[2] } ?: return null
        return Tint(Color.hsv(best[0], min(0.55f, best[1] * 0.7f), if (dark) 0.16f else 0.86f),
            Color.hsv(best[0], best[1].coerceIn(0.45f, 0.85f), if (dark) max(0.62f, best[2]) else best[2].coerceIn(0.35f, 0.55f)))
    }
}

/** How far the mix between two songs has come, for whatever changes with it. */
fun mixProgress(): Float? {
    if (!Player.mixing) return null
    return Player.mixState()?.progress?.toFloat()?.coerceIn(0f, 1f)
}

/** One thing over the last: the new one is faded in, slowly along with a mix, and the old one goes when it is covered. */
class Layers<T : Any> {
    class Layer<T>(val item: T) { val alpha = Animatable(0f) }
    val all = mutableStateListOf<Layer<T>>()

    suspend fun bring(item: T, still: Boolean) {
        if (all.lastOrNull()?.item == item) return
        val layer = Layer(item)
        if (all.isEmpty() || still) { layer.alpha.snapTo(1f); all.add(layer); while (all.size > 1) all.removeAt(0); return }
        all.add(layer)
        while (true) { val at = mixProgress() ?: break; if (at >= 1f) break; val eased = (at * at * (3 - 2 * at)).let { it + (at - it) * 0.25f }; if (eased > layer.alpha.value) layer.alpha.animateTo(eased, Motion.easeInOut(0.12)) else kotlinx.coroutines.delay(60) }
        layer.alpha.animateTo(1f, Motion.easeInOut(0.45))
        while (all.size > 1 && all.first() !== layer) all.removeAt(0)
    }
}

@Composable
fun rememberBackdrops(entry: QueueEntry?): Layers<Backdrop> {
    val layers = remember { Layers<Backdrop>().apply { Backdrops.ready(entry)?.let { all.add(Layers.Layer(it)) } } }
    val still = LocalReduceMotion.current
    LaunchedEffect(Unit) { layers.all.firstOrNull()?.alpha?.snapTo(1f) }
    LaunchedEffect(Backdrops.key(entry)) { if (entry != null) layers.bring(Backdrops.of(entry), still) }
    return layers
}

private val foot = arrayOf(0f to Color.Black.copy(alpha = 0.34f), 0.55f to Color.Black.copy(alpha = 0.48f), 1f to Color.Black.copy(alpha = 0.64f))
/** Under the full-width cover, and under a cover with an edge. */
private val underHero = arrayOf(0f to Color.Black.copy(alpha = 0.5f), 0.3f to Color.Black.copy(alpha = 0.55f), 0.75f to Color.Black.copy(alpha = 0.66f), 1f to Color.Black.copy(alpha = 0.72f))
private val underSleeve = arrayOf(0f to Color.Transparent, 0.25f to Color.Black.copy(alpha = 0.5f), 0.75f to Color.Black.copy(alpha = 0.66f), 1f to Color.Black.copy(alpha = 0.72f))

private fun DrawScope.picture(image: ImageBitmap, x: Float, y: Float, w: Float, h: Float, alpha: Float, rows: IntRange? = null) {
    if (w <= 0 || h <= 0 || alpha <= 0) return
    drawImage(image, IntOffset(0, rows?.first ?: 0), IntSize(image.width, rows?.let { it.last - it.first + 1 } ?: image.height), IntOffset(x.toInt(), y.toInt()), IntSize(w.toInt() + 1, h.toInt() + 1), alpha, filterQuality = FilterQuality.Medium)
}

/**
 * Everything behind the player. [open] is how far the lyrics or the queue have
 * come: they stand on the cover out of focus, the main page on the colours that
 * go on below the cover, whose foot is at [seam].
 */
@Composable
fun PlayerBackdrop(entry: QueueEntry?, open: Boolean, seam: Float, hero: Boolean, lyrics: Boolean = false, film: () -> Float = { 0f }) {
    val layers = rememberBackdrops(entry)
    val away by animateFloatAsState(if (open) 1f else 0f, if (open) Motion.easeOut(0.2) else Motion.easeInOut(0.28, 0.2), label = "backdrop")
    val still = LocalReduceMotion.current
    val turn = remember { Animatable(0f) }
    // The colours move on a little with every song, and then rest: a page that moves by itself keeps the phone awake.
    LaunchedEffect(entry?.id) { if (!still) turn.animateTo(turn.targetValue + 1.41f, androidx.compose.animation.core.tween(8_000, easing = androidx.compose.animation.core.CubicBezierEasing(0.4f, 0f, 0.2f, 1f))) }
    Canvas(Modifier.fillMaxSize()) {
        drawRect(Color.Black)
        val w = size.width; val h = size.height
        // Around a film there is no cover to go on from: only its colours, as around a cover with an edge.
        val loose = if (hero) film() else 1f
        for (layer in layers.all) {
            val look = layer.item; val a = layer.alpha.value
            if (away < 1f && hero && loose < 1f) {
                picture(look.under, 0f, 0f, w, seam, a, 0..0)
                picture(look.under, 0f, seam, w, h - seam, a)
            }
            if (away < 1f && loose > 0f) {
                val a = a * loose
                drawRect(look.base, alpha = a)
                val r = max(w, h) * 0.7f
                for (i in 0..3) {
                    val x = (floatArrayOf(0.2f, 0.8f, 0.75f, 0.25f)[i] + 0.16f * cos(turn.value * floatArrayOf(1f, -0.7f, 0.85f, -1.15f)[i] + i * 1.7f)) * w
                    val y = (floatArrayOf(0.25f, 0.2f, 0.8f, 0.75f)[i] + 0.16f * sin(turn.value * floatArrayOf(1f, -0.7f, 0.85f, -1.15f)[i] * 0.9f + i * 2.3f)) * h
                    drawRect(Brush.radialGradient(0f to look.blobs[i].copy(alpha = 0.85f), 0.45f to look.blobs[i].copy(alpha = 0.42f), 1f to look.blobs[i].copy(alpha = 0f), center = Offset(x, y), radius = r), alpha = a)
                }
            }
            // Fills the screen as the cover would, its middle in the middle.
            if (away > 0f) { val side = max(w, h); picture(look.blurred, (w - side) / 2, (h - side) / 2, side, side, a * away) }
        }
        if (away < 1f) drawRect(Brush.verticalGradient(*(if (hero) underHero else underSleeve), startY = seam, endY = h), Offset(0f, seam), Size(w, h - seam), (1 - away) * if (hero) 1 - loose else 1f)
        if (away > 0f) drawRect(Brush.verticalGradient(*foot), alpha = away)
    }
    // Behind the words it moves on, out of focus: drawn small and scaled up, which costs next to nothing.
    val clip = MovingCovers.clip.takeIf { lyrics && open && Prefs.bool("canvas_backdrop_enabled", true) }
    if (Build.VERSION.SDK_INT >= 31) MovingPicture(clip?.backdrop, clip?.fallbackUrl, Player.isPlaying && PlayerMove.at.value > 0.5f, Modifier.fillMaxSize(), 480) { content ->
        val blur = (Prefs.get("canvas_backdrop_blur") as? Number)?.toFloat() ?: 30f; val less = if (blur >= 8) 4f else if (blur >= 3) 2f else 1f
        Box(Modifier.layout { it, room -> val placed = it.measure(Constraints.fixed((room.maxWidth / less).toInt(), (room.maxHeight / less).toInt())); layout(room.maxWidth, room.maxHeight) { placed.placeWithLayer(0, 0) { scaleX = less; scaleY = less; transformOrigin = TransformOrigin(0f, 0f) } } }
            .then(if (blur > 0) Modifier.blur((blur / less).dp) else Modifier)) { content() }
        Canvas(Modifier.fillMaxSize()) { drawRect(Brush.verticalGradient(*foot)) }
    }
}
