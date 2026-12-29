package com.bitchord.app.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text as saysText
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bitchord.app.player.LyricsTiming
import com.bitchord.app.player.Player
import com.bitchord.app.ui.kit.LocalReduceMotion
import com.bitchord.app.ui.kit.Motion
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** The place in the song the words go by. */
fun lyricMs(): Long = maxOf(0, (Player.heard() * 1000).toLong() - LyricsTiming.ms)

/** The same, moving with the screen while [runs]: at most sixty times a second, which is what the eye follows. */
@Composable
fun rememberLyricClock(runs: Boolean): State<Long> {
    val ms = remember { mutableLongStateOf(lyricMs()) }
    LaunchedEffect(runs) {
        ms.longValue = lyricMs()
        var last = 0L
        while (runs) withFrameNanos { now -> if (now - last >= 15_000_000) { last = now; ms.longValue = lyricMs() } }
    }
    return ms
}

/** How a line is lit: what is not sung yet, how far a word rises, how held notes glow. */
class SungLook(val unsung: Float, val rise: Dp, val glow: Float, val glowRadius: Dp, val feather: Dp, val heldMs: Long, val swells: Boolean, val shadow: Float = 0f)

private fun outCubic(t: Float): Float { val u = 1 - t.coerceIn(0f, 1f); return 1 - u * u * u }

/**
 * A line whose words light up one after the other: the light runs through each
 * word as it is sung, the word rises a little, a held one swells and glows.
 * When the line is over it sinks back in half a second.
 */
@Composable
fun SungLine(
    sung: SungText, style: TextStyle, look: SungLook, lit: Boolean, clock: State<Long>, modifier: Modifier = Modifier, color: Color = Color.White, lines: Int = Int.MAX_VALUE,
    measurer: TextMeasurer = rememberTextMeasurer(24),
) {
    val still = LocalReduceMotion.current
    val light = remember(sung) { Animatable(if (lit) 1f else 0f) }
    LaunchedEffect(lit) { if (lit) light.snapTo(1f) else light.animateTo(0f, Motion.easeInOut(0.45)) }
    val holder = remember { arrayOfNulls<TextLayoutResult>(1) }
    Spacer(
        modifier.semantics { saysText = AnnotatedString(sung.text) }.layout { item, room ->
            val set = measurer.measure(sung.text, style, TextOverflow.Ellipsis, maxLines = lines, constraints = Constraints(maxWidth = room.maxWidth))
            holder[0] = set
            // Where the paragraph is not as wide as its place, it stands as the style says.
            val width = if (room.hasBoundedWidth) room.maxWidth else set.size.width
            val put = item.measure(Constraints.fixed(width, set.size.height))
            layout(width, set.size.height) { put.place(0, 0) }
        }.drawWithCache {
            val set = holder[0]
            val under = if (look.shadow > 0) Shadow(Color.Black.copy(alpha = look.shadow), Offset(0f, 1.dp.toPx()), 4.dp.toPx()) else null
            if (set == null) return@drawWithCache onDrawBehind { }
            // Only a line that is lit is drawn word by word.
            var placed: List<Placed>? = null
            onDrawBehind {
                val on = light.value
                val words = if (on <= 0f) emptyList() else placed ?: place(sung, set, style, measurer).also { placed = it }
                if (words.isEmpty()) { drawText(set, color, shadow = under); return@onDrawBehind }
                val ms = clock.value
                val dim = 1 + (look.unsung - 1) * on
                val rise = if (still) 0f else look.rise.toPx()
                for (word in words) word(set, word, ms, color, dim, rise * on, look, on, under, still)
            }
        },
    )
}

/** A word, or as much of it as stands in one row; [alone] is it set by itself, from [up] so that its letters stand on the line. */
internal class Placed(val startMs: Long, val endMs: Long, val left: Float, val top: Float, val right: Float, val bottom: Float, val rtl: Boolean, val alone: TextLayoutResult?, val up: Float)

/**
 * Where the words of a line are. Each is set by itself: cut out of the line, it
 * brings bits of the words and rows around it along as it rises, grows and glows.
 * One that goes on in the next row is lit row after row.
 */
internal fun place(sung: SungText, set: TextLayoutResult, style: TextStyle, measurer: TextMeasurer): List<Placed> = buildList {
    val text = set.layoutInput.text.text
    for (word in sung.words) {
        if (word.to > text.length || word.to <= word.from) continue
        val rows = (set.getLineForOffset(word.from)..set.getLineForOffset(word.to - 1)).mapNotNull { row ->
            val from = max(word.from, set.getLineStart(row)); val to = min(word.to, set.getLineEnd(row))
            if (to > from) Triple(row, from, to) else null
        }
        val boxes = rows.map { (_, from, to) -> set.getBoundingBox(from) to set.getBoundingBox(to - 1) }
        val wide = boxes.map { (a, b) -> max(a.right, b.right) - min(a.left, b.left) }
        val total = wide.sum().coerceAtLeast(1f)
        var said = 0f
        rows.forEachIndexed { i, (row, from, to) ->
            val (a, b) = boxes[i]
            val rtl = b.right < a.right
            val start = word.startMs + ((word.endMs - word.startMs) * (said / total)).toLong()
            said += wide[i]
            val end = if (i == rows.lastIndex) word.endMs else word.startMs + ((word.endMs - word.startMs) * (said / total)).toLong()
            // Letters that join their neighbours look different alone, and a line that is cut short has its dots to show.
            val joined = rtl && ((from > 0 && text[from - 1].isLetter()) || (to < text.length && text[to].isLetter()))
            val alone = if (joined || set.hasVisualOverflow) null else measurer.measure(text.substring(from, to), style, maxLines = 1, softWrap = false)
            add(Placed(start, end, min(a.left, b.left), a.top, max(a.right, b.right), a.bottom, rtl, alone, if (alone == null) 0f else set.getLineBaseline(row) - alone.firstBaseline))
        }
    }
}

