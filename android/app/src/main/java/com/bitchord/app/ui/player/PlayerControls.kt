package com.bitchord.app.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bitchord.app.data.ButtonStyle
import com.bitchord.app.data.FeaturePlace
import com.bitchord.app.data.Haptic
import com.bitchord.app.data.Haptics
import com.bitchord.app.data.Look
import com.bitchord.app.data.PlayerFeature
import com.bitchord.app.data.PlayerSwitch
import com.bitchord.app.player.BestPart
import com.bitchord.app.player.Cast
import com.bitchord.app.player.PhoneVolume
import com.bitchord.app.player.Player
import com.bitchord.app.player.QualitySearch
import com.bitchord.app.player.QueueEntry
import com.bitchord.app.player.ResolvedSource
import com.bitchord.app.player.Route
import com.bitchord.app.ui.kit.AutomixGlyph
import com.bitchord.app.ui.kit.CapsuleShape
import com.bitchord.app.ui.kit.Glyph
import com.bitchord.app.ui.kit.LocalReduceMotion
import com.bitchord.app.ui.kit.Motion
import com.bitchord.app.ui.kit.PlayerButton
import com.bitchord.app.ui.kit.Pressable
import com.bitchord.app.ui.kit.Spinner
import com.bitchord.app.ui.kit.SymbolIcon
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.artworkGlass
import com.bitchord.app.ui.kit.colors
import com.bitchord.app.ui.kit.digits
import com.bitchord.app.ui.kit.medium
import com.bitchord.app.ui.kit.semibold
import com.bitchord.app.ui.kit.tap
import com.bitchord.app.ui.kit.tr
import com.bitchord.nativecore.PlaybackState
import com.music.bitchord.data.sources.StreamFormat
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos

/** Two heads that run one into the place of the other at each press. */
@Composable
fun SkipGlyph(forward: Boolean, side: Dp, presses: Int, tint: Color = Color.White) {
    val still = LocalReduceMotion.current
    val run by animateFloatAsState(presses.toFloat(), if (still) androidx.compose.animation.core.snap() else Motion.spring(0.42, 0.8), label = "skip")
    val step = side * 0.86f
    Box(Modifier.size(step * 2, side).graphicsLayer { scaleX = if (forward) 1f else -1f }, contentAlignment = Alignment.Center) {
        @Composable fun head(which: Int) = Glyph("play.fill", side, Modifier.graphicsLayer {
            val travel = run - kotlin.math.floor(run); val half = step.toPx() / 2; val s = size.width / 2
            when (which) {
                0 -> { scaleX = maxOf(travel, 0.001f); scaleY = scaleX; alpha = travel.coerceIn(0f, 1f); translationX = -half - s * (1 - travel) * 0f; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f) }
                1 -> translationX = -half + 2 * half * travel
                else -> { scaleX = maxOf(1 - travel, 0.001f); scaleY = scaleX; alpha = (1 - travel).coerceIn(0f, 1f); translationX = half; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(1f, 0.5f) }
            }
        }, tint)
        head(0); head(1); head(2)
    }
}

@Composable
fun PlayPauseGlyph(playing: Boolean, buffering: Boolean, size: Dp, tint: Color = Color.White) {
    val still = LocalReduceMotion.current
    val waits by animateFloatAsState(if (buffering) 1f else 0f, Motion.easeInOut(0.22, if (buffering) 0.3 else 0.0), label = "waits")
    val on by animateFloatAsState(if (playing) 1f else 0f, Motion.snappy(0.26), label = "playing")
    Box(contentAlignment = Alignment.Center) {
        Box(Modifier.graphicsLayer { val s = if (still) 1f else 1 - 0.4f * waits; scaleX = s; scaleY = s; alpha = 1 - waits }, contentAlignment = Alignment.Center) {
            SymbolIcon("play.fill", size, Modifier.graphicsLayer { alpha = 1 - on; val s = if (still) 1f else 1 - 0.5f * on; scaleX = s; scaleY = s }, tint)
            SymbolIcon("pause.fill", size, Modifier.graphicsLayer { alpha = on; val s = if (still) 1f else 0.5f + 0.5f * on; scaleX = s; scaleY = s }, tint)
        }
        if (waits > 0.01f) Spinner(if (size > 30.dp) 28.dp else 18.dp, tint, Modifier.graphicsLayer { alpha = waits })
    }
}

