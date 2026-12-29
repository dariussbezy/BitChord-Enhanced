package com.bitchord.app.ui.kit

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bitchord.app.data.Haptic
import com.bitchord.app.data.Haptics

/** The turning petals the iPhone waits with. */
@Composable
fun Spinner(side: Dp = 20.dp, tint: Color = colors.secondary, modifier: Modifier = Modifier) {
    val turn by rememberInfiniteTransition(label = "spinner").animateFloat(0f, 8f, infiniteRepeatable(tween(800, easing = LinearEasing)), label = "turn")
    Spacer(modifier.size(side).drawBehind {
        val step = turn.toInt()
        val r = size.minDimension / 2
        for (i in 0 until 8) {
            val angle = Math.toRadians(i * 45.0 - 90)
            val way = Offset(kotlin.math.cos(angle).toFloat(), kotlin.math.sin(angle).toFloat())
            val age = ((step - i) % 8 + 8) % 8
            drawLine(tint.copy(alpha = tint.alpha * (1f - age * 0.105f)), center + way * (r * 0.5f), center + way * (r * 0.9f), r * 0.2f, StrokeCap.Round)
        }
    })
}

/** Three bars that dance beside the song playing. */
@Composable
fun PlayingBars(color: Color = colors.accent, moving: Boolean = true) {
    val still = LocalReduceMotion.current || !moving
    val rest = floatArrayOf(4f, 10f, 7f); val swing = floatArrayOf(10f, 5f, 9f)
    val by = if (still) null else rememberInfiniteTransition(label = "bars").animateFloat(0f, 1f, infiniteRepeatable(tween(500, easing = Motion.easeInOut), RepeatMode.Reverse), label = "bars")
    Spacer(Modifier.size(14.dp, 11.dp).drawBehind {
        val t = by?.value ?: 0f
        for (i in 0..2) {
            val h = (rest[i] + (swing[i] - rest[i]) * t).dp.toPx()
            drawRoundRect(color, Offset((1.25f + i * 4.5f).dp.toPx(), size.height - h), Size(2.5.dp.toPx(), h), CornerRadius(1.25.dp.toPx()))
        }
    })
}

/** The iPhone's switch: a wide pill with a pill in it. */
@Composable
fun Toggle(on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val by by animateFloatAsState(if (on) 1f else 0f, Motion.spring(0.34, 0.8), label = "toggle")
    val fill by animateColorAsState(if (on) colors.accent else colors.switchOff, Motion.easeInOut(0.22), label = "fill")
    Box(
        Modifier.size(64.dp, 28.dp).graphicsLayer { alpha = if (enabled) 1f else 0.4f }.clip(CapsuleShape).background(fill)
            .semantics { role = Role.Switch; toggleableState = ToggleableState(on) }.tap(enabled) { Haptics.play(if (on) Haptic.ToggleOff else Haptic.ToggleOn); onChange(!on) },
    ) { Box(Modifier.offset(x = 2.dp + 21.dp * by, y = 2.dp).size(39.dp, 24.dp).shadow(2.dp, CapsuleShape).background(Color.White, CapsuleShape)) }
}

/** A line to pull along, with the round glass knob of iOS 26. */
@Composable
fun Slide(value: Float, range: ClosedFloatingPointRange<Float> = 0f..1f, modifier: Modifier = Modifier, tint: Color = colors.accent, step: Float = 0f, enabled: Boolean = true, onDone: () -> Unit = {}, onChange: (Float) -> Unit) {
    var width by remember { mutableStateOf(1f) }
    var held by remember { mutableStateOf(false) }
    val change by rememberUpdatedState(onChange); val done by rememberUpdatedState(onDone); val now by rememberUpdatedState(value)
    val span = range.endInclusive - range.start
    val grown by animateFloatAsState(if (held) 1f else 0f, Motion.spring(0.3, 0.7), label = "knob")
    val track = colors.fill
    Box(
        modifier.fillMaxWidth().height(36.dp).onSizeChanged { width = it.width.toFloat() }.graphicsLayer { alpha = if (enabled) 1f else 0.4f }
            .pointerInput(range, step, enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val knob = 38.dp.toPx()
                    var at = (now - range.start) / span
                    held = true
                    if (kotlin.math.abs(down.position.x - (knob / 2 + at * (width - knob))) > knob) at = ((down.position.x - knob / 2) / (width - knob)).coerceIn(0f, 1f)
                    var last = now
                    fun tell() { var v = range.start + at.coerceIn(0f, 1f) * span; if (step > 0) v = range.start + Math.round((v - range.start) / step) * step; if (v != last) { last = v; change(v) } }
                    tell()
                    horizontalDrag(down.id) { at += it.positionChange().x / (width - knob); it.consume(); tell() }
                    held = false; done()
                }
            }
            .drawBehind {
                val knob = 38.dp.toPx(); val h = 6.dp.toPx(); val at = ((value - range.start) / span).coerceIn(0f, 1f)
                val x = knob / 2 + at * (size.width - knob); val y = size.height / 2
                drawRoundRect(track, Offset(0f, y - h / 2), Size(size.width, h), CornerRadius(h / 2))
                drawRoundRect(tint, Offset(0f, y - h / 2), Size(x, h), CornerRadius(h / 2))
                val big = 1f + 0.12f * grown; val kh = 24.dp.toPx() * big; val kw = knob * big
                drawRoundRect(Color.Black.copy(alpha = 0.12f), Offset(x - kw / 2, y - kh / 2 + 1.5.dp.toPx()), Size(kw, kh), CornerRadius(kh / 2))
                drawRoundRect(Color.White.copy(alpha = 1f - 0.25f * grown), Offset(x - kw / 2, y - kh / 2), Size(kw, kh), CornerRadius(kh / 2))
            },
    )
}