internal fun DrawScope.word(set: TextLayoutResult, at: Placed, ms: Long, color: Color, dim: Float, rise: Float, look: SungLook, on: Float, under: Shadow?, still: Boolean) {
    val lasts = max(1L, at.endMs - at.startMs)
    val t = (ms - at.startMs) / lasts.toFloat()
    val lift = if (ms < at.startMs) 0f else rise * outCubic((ms - at.startMs) / max(lasts / 3f, 250f))
    val held = look.heldMs in 1..lasts && t in 0f..1f && !still
    val wave = if (held) sin(PI * t).toFloat() else 0f
    val alone = at.alone
    val text = alone ?: set
    val place = if (alone != null) Offset(at.left, at.up) else Offset.Zero
    translate(0f, -lift) {
        val swell = if (look.swells && held) 1 + min(0.03f * lasts / 1000f, 0.06f) * wave * on else 1f
        scale(swell, swell, Offset((at.left + at.right) / 2, (at.top + at.bottom) / 2)) {
            cut(at) {
                when {
                    t >= 1f -> drawText(text, color, place, shadow = under)
                    t <= 0f -> drawText(text, color.copy(alpha = color.alpha * dim), place, shadow = under)
                    else -> {
                        val feather = look.feather.toPx()
                        val run = at.right - at.left + feather
                        // A brush goes by the text it is drawn with.
                        val front = (if (at.rtl) at.right - run * t else at.left - feather + run * t) - place.x
                        val faint = color.copy(alpha = color.alpha * dim)
                        val brush = Brush.horizontalGradient(if (at.rtl) listOf(faint, color) else listOf(color, faint), front, front + feather)
                        val glow = if (held && alone != null && look.glow > 0) Shadow(color.copy(alpha = look.glow * wave * on), Offset.Zero, look.glowRadius.toPx() * 1.4f) else under
                        // Said each time: a brush takes over the transparency of what was drawn before it.
                        drawText(text, brush, place, alpha = 1f, shadow = glow)
                    }
                }
            }
        }
    }
}

/** A word that is not set by itself is cut out of its line, with nothing of the others. */
private inline fun DrawScope.cut(at: Placed, draw: DrawScope.() -> Unit) {
    if (at.alone != null) draw() else clipRect(at.left - 1.dp.toPx(), at.top, at.right + 1.dp.toPx(), at.bottom) { draw() }
}

/** The three dots of a stretch without words: they fill one by one, breathe, and go with a last swell. */
@Composable
fun SungDots(fromMs: Long, untilMs: Long, clock: State<Long>, dot: Dp = 13.dp, spacing: Dp = 5.dp, modifier: Modifier = Modifier, appears: Boolean = false) {
    val still = LocalReduceMotion.current
    Spacer(modifier.size(dot * 3 + spacing * 2, dot).drawWithCache {
        onDrawBehind {
            val total = max(1L, untilMs - fromMs) / 1000f
            val at = ((clock.value - fromMs) / 1000f).coerceIn(0f, total)
            val exit = 0.6f; val waiting = total - exit
            var big = 1f; var alpha = 1f
            if (!still && waiting > exit) {
                val breaths = (waiting / 3f).toInt()
                val peak = waiting + exit * 0.45f
                if (at <= waiting) { if (breaths > 0) big = 1 + 0.07f * (1 - cos(2 * PI * at / (waiting / breaths))).toFloat() }
                else if (at <= peak) big = 1 + 0.22f * ((at - waiting) / (peak - waiting))
                else { val u = (at - peak) / (total - peak); big = 1.22f - 0.82f * u; alpha = 1 - u }
            }
            val d = dot.toPx(); val step = d + spacing.toPx()
            scale(big, big) {
                for (i in 0..2) {
                    var grown = 1f; var seen = 1f; var up = 0f
                    if (appears && !still && total > 1.74f) {
                        val t = ((at - 0.18f - i * 0.16f) / 0.62f).coerceIn(0f, 1f)
                        grown = 1 - 0.8f * exp(-5.5f * t) * cos(4.6f * t) * (1 - t); seen = min(1f, t / 0.7f); up = d * 0.45f * (1 - outCubic(t))
                    }
                    val full = ((at - i * total / 3) / (total / 3)).coerceIn(0f, 1f)
                    drawCircle(Color.White.copy(alpha = (0.25f + 0.75f * full) * seen * alpha), d / 2 * grown, Offset(d / 2 + i * step, size.height / 2 + up))
                }
            }
        }
    })
}