/** The light that goes through the bar with the beat while two songs are one. */
class MixPulse {
    var phase = 0f; var alpha by mutableFloatStateOf(1f); var locked = false
}

@Composable
fun rememberMixPulse(): MixPulse {
    val pulse = remember { MixPulse() }
    val still = LocalReduceMotion.current
    val on = Player.mixing && Player.isPlaying && !still
    LaunchedEffect(on) {
        if (!on) { pulse.alpha = 1f; pulse.locked = false; return@LaunchedEffect }
        var last = 0L; var depth = 0f; var asked = 0L
        var beat = Player.mixState()
        while (true) withFrameNanos { now ->
            val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(0.1f)
            if (last != 0L && now - last < 15_000_000) return@withFrameNanos
            last = now; depth = (depth + dt / 0.9f).coerceAtMost(1f)
            if (now - asked > 125_000_000) { asked = now; beat = Player.mixState() }
            val seconds = beat?.beatSeconds?.toFloat() ?: 0f
            if (seconds > 0) {
                pulse.phase += dt / seconds
                val anchor = ((beat!!.sinceBeat.toFloat() + (now - asked) / 1e9f) / seconds).let { it - kotlin.math.floor(it) }
                val off = ((anchor - pulse.phase) + 1.5f) % 1f - 0.5f
                pulse.phase += if (pulse.locked) off * 0.06f else off
                pulse.locked = true
            } else pulse.phase += dt / 1.8f
            pulse.phase -= kotlin.math.floor(pulse.phase)
            val c = 0.5f + 0.5f * cos(2 * PI * pulse.phase).toFloat(); val level = c * c
            pulse.alpha = 1 - (1 - (0.1f + 0.9f * level)) * depth
        }
    }
    return pulse
}

fun clockTime(seconds: Double): String {
    val total = if (seconds.isFinite() && seconds > 0) Math.round(seconds).toInt() else 0
    return if (total >= 3600) "%d:%02d:%02d".format(total / 3600, total / 60 % 60, total % 60) else "%d:%02d".format(total / 60, total % 60)
}

/** A bar one pulls from anywhere on it; it thickens under the finger. */
@Composable
internal fun PullBar(value: () -> Float, onHeld: (Float?) -> Unit, onDone: (Float) -> Unit, modifier: Modifier = Modifier, height: Dp, anywhere: Boolean, draw: androidx.compose.ui.graphics.drawscope.DrawScope.(Float, Float) -> Unit) {
    var held by remember { mutableStateOf<Float?>(null) }
    val now by rememberUpdatedState(value); val tell by rememberUpdatedState(onHeld); val done by rememberUpdatedState(onDone)
    val thick by animateDpAsState(if (held != null) 12.dp else 7.dp, Motion.spring(0.35, 0.65), label = "bar")
    Box(modifier.fillMaxWidth().height(height).pointerInput(anywhere) {
        awaitEachGesture {
            val down = awaitFirstDown(); down.consume()
            var at = if (anywhere) now() else (down.position.x / size.width).coerceIn(0f, 1f)
            var moved = 0f
            held = at; tell(at)
            horizontalDrag(down.id) { val by = it.positionChange().x; moved += abs(by); at = (at + by / size.width).coerceIn(0f, 1f); held = at; tell(at); it.consume() }
            if (moved > 2.dp.toPx() || !anywhere) done(at)
            held = null; tell(null)
        }
    }.drawBehind { draw(held ?: now(), thick.toPx()) })
}