/** Choices side by side with a pill that glides to the chosen one: `.pickerStyle(.segmented)`. */
@Composable
fun <T> Segments(choices: List<Pair<T, String>>, chosen: T, modifier: Modifier = Modifier, onChoose: (T) -> Unit) {
    val at by animateFloatAsState(choices.indexOfFirst { it.first == chosen }.coerceAtLeast(0).toFloat(), Motion.spring(0.34, 0.84), label = "segment")
    val pill = if (colors.dark) Color(0xFF636366) else Color.White
    Box(modifier.fillMaxWidth().height(36.dp).background(colors.fill, CapsuleShape).padding(2.dp)) {
        Box(Modifier.matchParentSize().drawBehind {
            val w = size.width / choices.size
            drawRoundRect(pill, Offset(at * w, 0f), Size(w, size.height), CornerRadius(size.height / 2))
        })
        Row(Modifier.matchParentSize()) {
            for ((value, title) in choices) Box(Modifier.weight(1f).height(32.dp).tap { if (value != chosen) { Haptics.play(Haptic.Tick); onChoose(value) } }, contentAlignment = Alignment.Center) {
                Text(title, if (value == chosen) Type.subheadline.semibold else Type.subheadline.medium, modifier = Modifier.padding(horizontal = 6.dp), lines = 1, shrink = 0.7f)
            }
        }
    }
}
enum class ButtonLook { Prominent, Tinted, Gray }

/** A capsule to press: `.borderedProminent`, `.bordered`. */
@Composable
fun CapsuleButton(title: String, modifier: Modifier = Modifier, symbol: String? = null, look: ButtonLook = ButtonLook.Prominent, enabled: Boolean = true, height: Dp = 50.dp, style: TextStyle = Type.headline, tint: Color = colors.accent, busy: Boolean = false, onTap: () -> Unit) {
    val ink = when (look) { ButtonLook.Prominent -> Color.White; ButtonLook.Tinted -> tint; ButtonLook.Gray -> colors.label }
    val fill = when (look) { ButtonLook.Prominent -> tint; ButtonLook.Tinted -> tint.copy(alpha = 0.16f); ButtonLook.Gray -> colors.fill }
    Pressable({ Haptics.play(Haptic.Tap); onTap() }, modifier.height(height).clip(CapsuleShape).background(fill), enabled && !busy, scale = 0.97f, fade = 0.75f) {
        Row(Modifier.padding(horizontal = 18.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
            if (busy) Spinner(18.dp, ink) else symbol?.let { SymbolIcon(it, style.fontSize.value.dp * 0.95f, tint = ink) }
            Text(title, style, ink, lines = 1, shrink = 0.75f)
        }
    }
}

/** A field to write in. */
@Composable
fun Field(
    value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier, style: TextStyle = Type.body, secret: Boolean = false, lines: Int = 1,
    options: KeyboardOptions = KeyboardOptions.Default, onDone: (() -> Unit)? = null, align: TextAlign = TextAlign.Unspecified,
) = BasicTextField(
    value, onChange, modifier, textStyle = style.merge(color = colors.label, textAlign = align), singleLine = lines == 1, maxLines = lines, cursorBrush = SolidColor(colors.accent),
    // What is secret is not for the keyboard to learn and suggest.
    keyboardOptions = (if (secret) options.copy(keyboardType = KeyboardType.Password, autoCorrectEnabled = false) else options)
        .let { if (onDone != null && it.imeAction == ImeAction.Unspecified) it.copy(imeAction = ImeAction.Done) else it },
    keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }, onSearch = { onDone?.invoke() }, onGo = { onDone?.invoke() }),
    visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
    decorationBox = { field -> Box(contentAlignment = if (align == TextAlign.End) Alignment.CenterEnd else Alignment.CenterStart) { if (value.isEmpty()) Text(hint, style, colors.tertiary, lines = 1); field() } },
)

