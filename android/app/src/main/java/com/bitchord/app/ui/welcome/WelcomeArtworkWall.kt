package com.bitchord.app.ui.welcome

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import com.bitchord.app.ui.kit.LocalReduceMotion
import com.bitchord.app.ui.kit.Motion
import com.music.bitchord.data.http.Http
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The covers people play most now, on a leaning wall whose columns drift past each other. */
@Composable
fun WelcomeArtworkWall(turned: Boolean, modifier: Modifier = Modifier) {
    var covers by remember { mutableStateOf<List<ImageBitmap>>(emptyList()) }
    val still = LocalReduceMotion.current
    LaunchedEffect(Unit) {
        val chart = WelcomeChart.covers()
        covers = if (chart.size >= 12) chart else withContext(Dispatchers.Default) { List(24) { sleeve(it * 17 + 7) } }
    }
    val waiting by animateFloatAsState(if (covers.isEmpty()) 0.8f else 0f, Motion.easeOut(1.2))
    BoxWithConstraints(
        modifier.fillMaxSize().clipToBounds().background(Color(0xFF0E0408)).drawBehind {
            if (waiting > 0) drawRect(
                Brush.radialGradient(
                    listOf(Color(0xFF9E1740), Color(0xFF3D0D33), Color.Transparent),
                    Offset(size.width / 2, size.height * 0.28f), max(size.width, size.height) * 0.62f,
                ), alpha = waiting,
            )
        },
        contentAlignment = Alignment.Center,
    ) {
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val density = LocalDensity.current
        if (covers.isEmpty() || width <= 0 || height <= 0) return@BoxWithConstraints
        val tile = with(density) { min(width * 0.36f, height * 0.2f).coerceIn(118 * this.density, 220 * this.density) }
        val pitch = tile * 1.085f
        val columns = ceil(width * 1.55f / pitch).toInt() + 1
        val rows = ceil(height * 1.5f / pitch).toInt() + 1
        val wide = columns * pitch - tile * 0.085f
        val high = rows * pitch

        // Seconds since the covers were hung, and how far the wall has swung.
        val arrival = remember(covers) { Animatable(0f) }
        LaunchedEffect(covers) { arrival.animateTo(2f, tween(2000, easing = LinearEasing)) }
        val swing by animateFloatAsState(if (turned) 1f else -1f, if (still) tween(0) else Motion.smooth(1.1))
        val clock = remember { androidx.compose.runtime.mutableLongStateOf(0L) }
        LaunchedEffect(still) {
            if (still) return@LaunchedEffect
            val start = withFrameNanos { it } - clock.longValue
            while (true) withFrameNanos { clock.longValue = it - start }
        }

        androidx.compose.foundation.layout.Box(
            Modifier.requiredSize(with(density) { wide.toDp() }, with(density) { high.toDp() }).graphicsLayer {
                rotationY = -19 * swing
                rotationX = 10f
                rotationZ = 5 * swing
                // The eye this far away: the camera counts in inches of 72 points.
                cameraDistance = max(width, height) * 1.25f / 72
            },
        ) {
            for (column in 0 until columns) {
                val rises = column % 2 == 0
                val seconds = rows * (11 + column * 5 % 3 * 2f)
                Spacer(
                    Modifier
                        .offset { IntOffset((column * pitch).toInt(), 0) }
                        .requiredSize(with(density) { tile.toDp() }, with(density) { high.toDp() })
                        .graphicsLayer {
                            val part = clock.longValue / 1e9f / seconds % 1f
                            translationY = if (rises) -high * part else -high + tile * 0.45f + high * part
                        }
                        .drawBehind {
                            val time = arrival.value
                            val shape = Path()
                            for (row in 0 until rows * 2) {
                                val cover = covers[(column * 11 + row % rows) % covers.size]
                                val wait = if (still) 0f else abs(column - (columns - 1) / 2f) * 0.09f + row % rows * 7 % 5 * 0.07f
                                val come = arriving.transform(((time - wait) / 0.7f).coerceIn(0f, 1f))
                                if (come <= 0f) continue
                                val top = row * pitch
                                shape.reset()
                                shape.addRoundRect(RoundRect(Rect(Offset(0f, top), Size(tile, tile)), CornerRadius(tile * 0.06f)))
                                val by = if (still) 1f else 0.82f + 0.18f * come
                                scale(by, by, Offset(tile / 2, top + tile / 2)) {
                                    clipPath(shape) {
                                        drawImage(cover, dstOffset = IntOffset(0, top.toInt()), dstSize = IntSize(tile.toInt() + 1, tile.toInt() + 1),
                                            alpha = come, filterQuality = FilterQuality.Medium)
                                    }
                                }
                            }
                        },
                )
            }
        }
    }
}