@Composable
fun Scrubber(modifier: Modifier = Modifier, quality: Boolean, onHold: (Boolean) -> Unit = {}, onMixing: () -> Unit = {}) {
    val still = LocalReduceMotion.current
    var held by remember { mutableStateOf<Float?>(null) }
    val duration = Player.duration
    val grab by animateFloatAsState(if (held != null) 1f else 0f, Motion.spring(0.34, 0.72), label = "grab")
    val pulse = rememberMixPulse()
    val window = Player.transitionWindow
    var lastWindow by remember { mutableStateOf(window) }
    if (window != null) lastWindow = window
    val marker by animateFloatAsState(if (window != null && held == null) 1f else 0f, Motion.easeInOut(0.5), label = "marker")
    val cover by animateFloatAsState(if (Player.mixing && held == null) 1f else 0f, androidx.compose.animation.core.tween(700, easing = androidx.compose.animation.core.FastOutSlowInEasing), label = "cover")
    val best = BestPart.ms?.takeIf { duration > 0 }?.let { (it / 1000.0 / duration).toFloat() }
    Column(modifier.graphicsLayer { if (!still) { scaleX = 1 + 0.035f * grab; scaleY = scaleX } }, Arrangement.spacedBy(4.dp)) {
        PullBar({ if (duration > 0) (Player.positionSecond / duration).toFloat().coerceIn(0f, 1f) else 0f }, { held = it; onHold(it != null) }, { Player.seek(it * duration) }, height = 34.dp, anywhere = Look.on(PlayerSwitch.DragAnywhere)) { at, thick ->
            val y = (size.height - thick) / 2; val round = CornerRadius(thick / 2)
            drawRoundRect(Color.White.copy(alpha = 0.26f), Offset(0f, y), Size(size.width, thick), round)
            lastWindow?.takeIf { marker > 0 }?.let { mark ->
                val a = size.width * mark.start.toFloat(); val b = size.width * mark.end.toFloat(); val f = ((b - a) * 0.4f).coerceIn(6.dp.toPx(), 40.dp.toPx()).coerceAtMost((b - a) / 2) / (b - a)
                val stops = (0..6).map { val t = it / 6f; f * t to Color.White.copy(alpha = 0.5f * marker * t * t * (3 - 2 * t)) } + (6 downTo 0).map { val t = it / 6f; 1 - f * t to Color.White.copy(alpha = 0.5f * marker * t * t * (3 - 2 * t)) }
                drawRoundRect(Brush.horizontalGradient(*stops.toTypedArray(), startX = a, endX = b), Offset(a, y), Size(b - a, thick), round)
            }
            if (best != null && held == null) drawRoundRect(Color.White.copy(alpha = 0.75f), Offset((size.width * best - 1.5.dp.toPx()).coerceIn(0f, size.width), y - 2.dp.toPx()), Size(3.dp.toPx(), thick + 4.dp.toPx()), CornerRadius(1.5.dp.toPx()))
            val filled = size.width * (at + (1 - at) * cover)
            if (filled > 0) drawRoundRect(Color.White.copy(alpha = 0.92f * (if (held != null) 1f else pulse.alpha)), Offset(0f, y), Size(filled.coerceIn(thick, size.width), thick), round)
        }
        val ink = Color.White.copy(alpha = 0.55f + 0.45f * grab)
        val style = Type.caption.semibold.digits
        Box(Modifier.fillMaxWidth().height(20.dp).offset(y = if (still) 0.dp else 3.dp * grab)) {
            val at = held?.let { it * duration } ?: Player.positionSecond
            Text(clockTime(at), style, ink, Modifier.align(Alignment.CenterStart).tap(false) {})
            Text(if (duration <= 0) "—" else if (com.bitchord.app.data.Prefs.bool("show_total_duration")) clockTime(duration) else "-" + clockTime((duration - at).coerceAtLeast(0.0)), style, ink, Modifier.align(Alignment.CenterEnd))
            val mixing = cover > 0.02f
            if (quality && !mixing) quality()?.let { badge -> Pressable({ PlayerSheets.pipeline() }, Modifier.align(Alignment.Center), scale = 0.94f, fade = 0.8f) { QualityMark(badge, Look.style) } }
            if (mixing) Text(tr("Mixing"), Type.size(12.5f).medium, Color.White.copy(alpha = 0.85f), Modifier.align(Alignment.Center).graphicsLayer { alpha = cover * (0.5f + 0.5f * pulse.alpha) }.tap(onTap = onMixing))
        }
    }
}