/** Grey blocks where something is on its way. */
@Composable
fun Skeleton(modifier: Modifier, radius: Dp = Metrics.rowRadius) {
    val by = if (LocalReduceMotion.current) null else rememberInfiniteTransition(label = "skeleton").animateFloat(1f, 0.45f, infiniteRepeatable(tween(900, easing = Motion.easeInOut), RepeatMode.Reverse), label = "pulse")
    val fill = colors.fill
    Box(modifier.graphicsLayer { alpha = by?.value ?: 1f }.clip(rounded(radius)).background(fill))
}

@Composable
fun SkeletonRow(art: Boolean = true) = Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    if (art) Skeleton(Modifier.size(44.dp))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Skeleton(Modifier.size(190.dp, 12.dp), 4.dp); Skeleton(Modifier.size(128.dp, 10.dp), 4.dp) }
}

/** Nothing here, and what to do about it. */
@Composable
fun EmptyState(symbol: String, title: String, message: String, modifier: Modifier = Modifier, button: String? = null, onTap: () -> Unit = {}) =
    Column(modifier.fillMaxWidth().padding(32.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
        if (symbol.startsWith("bch-")) Glyph(symbol, 42.dp, tint = colors.secondary) else SymbolIcon(symbol, 36.dp, tint = colors.secondary)
        Text(title, Type.title3.bold, align = TextAlign.Center)
        Text(message, Type.callout, colors.secondary, align = TextAlign.Center)
        if (button != null) CapsuleButton(button, Modifier.padding(top = 6.dp), look = ButtonLook.Tinted, height = 40.dp, style = Type.callout.semibold, onTap = onTap)
    }

/** The small E of a song with strong language. */
@Composable
fun ExplicitMark(color: Color = colors.secondary, size: Dp = 13.dp) = Spacer(Modifier.size(size).drawBehind {
    val s = this.size.width; val e = s * 0.13f; val x = s * 0.33f; val w = s * 0.36f
    val mark = androidx.compose.ui.graphics.Path().apply {
        fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd
        addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, s, s, androidx.compose.ui.geometry.CornerRadius(s * 0.22f)))
        // The E is cut out of the square.
        moveTo(x, s * 0.23f); lineTo(x + w, s * 0.23f); lineTo(x + w, s * 0.23f + e); lineTo(x + e, s * 0.23f + e); lineTo(x + e, s * 0.435f); lineTo(x + w * 0.9f, s * 0.435f); lineTo(x + w * 0.9f, s * 0.565f)
        lineTo(x + e, s * 0.565f); lineTo(x + e, s * 0.77f - e); lineTo(x + w, s * 0.77f - e); lineTo(x + w, s * 0.77f); lineTo(x, s * 0.77f); close()
    }
    drawPath(mark, color)
})

/** Two records, one into the other: AutoMix. */
@Composable
fun AutomixGlyph(size: Dp = 18.dp, tint: Color = LocalInk.current) = Spacer(Modifier.size(size).drawBehind {
    val s = this.size.width; val d = s * 0.76f; val hole = d * 0.26f; val o = s * 0.11f; val w = maxOf(minOf(1.2.dp.toPx(), s * 0.1f), s * 0.07f)
    val left = center - Offset(o, 0f); val right = center + Offset(o, 0f)
    drawCircle(tint, d / 2 - w / 2, left, style = androidx.compose.ui.graphics.drawscope.Stroke(w))
    drawCircle(tint, hole / 2 - w * 0.4f, left, style = androidx.compose.ui.graphics.drawscope.Stroke(w * 0.8f))
    val r = d / 2; val band = r - hole / 2
    drawCircle(tint, r - band / 2, right, style = androidx.compose.ui.graphics.drawscope.Stroke(band))
})
