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
            val words = sung.words.filter { it.to <= set.layoutInput.text.length }.map { word ->
                val a = set.getBoundingBox(word.from); val b = set.getBoundingBox((word.to - 1).coerceAtLeast(word.from))
                if (b.top > a.top + 1) Placed(word, 0f, a.top, set.size.width.toFloat(), b.bottom, false)
                else Placed(word, min(a.left, b.left), a.top, max(a.right, b.right), a.bottom, b.right < a.right).also {
                    // A word that is held glows past its own edges, so it is set by itself: cut out of the line it would light bits of its neighbours.
                    if (word.endMs - word.startMs >= look.heldMs) {
                        val alone = measurer.measure(set.layoutInput.text.text.substring(word.from, word.to).trimEnd(), style, maxLines = 1, softWrap = false)
                        it.alone = alone; it.up = set.getLineBaseline(set.getLineForOffset(word.from)) - alone.firstBaseline
                    }
                }
            }
            onDrawBehind {
                val on = light.value
                if (on <= 0f || words.isEmpty()) { drawText(set, color, shadow = under); return@onDrawBehind }
                val ms = clock.value
                val dim = 1 + (look.unsung - 1) * on
                val rise = if (still) 0f else look.rise.toPx()
                for (word in words) word(set, word, ms, color, dim, rise * on, look, on, under, still)
            }
        },
    )
}

private class Placed(val word: SungWord, val left: Float, val top: Float, val right: Float, val bottom: Float, val rtl: Boolean) {
    var alone: TextLayoutResult? = null
    /** Where [alone] begins, so that its letters stand on the line. */
    var up = 0f
}

private fun DrawScope.word(set: TextLayoutResult, at: Placed, ms: Long, color: Color, dim: Float, rise: Float, look: SungLook, on: Float, under: Shadow?, still: Boolean) {
    val word = at.word
    val lasts = max(1L, word.endMs - word.startMs)
    val t = ((ms - word.startMs) / lasts.toFloat())
    val lift = if (ms < word.startMs) 0f else rise * outCubic((ms - word.startMs) / max(lasts / 3f, 250f))
    val held = look.heldMs in 1..lasts && t in 0f..1f && !still
    val wave = if (held) sin(PI * t).toFloat() else 0f
    val room = 14.dp.toPx() * (if (held) 1.6f else 0.18f)
    // A word is cut out of the whole line, so that it stands exactly where the paragraph has it.
    translate(0f, -lift) {
        val swell = if (look.swells && held) 1 + min(0.03f * lasts / 1000f, 0.06f) * wave * on else 1f
        scale(swell, swell, Offset((at.left + at.right) / 2, (at.top + at.bottom) / 2)) {
            clipRect(at.left - room, at.top - room - 4.dp.toPx(), at.right + room, at.bottom + room + 4.dp.toPx()) {
                clip(at, held, room) {
                    when {
                        t >= 1f -> drawText(set, color, shadow = under)
                        t <= 0f -> drawText(set, color.copy(alpha = color.alpha * dim), shadow = under)
                        else -> {
                            val feather = look.feather.toPx(); val wide = at.right - at.left
                            val run = wide + feather
                            // A brush goes by the text it is drawn with.
                            val own = if (held && at.alone != null) at.left else 0f
                            val front = (if (at.rtl) at.right - run * t else at.left - feather + run * t) - own
                            val bright = color; val faint = color.copy(alpha = color.alpha * dim)
                            val brush = if (at.rtl) Brush.horizontalGradient(listOf(faint, bright), front, front + feather) else Brush.horizontalGradient(listOf(bright, faint), front, front + feather)
                            val glow = if (held && look.glow > 0) Shadow(color.copy(alpha = look.glow * wave * on), Offset.Zero, look.glowRadius.toPx() * 1.4f) else under
                            // Said each time: a brush takes over the transparency of what was drawn before it.
                            val alone = at.alone
                            if (held && alone != null) drawText(alone, brush, Offset(at.left, at.up), alpha = 1f, shadow = glow) else drawText(set, brush, alpha = 1f, shadow = glow)
                        }
                    }
                }
            }
        }
    }
}

/** Neighbours keep out of each other's cut; only a glowing word is let out of its own. */
private inline fun DrawScope.clip(at: Placed, held: Boolean, room: Float, draw: DrawScope.() -> Unit) {
    if (held) draw() else clipRect(at.left - 1.dp.toPx(), at.top - room - 4.dp.toPx(), at.right + 1.dp.toPx(), at.bottom + room + 4.dp.toPx()) { draw() }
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