@Composable
fun VolumeRow(modifier: Modifier = Modifier) {
    val still = LocalReduceMotion.current
    var held by remember { mutableStateOf(false) }
    val grab by animateFloatAsState(if (held) 1f else 0f, Motion.spring(0.34, 0.72), label = "volume")
    val phone = Look.on(PlayerSwitch.PhoneVolume)
    val ink = Color.White.copy(alpha = 0.6f + 0.4f * grab)
    Row(modifier.fillMaxWidth().graphicsLayer { if (!still) { scaleX = 1 + 0.035f * grab; scaleY = scaleX } }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Glyph("speaker.fill", 20.dp, 14.dp, tint = ink)
        PullBar({ if (Cast.casting) Cast.volume else if (phone) PhoneVolume.level else Player.volume }, { held = it != null; if (it != null) { if (Cast.casting) Cast.changeVolume(it) else if (phone) PhoneVolume.set(it) else Player.changeVolume(it) } }, {}, Modifier.weight(1f), 30.dp, true) { at, thick ->
            val y = (size.height - thick) / 2; val round = CornerRadius(thick / 2)
            drawRoundRect(Color.White.copy(alpha = 0.26f), Offset(0f, y), Size(size.width, thick), round)
            clipPill(y, thick) { drawRect(Color.White.copy(alpha = 0.72f + 0.28f * grab), Offset(0f, y), Size(size.width * at, thick)) }
        }
        Glyph("speaker.wave.3.fill", 20.dp, 14.dp, tint = ink)
    }
}

private inline fun androidx.compose.ui.graphics.drawscope.DrawScope.clipPill(y: Float, h: Float, draw: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit) {
    val path = androidx.compose.ui.graphics.Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, y, size.width, y + h, CornerRadius(h / 2))) }
    drawContext.canvas.save(); drawContext.canvas.clipPath(path); draw(); drawContext.canvas.restore()
}