private val arriving = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)

/** Apple's public chart of the listener's country: addresses of covers, and nothing sent but the country. */
private object WelcomeChart {
    private const val COUNT = 48

    @Serializable private class Chart(val feed: Feed)
    @Serializable private class Feed(val results: List<Entry> = emptyList())
    @Serializable private class Entry(val artworkUrl100: String? = null)

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun covers(): List<ImageBitmap> = withContext(Dispatchers.IO) {
        val addresses = artwork()
        val pictures = ConcurrentHashMap<Int, ImageBitmap>()
        // What has come in four seconds is what is hung.
        withTimeoutOrNull(4_000) {
            coroutineScope {
                addresses.mapIndexed { index, url -> launch { picture(url)?.let { pictures[index] = it } } }.joinAll()
            }
        }
        pictures.toSortedMap().values.toList()
    }

    private suspend fun artwork(): List<String> {
        val region = Locale.getDefault().country.lowercase(Locale.ROOT).ifEmpty { "us" }
        for (storefront in listOf(region, "us").distinct()) {
            val found = attempt {
                val text = Http.getText("https://rss.marketingtools.apple.com/api/v2/$storefront/music/most-played/100/songs.json", timeoutMillis = 8_000)
                json.decodeFromString<Chart>(text).feed.results.mapNotNull { it.artworkUrl100 }
                    .map { it.replace(Regex("\\d+x\\d+bb"), "400x400bb") }
                    .filter { android.net.Uri.parse(it).host?.endsWith("mzstatic.com") == true }.distinct()
            } ?: continue
            if (found.size >= 12) return found.take(COUNT)
        }
        return emptyList()
    }

    private suspend fun picture(url: String): ImageBitmap? = attempt {
        val bytes = Http.getBytes(url, timeoutMillis = 8_000)
        val options = BitmapFactory.Options()
        // Pictures the graphics chip owns: drawn every frame, never touched again.
        options.inPreferredConfig = Bitmap.Config.HARDWARE
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
    }