@Composable
fun Transport() {
    var back by remember { mutableIntStateOf(0) }; var forth by remember { mutableIntStateOf(0) }
    val classic = Look.on(PlayerSwitch.OriginalKeys)
    val canBack by animateFloatAsState(if (Player.canPrevious) 1f else 0.35f, Motion.easeOut(0.2), label = "back")
    val canNext by animateFloatAsState(if (Player.canNext) 1f else 0.35f, Motion.easeOut(0.2), label = "next")
    Row(Modifier.fillMaxWidth(), Arrangement.Center, Alignment.CenterVertically) {
        Box(Modifier.weight(1f, false).widthIn(max = 112.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
            PlayerButton({ Haptics.play(Haptic.SkipPrevious); back++; Player.previous() }, Modifier.size(76.dp).graphicsLayer { alpha = canBack }, Player.canPrevious, 76.dp, label = tr("Previous")) {
                if (classic) Glyph("bch-previous", 53.dp, Modifier.graphicsLayer { scaleY = 0.85f }, Color.White) else SkipGlyph(false, 30.dp, back)
            }
        }
        Box(Modifier.weight(1f, false).widthIn(max = 112.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
            PlayerButton({ Haptics.play(if (Player.isPlaying) Haptic.Pause else Haptic.Resume); Player.toggle() }, Modifier.size(80.dp), Player.current != null, 84.dp, label = tr(if (Player.isPlaying) "Pause" else "Play")) {
                if (classic && !Player.isBuffering) Glyph(if (Player.isPlaying) "bch-transport-pause" else "bch-transport-play", 74.dp, tint = Color.White) else PlayPauseGlyph(Player.isPlaying, Player.isBuffering, 44.dp)
            }
        }
        Box(Modifier.weight(1f, false).widthIn(max = 112.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
            PlayerButton({ Haptics.play(Haptic.SkipNext); forth++; Player.next() }, Modifier.size(76.dp).graphicsLayer { alpha = canNext }, Player.canNext, 76.dp, label = tr("Next")) {
                if (classic) Glyph("bch-next", 53.dp, Modifier.graphicsLayer { scaleY = 0.85f }, Color.White) else SkipGlyph(true, 30.dp, forth)
            }
        }
    }
}

/** The round glass buttons beside the title. */
@Composable
fun GlassCircle(symbol: String, label: String, selected: Boolean = false, onTap: () -> Unit) {
    val bounce = remember { Animatable(1f) }
    val still = LocalReduceMotion.current
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(selected) { if (first) first = false else if (!still) { bounce.animateTo(1.25f, Motion.easeOut(0.12)); bounce.animateTo(1f, Motion.spring(0.4, 0.5)) } }
    val fill by animateFloatAsState(if (selected) 0.34f else 0f, Motion.easeInOut(0.22), label = "chosen")
    Pressable(onTap, Modifier.size(34.dp), scale = 1.1f, fade = 0.85f, label = label) {
        Box(Modifier.matchParentSize().artworkGlass(CapsuleShape, Color.White.copy(alpha = fill), backdrop = false))
        SymbolIcon(symbol, 15.dp, Modifier.graphicsLayer { scaleX = bounce.value; scaleY = bounce.value }, Color.White)
    }
}

// ---- What the sound is -----------------------------------------------------

class QualityBadge(val title: String, val symbol: String, val premium: Boolean = false, val searching: Boolean = false, val upgraded: Boolean = false)

fun quality(): QualityBadge? {
    val song = Player.current ?: return null
    val searching = QualitySearch.searching == song.id; val upgraded = QualitySearch.upgraded == song.id
    val stats = if (Player.loadedId == song.id) Player.nerd else null
    val codec = stats?.codec.orEmpty()
    val lossless = codec.isNotEmpty() && StreamFormat(codec).isLossless == true
    return when {
        codec == "EAC3-JOC" -> QualityBadge("Dolby Atmos", "waveform", true)
        codec == "EAC3" || codec == "AC3" || codec == "AC4" -> QualityBadge("Dolby Audio", "waveform", true)
        lossless -> QualityBadge(tr(if ((stats?.bitDepth?.toInt() ?: 0) > 16 || (stats?.sampleRate?.toInt() ?: 0) > 48_000) "Hi-Res Lossless" else "Lossless"), "waveform", true, upgraded = upgraded)
        (stats?.kbps?.toInt() ?: 0) >= 256 -> QualityBadge(tr("High quality"), "headphones", searching = searching, upgraded = upgraded)
        codec.isEmpty() && searching -> QualityBadge(tr("Upgrading Quality"), "waveform", searching = true)
        else -> listOf(sourceName(song), codec).filter { !it.isNullOrEmpty() }.joinToString(" · ").takeIf { it.isNotEmpty() }?.let { QualityBadge(it, "headphones", searching = searching, upgraded = upgraded) }
    }
}

fun sourceName(song: QueueEntry): String? = when (Player.origins[song.id]?.origin) {
    ResolvedSource.Origin.Local -> tr("On Device")
    ResolvedSource.Origin.Substitute -> tr("Your sources")
    ResolvedSource.Origin.YouTube, ResolvedSource.Origin.Cache -> "YouTube"
    else -> if (song.isLocal) tr("On Device") else if (song.source.startsWith("yt:")) "YouTube" else null
}

fun originCaption(): String? {
    val song = Player.current ?: return null
    val from = Player.context?.takeIf { it.isNotEmpty() } ?: if (song.isLocal) return tr("Playing from Local files") else sourceName(song) ?: return null
    return tr("Playing from %@", from)
}

@Composable
fun QualityMark(badge: QualityBadge, style: ButtonStyle) {
    val capsule = style == ButtonStyle.Glass || style == ButtonStyle.Bubbles
    val size = if (capsule) 10.5f else if (style == ButtonStyle.Minimal) 11.5f else 12.5f
    val ink = Color.White.copy(alpha = if (capsule) (if (badge.premium) 0.95f else 0.72f) else if (badge.premium) 0.8f else 0.5f)
    Row(if (capsule) Modifier.height(20.dp).background(Color.White.copy(alpha = if (badge.premium) 0.2f else 0.12f), CapsuleShape).padding(horizontal = 8.dp) else Modifier, Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        SymbolIcon(if (badge.upgraded) "checkmark.circle.fill" else if (badge.searching) "arrow.up.circle" else badge.symbol, size.dp, tint = ink)
        Text(badge.title, Type.size(size).semibold, ink, Modifier.widthIn(max = 190.dp), lines = 1)
    }
}

// ---- The bar of tools between the lyrics and the queue ---------------------

class PlayerTool(
    val id: String, val symbol: String, val label: String, val on: Boolean? = null, val busy: Boolean = false, val enabled: Boolean = true,
    val choices: List<com.bitchord.app.ui.kit.MenuBlock>? = null, val extra: List<com.bitchord.app.ui.kit.MenuBlock>? = null, val act: () -> Unit = {},
)

private fun slot(style: ButtonStyle) = when (style) { ButtonStyle.Bubbles -> 40.dp; ButtonStyle.Original -> 52.dp; else -> 44.dp }
private fun gap(style: ButtonStyle) = when (style) { ButtonStyle.Bubbles -> 8.dp; ButtonStyle.Original -> 1.dp; else -> 0.dp }
fun toolBarWidth(count: Int, style: ButtonStyle): Dp = if (count == 0) 0.dp else slot(style) * count + gap(style) * (count - 1) + if (style == ButtonStyle.Glass) 8.dp else 0.dp

@Composable
fun ToolBar(tools: List<PlayerTool>, style: ButtonStyle, modifier: Modifier = Modifier) {
    val shell = when (style) {
        ButtonStyle.Glass -> Modifier.artworkGlass(backdrop = false)
        ButtonStyle.Original -> Modifier.clip(CapsuleShape).background(Color.White.copy(alpha = 0.12f))
        else -> Modifier
    }
    val scroll = rememberScrollState()
    Row(modifier.widthIn(max = toolBarWidth(tools.size, style)).height(44.dp).then(shell).horizontalScroll(scroll).padding(horizontal = if (style == ButtonStyle.Glass) 4.dp else 0.dp), Arrangement.spacedBy(gap(style)), Alignment.CenterVertically) {
        for (tool in tools) ToolButton(tool, style, Modifier.size(slot(style), 44.dp))
    }
}

@Composable
private fun ToolButton(tool: PlayerTool, style: ButtonStyle, modifier: Modifier) {
    val on = tool.on == true
    val lit by animateFloatAsState(if (on) 1f else 0f, Motion.spring(0.34, 0.72), label = "tool")
    val ink = when (style) {
        ButtonStyle.Glass, ButtonStyle.Bubbles -> if (on) Color.Black.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.9f)
        ButtonStyle.Minimal -> Color.White.copy(alpha = if (on) 1f else 0.68f)
        ButtonStyle.Original -> if (on) colors.accent else Color.White.copy(alpha = 0.75f)
    }
    val place = remember { arrayOf(Rect.Zero) }
    Pressable(
        { if (tool.choices != null) com.bitchord.app.ui.kit.Menus.show(place[0], true) { tool.choices } else { Haptics.play(if (tool.on == null) Haptic.Tap else if (on) Haptic.ToggleOff else Haptic.ToggleOn); tool.act() } },
        modifier.then(Modifier.onPlaced(place)), tool.enabled, scale = 0.88f, fade = 0.9f, label = tool.label,
    ) {
        when (style) {
            ButtonStyle.Glass -> Box(Modifier.size(36.dp).graphicsLayer { val s = 0.55f + 0.45f * lit; scaleX = s; scaleY = s; alpha = lit.coerceIn(0f, 1f) }.background(Color.White.copy(alpha = 0.9f), CapsuleShape))
            ButtonStyle.Bubbles -> Box(Modifier.size(40.dp).artworkGlass(CapsuleShape, Color.White.copy(alpha = 0.88f * lit.coerceIn(0f, 1f)), backdrop = false))
            ButtonStyle.Minimal -> Box(Modifier.offset(y = 17.dp).size(4.dp).graphicsLayer { scaleX = lit; scaleY = lit }.background(Color.White, CapsuleShape))
            ButtonStyle.Original -> Box(Modifier.matchParentSize().background(Color.White.copy(alpha = 0.14f * lit.coerceIn(0f, 1f))))
        }
        if (tool.id == PlayerFeature.Automix.key) AutomixGlyph(if (style == ButtonStyle.Original) 20.dp else 19.dp, ink)
        else SymbolIcon(tool.symbol, if (style == ButtonStyle.Original) 21.dp else if (style == ButtonStyle.Minimal) 19.dp else 16.dp, Modifier.graphicsLayer { alpha = if (tool.busy) 0.35f else 1f }, ink)
        if (tool.busy) Spinner(24.dp, ink)
    }
}

/** Keeps where something stands in the window. */
fun Modifier.onPlaced(into: Array<Rect>): Modifier = onGloballyPositioned { into[0] = it.boundsInRoot() }

/** The lyrics and the queue button: lit, it is a white disc with the drawing cut out. */
@Composable
fun PaneButton(glyph: String, selected: Boolean, label: String, onTap: () -> Unit) {
    val still = LocalReduceMotion.current
    val on by animateFloatAsState(if (selected) 1f else 0f, Motion.spring(0.36, 0.74), label = "pane")
    PlayerButton(onTap, Modifier.size(44.dp), label = label) {
        Glyph(glyph, 24.dp, Modifier.graphicsLayer { alpha = 1 - on.coerceIn(0f, 1f) }, Color.White.copy(alpha = 0.72f))
        Box(Modifier.size(38.dp).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen; alpha = on.coerceIn(0f, 1f); val s = if (still) 1f else 0.6f + 0.4f * on; scaleX = s; scaleY = s }.background(Color.White.copy(alpha = 0.88f), CapsuleShape), contentAlignment = Alignment.Center) {
            Glyph(glyph, 24.dp, Modifier.graphicsLayer { blendMode = BlendMode.DstOut }, Color.Black)
        }
    }
}

@Composable
fun BestPartPill(modifier: Modifier = Modifier) = AnimatedVisibility(BestPart.offered, modifier, enter = fadeIn() + scaleIn(Motion.spring(0.35, 0.8), 0.9f), exit = fadeOut() + scaleOut(targetScale = 0.9f)) {
    Pressable({ Haptics.play(Haptic.Tap); BestPart.jump() }, Modifier.artworkGlass(backdrop = false), scale = 0.96f, fade = 0.85f) { Text(tr("Best Part"), Type.footnote.semibold, Color.White, Modifier.padding(horizontal = 14.dp, vertical = 7.dp)) }
}

/** Text that crawls when it is too long for its place, with a rest at its beginning. */
@Composable
fun Marquee(text: String, style: androidx.compose.ui.text.TextStyle, color: Color, modifier: Modifier = Modifier, delayMillis: Int = 2_000) {
    val measurer = androidx.compose.ui.text.rememberTextMeasurer(4)
    val set = remember(text, style) { measurer.measure(text, style, softWrap = false, maxLines = 1) }
    val still = LocalReduceMotion.current
    var room by remember { mutableIntStateOf(0) }
    val slide = remember(text) { Animatable(0f) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val long = room > 0 && set.size.width > room + 1
    val gap = with(density) { 48.dp.toPx() }
    LaunchedEffect(text, long, still) {
        slide.snapTo(0f)
        if (!long || still) return@LaunchedEffect
        kotlinx.coroutines.delay(delayMillis.toLong())
        while (true) {
            val way = set.size.width + gap
            slide.animateTo(way, androidx.compose.animation.core.tween((way / with(density) { 26.dp.toPx() } * 1000).toInt(), easing = androidx.compose.animation.core.LinearEasing))
            slide.snapTo(0f)
            kotlinx.coroutines.delay(5_000)
        }
    }
    Spacer(modifier.fillMaxWidth().height(with(density) { set.size.height.toDp() }).onSizeChanged { room = it.width }
        .then(if (long) Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen } else Modifier)
        .drawWithContent {
            val x = -slide.value
            val under = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = 0.35f), Offset(0f, 1.dp.toPx()), 4.dp.toPx())
            drawContext.canvas.save(); drawContext.canvas.clipRect(0f, -8.dp.toPx(), size.width, size.height + 8.dp.toPx())
            drawText(set, color, Offset(x, 0f), shadow = under)
            if (long && slide.value > 0) drawText(set, color, Offset(x + set.size.width + gap, 0f), shadow = under)
            drawContext.canvas.restore()
            if (long) {
                val f = 20.dp.toPx()
                drawRect(Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), size.width - f, size.width), Offset(size.width - f, -8.dp.toPx()), Size(f, size.height + 16.dp.toPx()), blendMode = BlendMode.DstIn)
                if (slide.value > 1) drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), 0f, f), Offset(0f, -8.dp.toPx()), Size(f, size.height + 16.dp.toPx()), blendMode = BlendMode.DstIn)
            }
        })
}