    private suspend fun <T> attempt(work: suspend () -> T): T? = try {
        work()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}

// ---- Without a connection: record sleeves drawn here -----------------------

private val palettes = listOf(
    listOf(0xFFD91C61, 0xFFFC9EB8, 0xFF210A17), listOf(0xFFFA7317, 0xFFFFCC59, 0xFF261205),
    listOf(0xFF1A8C8C, 0xFF8CE6D1, 0xFF051A1C), listOf(0xFF594DD9, 0xFFB3A6FF, 0xFF0F0D2E),
    listOf(0xFFBF338C, 0xFFFAB3D9, 0xFF24081F), listOf(0xFF33994D, 0xFFBFED99, 0xFF081F0F),
    listOf(0xFFE64D40, 0xFFFFBF99, 0xFF290D0A), listOf(0xFF8C59D9, 0xFFD9BFFF, 0xFF1A0F33),
).map { colors -> colors.map { Color(it) } }

private fun sleeve(seed: Int): ImageBitmap {
    val side = 360
    val picture = ImageBitmap(side, side)
    val random = java.util.Random(seed * 7919L)
    fun between(low: Float, high: Float) = low + (high - low) * random.nextFloat()
    val (primary, secondary, deep) = palettes[seed / 7 % palettes.size]
    val near = between(0.15f, 0.35f)
    val sign = if (random.nextBoolean()) 1 else -1
    val far = between(0.5f, 0.8f)
    val spin = between(3f, 9f)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(picture), Size(side.toFloat(), side.toFloat())) {
        val s = size.width
        fun at(x: Float, y: Float) = Offset(s / 2 + s * x, s / 2 + s * y)
        when (seed % 6) {
            0 -> {
                drawRect(deep)
                drawRect(secondary.copy(alpha = 0.16f), size = Size(s * 0.07f, s))
                val middle = at((0.16f + near * 0.5f) * sign, 0f)
                drawCircle(Color(0xFF0B0B0B), s * 0.47f, middle)
                for (groove in 1..8) drawCircle(Color.White.copy(alpha = 0.055f), s * 0.47f * groove / 9, middle, style = Stroke(s * 0.004f))
                drawCircle(primary, s * 0.15f, middle)
                drawCircle(secondary.copy(alpha = 0.9f), s * 0.05f, middle)
                drawCircle(deep, s * 0.0125f, middle)
            }
            1 -> {
                drawRect(secondary)
                drawCircle(primary, s * (0.45f + far * 0.2f), at(0f, 0.42f + near * 0.2f))
                drawCircle(deep, s * 0.31f, at((0.30f + near * 0.15f) * sign, -0.30f - near * 0.15f))
                drawCircle(deep.copy(alpha = 0.75f), s * 0.16f, at(-0.24f * sign, -0.20f), style = Stroke(s * 0.018f))
            }
            2 -> {
                drawRect(Brush.linearGradient(listOf(primary, deep)))
                val middle = at(0.22f * sign, -0.18f)
                drawCircle(Brush.radialGradient(listOf(secondary.copy(alpha = 0.95f), secondary.copy(alpha = 0f)), middle, s * 0.5f), s * 0.525f, middle)
                rotate(-24 + near * 16, at(0f, (far - 0.65f) * 0.8f)) {
                    drawRect(secondary.copy(alpha = 0.55f), at(-0.9f, (far - 0.65f) * 0.8f), Size(s * 1.8f, s * 0.014f))
                }
            }
            3 -> {
                drawRect(Brush.sweepGradient(List(28) { if (it % 2 == 0) primary else secondary } + primary))
                drawRect(Brush.radialGradient(0.19f to deep.copy(alpha = 0f), 1f to deep.copy(alpha = 0.85f), radius = s * 0.78f))
                drawCircle(deep, s * 0.10f)
                drawCircle(secondary, s * 0.17f, style = Stroke(s * 0.012f))
            }
            4 -> {
                drawRect(deep)
                for (ring in 0..4) rotate(ring * spin * if (ring % 2 == 0) 1 else -1) {
                    val wide = s * (0.88f - 0.16f * ring)
                    drawRoundRect(if (ring % 2 == 0) primary else secondary, Offset((s - wide) / 2, (s - wide) / 2), Size(wide, wide),
                        CornerRadius(s * 0.10f), style = Stroke(s * 0.03f))
                }
            }
            else -> {
                drawRect(deep)
                for (bar in 0..6) {
                    val high = s * between(0.18f, 0.62f)
                    drawRoundRect(if (bar % 3 == 2) secondary else primary, Offset(s * (0.169f + bar * 0.1f), s * 0.74f - high),
                        Size(s * 0.062f, high), CornerRadius(s * 0.031f))
                }
                drawRect(secondary.copy(alpha = 0.35f), Offset(s * 0.14f, s * 0.74f), Size(s * 0.72f, s * 0.012f))
            }
        }
    }
    return picture
}
