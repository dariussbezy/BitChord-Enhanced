package com.bitchord.app.ui.root

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.bitchord.app.data.FeaturePlace
import com.bitchord.app.data.Haptic
import com.bitchord.app.data.Haptics
import com.bitchord.app.data.Look
import com.bitchord.app.data.PlayerFeature
import com.bitchord.app.data.PlayerSwitch
import com.bitchord.app.player.BestPart
import com.bitchord.app.player.Player
import com.bitchord.app.ui.kit.CapsuleShape
import com.bitchord.app.ui.kit.Cover
import com.bitchord.app.ui.kit.ExplicitMark
import com.bitchord.app.ui.kit.LocalBackdrop
import com.bitchord.app.ui.kit.LocalReduceMotion
import com.bitchord.app.ui.kit.LocalReduceTransparency
import com.bitchord.app.ui.kit.MenuBlock
import com.bitchord.app.ui.kit.MenuRow
import com.bitchord.app.ui.kit.Menus
import com.bitchord.app.ui.kit.Motion
import com.bitchord.app.ui.kit.PlayerButton
import com.bitchord.app.ui.kit.Pressable
import com.bitchord.app.ui.kit.SoftEdge
import com.bitchord.app.ui.kit.SymbolIcon
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.colors
import com.bitchord.app.ui.kit.glass
import com.bitchord.app.ui.kit.keyboardUp
import com.bitchord.app.ui.kit.medium
import com.bitchord.app.ui.kit.semibold
import com.bitchord.app.ui.kit.systemBottom
import com.bitchord.app.ui.kit.tr
import com.bitchord.app.ui.player.PlayPauseGlyph
import com.bitchord.app.ui.player.PlayerMove
import com.bitchord.app.ui.player.SkipGlyph
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private val tall = 62.dp
private val low = 48.dp
private val pillTall = 56.dp
/** The bars are read over whatever passes under them, so their glass is thicker than a button's. */
private val barBlur = 18.dp
private const val barBody = 0.62f

/** What the bars take of a page's foot. */
@Composable
fun barsFoot() = maxOf(systemBottom(), 12.dp) + tall + pillTall + 8.dp

/** How far from the foot of the screen a notice stands: above the small player, open or folded into the bar, or above the keyboard. */
@Composable
fun noticeFoot(): androidx.compose.ui.unit.Dp {
    val foot = maxOf(systemBottom(), 12.dp)
    return when {
        keyboardUp() -> com.bitchord.app.ui.kit.keyboard() + 8.dp
        Navigation.settings || com.bitchord.app.ui.kit.Sheets.open.isNotEmpty() -> systemBottom() + 8.dp
        Bars.small -> foot + low + 8.dp
        else -> foot + tall + 8.dp + pillTall + 8.dp
    }
}

/** The tabs in their glass, search in a circle of its own, and the small player over them; read on, and they fold into one row. */
@Composable
fun BoxScope.BottomBars() {
    if (keyboardUp()) return
    val still = LocalReduceMotion.current
    val fold by animateFloatAsState(if (Bars.small) 1f else 0f, if (still) Motion.easeInOut(0.15) else Motion.spring(0.42, 0.84), label = "bars")
    SoftEdge(false, colors.background, Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(maxOf(systemBottom(), 12.dp) + tall + 14.dp), dim = 0.6f)
    BoxWithConstraints(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = maxOf(systemBottom(), 12.dp)).padding(horizontal = 21.dp).height(tall + pillTall + 8.dp)) {
        val height = tall + (low - tall) * fold
        val open = maxWidth - tall - 8.dp
        val tabs = open + (low - open) * fold
        Box(Modifier.align(Alignment.BottomStart).size(tabs.coerceAtLeast(low), height)) { Tabs(fold) }
        val search = Navigation.tab == Tab.Search
        Pressable({ Haptics.play(Haptic.Tick); Bars.small = false; Navigation.choose(Tab.Search) }, Modifier.align(Alignment.BottomEnd).size(height).glass(CapsuleShape, blur = barBlur, body = barBody), scale = 1.12f, fade = 0.9f, label = tr("Search")) {
            SymbolIcon("magnifyingglass", 21.dp, tint = if (search) colors.accent else colors.label)
        }
        // The spring goes a little past both ends, and there is no such thing as a negative padding.
        val side = ((low + 8.dp) * fold).coerceAtLeast(0.dp)
        Box(Modifier.align(Alignment.BottomCenter).padding(horizontal = side).offset(y = -(height + 8.dp) * (1 - fold)).fillMaxWidth().height(pillTall + (low - pillTall) * fold)) { Pill(fold > 0.5f) }
    }
}

/** The bar's tabs. The light under the chosen one is a drop of glass: held, it lifts and can be carried to another. */
@Composable
private fun Tabs(fold: Float) {
    val tabs = Navigation.tabs
    val chosen = tabs.indexOf(Navigation.tab)
    val scope = rememberCoroutineScope()
    val at = remember { Animatable(chosen.coerceAtLeast(0).toFloat()) }
    val press = remember { Animatable(0f) }
    val pull = remember { Animatable(0f) }
    // How far the drop is lifted, without what its spring goes too far.
    fun lit() = press.value.coerceIn(0f, 1f)
    val shown by animateFloatAsState(if (chosen >= 0) 1f else 0f, Motion.easeInOut(0.2), label = "chosen")
    LaunchedEffect(chosen, tabs.size) { if (chosen >= 0) at.animateTo(chosen.toFloat(), Motion.spring(0.38, 0.8)) }
    if (fold > 0.6f) {
        val tab = Navigation.tab.takeIf { it != Tab.Search } ?: Tab.Home
        Pressable({ Haptics.play(Haptic.Tick); if (chosen >= 0) Bars.small = false else Navigation.choose(tab) }, Modifier.fillMaxSize().glass(CapsuleShape, blur = barBlur, body = barBody), scale = 1.12f, fade = 0.9f, label = tr(tab.word)) {
            SymbolIcon(tab.symbol, 20.dp, Modifier.graphicsLayer { alpha = ((fold - 0.6f) / 0.4f).coerceIn(0f, 1f) }, if (chosen >= 0) colors.accent else colors.label)
        }
        return
    }
    val page = LocalBackdrop.current
    val liquid = page != null && Build.VERSION.SDK_INT >= 33 && !LocalReduceTransparency.current
    val tinted = rememberLayerBackdrop()
    // The drop is glass while it is held or on its way. At rest it is a light on the bar, and costs nothing.
    val lifted by remember { derivedStateOf { press.value > 0.001f || press.isRunning || at.isRunning || pull.isRunning } }
    val drop = liquid && lifted
    val dark = colors.dark
    val count by rememberUpdatedState(tabs.size)
    var width by remember { mutableIntStateOf(1) }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1 - (fold / 0.6f).coerceIn(0f, 1f) }.onGloballyPositioned { width = it.size.width }.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val cell = (size.width - 8.dp.toPx()) / count
            fun index(x: Float) = ((x - 4.dp.toPx()) / cell - 0.5f).coerceIn(0f, count - 1f)
            val speed = VelocityTracker(); var moved = 0f; var x = down.position.x
            scope.launch { press.animateTo(1f, Motion.spring(0.3, 0.7)) }
            while (true) {
                val event = awaitPointerEvent(); val change = event.changes.firstOrNull { it.id == down.id } ?: break
                moved += abs(change.positionChange().x); x = change.position.x; speed.addPosition(change.uptimeMillis, change.position)
                if (moved > 6.dp.toPx()) { val to = index(x); scope.launch { at.animateTo(to, Motion.spring(0.18, 0.9)) }; scope.launch { pull.snapTo((speed.calculateVelocity().x / 8000f).coerceIn(-0.2f, 0.2f)) } }
                if (!change.pressed) { change.consume(); break }
                change.consume()
            }
            val to = index(x).roundToInt()
            scope.launch { press.animateTo(0f, Motion.spring(0.42, 0.72)) }; scope.launch { pull.animateTo(0f, Motion.spring(0.3, 0.6)) }; scope.launch { at.animateTo(to.toFloat(), Motion.spring(0.36, 0.76)) }
            Navigation.tabs.getOrNull(to)?.let { if (it != Navigation.tab) Haptics.play(Haptic.Tick); Navigation.choose(it) }
        }
    }) {
        Row(Modifier.fillMaxSize().glass(CapsuleShape, blur = barBlur, body = barBody).padding(4.dp)) { for (tab in tabs) Item(tab, tab == Navigation.tab && !drop, Modifier.weight(1f).semantics { role = Role.Tab; selected = tab == Navigation.tab; contentDescription = tr(tab.word) }) }
        if (drop) {
            // The same bar with its tabs in the accent colour, seen only through the drop.
            Row(Modifier.fillMaxSize().clearAndSetSemantics { }.graphicsLayer { alpha = 0f }.layerBackdrop(tinted).glass(CapsuleShape, blur = barBlur, shadow = false, body = barBody).padding(4.dp)) { for (tab in tabs) Item(tab, true, Modifier.weight(1f)) }
            Box(Modifier.padding(4.dp).fillMaxHeight().width(with(LocalDensity.current) { ((width - 8.dp.toPx()) / tabs.size).toDp() }).graphicsLayer { translationX = at.value * size.width; alpha = shown }.drawBackdrop(
                backdrop = rememberCombinedBackdrop(page!!, tinted), shape = { Capsule() },
                effects = { val p = press.value; if (p > 0.01f) lens(10.dp.toPx() * p, 14.dp.toPx() * p, chromaticAberration = true) },
                highlight = { Highlight.Default.copy(alpha = lit()) }, shadow = { Shadow(alpha = lit()) }, innerShadow = { InnerShadow(radius = 8.dp * lit(), alpha = lit()) },
                layerBlock = { val p = press.value; val s = 1 + 0.3f * p; scaleX = s / (1f - pull.value * 0.75f); scaleY = s * (1f - abs(pull.value) * 0.25f) },
                onDrawSurface = { drawRect(if (dark) Color(0xFF1A1A1C) else Color(0xFFFAFAFA), alpha = 0.0f); drawRect(if (dark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.08f), alpha = 1 - lit()) },
            ))
        } else Box(Modifier.padding(4.dp).fillMaxHeight().width(with(LocalDensity.current) { ((width - 8.dp.toPx()) / tabs.size).toDp() }).graphicsLayer { translationX = at.value * size.width; alpha = shown }.background(if (dark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.08f), CapsuleShape))
    }
}

@Composable
private fun Item(tab: Tab, on: Boolean, modifier: Modifier) = Column(modifier.fillMaxHeight(), Arrangement.spacedBy(1.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
    val ink = if (on) colors.accent else colors.label
    SymbolIcon(tab.symbol, 20.dp, tint = ink)
    Text(tr(tab.word), Type.size(10f, leading = 12f).medium, ink, lines = 1)
}

/** The small player. Up or tapped, it opens; sideways, it goes to the next song or back. */
@Composable
private fun Pill(inline: Boolean) {
    val song = Player.current
    val still = LocalReduceMotion.current
    val scope = rememberCoroutineScope()
    val lift = remember { Animatable(0f) }
    var skips by remember { mutableIntStateOf(0) }
    val place = remember { arrayOf(androidx.compose.ui.geometry.Rect.Zero) }
    val density = LocalDensity.current
    Box(Modifier.fillMaxSize().graphicsLayer { translationY = -lift.value; alpha = 1 - (PlayerMove.at.value * 8).coerceIn(0f, 1f) }.onGloballyPositioned { place[0] = it.boundsInRoot(); if (PlayerMove.at.value == 0f) PlayerMove.pill = place[0] }) {
        Row(
            Modifier.fillMaxSize().glass(CapsuleShape, blur = barBlur, body = barBody).drawWithContent {
                drawContent()
                if (Look.on(PlayerSwitch.MiniProgress) && Player.duration > 0) { val by = (Player.positionSecond / Player.duration).toFloat().coerceIn(0f, 1f); val r = size.height / 2; drawRect(Color.Gray.copy(alpha = 0.6f), Offset(r, size.height - 2.dp.toPx()), Size((size.width - 2 * r) * by, 2.dp.toPx())) }
            }.pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val held = viewConfiguration.longPressTimeoutMillis
                    val tracker = VelocityTracker(); var move = Offset.Zero; var upright: Boolean? = null; var kept = false; var ended = false
                    while (!ended) {
                        val event = if (upright == null) withTimeoutOrNullPointer(held) { awaitPointerEvent() } else awaitPointerEvent()
                        if (event == null) { kept = true; Menus.show(place[0]) { pillMenu() }; break }
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (change.isConsumed) return@awaitEachGesture
                        tracker.addPosition(change.uptimeMillis, change.position); move = change.position - down.position
                        if (upright == null && maxOf(abs(move.x), abs(move.y)) > 10.dp.toPx()) upright = abs(move.y) > abs(move.x)
                        if (upright == true) scope.launch { lift.snapTo((-move.y * 0.5f).coerceIn(0f, 72.dp.toPx())) }
                        if (upright != null) change.consume()
                        ended = !change.pressed
                    }
                    scope.launch { lift.animateTo(0f, Motion.spring(0.38, 0.86)) }
                    if (kept) return@awaitEachGesture
                    when (upright) {
                        null -> Navigation.openPlayer()
                        true -> if (-move.y * 0.5f > 36.dp.toPx() || -move.y > 10.dp.toPx() && tracker.calculateVelocity().y < -600) { Haptics.play(Haptic.Tap); Navigation.openPlayer() }
                        false -> if (abs(move.x) >= 72.dp.toPx()) { if (move.x < 0) { if (Player.canNext) { Haptics.play(Haptic.SkipNext); skips++; Player.next() } } else if (Player.canPrevious) { Haptics.play(Haptic.SkipPrevious); Player.previous() } }
                    }
                }
            }.semantics { contentDescription = listOfNotNull(song?.title ?: tr("Not Playing"), song?.artist).joinToString(", ") }.padding(start = if (inline) 9.dp else 12.dp, end = if (inline) 6.dp else 10.dp),
            Arrangement.spacedBy(if (inline) 8.dp else 10.dp), Alignment.CenterVertically,
        ) {
            val side = if (inline) 30.dp else 40.dp
            Box(Modifier.size(side).onGloballyPositioned { if (PlayerMove.at.value == 0f) PlayerMove.pillCover = it.boundsInRoot() }.graphicsLayer { alpha = if (PlayerMove.at.value > 0f) 0f else 1f }) {
                Cover(song?.thumbnailUrl, 40.dp, Modifier.fillMaxSize().border(0.5.dp, Color.White.copy(alpha = 0.1f), com.bitchord.app.ui.kit.rounded(8.dp)), 8.dp)
            }
            AnimatedContent(song?.id, Modifier.weight(1f), transitionSpec = { ContentTransform(fadeIn(Motion.smooth(0.36)), fadeOut(Motion.smooth(0.24)), sizeTransform = null) }, contentAlignment = Alignment.CenterStart, label = "song") { id ->
                val now = song?.takeIf { it.id == id }
                Column(Modifier.fillMaxWidth()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) { Text(now?.title ?: tr("Not Playing"), Type.callout.semibold, if (now == null) colors.secondary else colors.label, Modifier.weight(1f, false), lines = 1); if (now?.isExplicit == true) ExplicitMark(size = 12.dp) }
                    if (!inline) Text(now?.artist ?: tr("Music you start appears here"), Type.subheadline, colors.secondary, lines = 1)
                }
            }
            val button = if (inline) 34.dp else 40.dp
            PlayerButton({ Haptics.play(if (Player.isPlaying) Haptic.Pause else Haptic.Resume); Player.toggle() }, Modifier.size(button), song != null, button, tint = colors.label, label = tr(if (Player.isPlaying) "Pause" else "Play")) { PlayPauseGlyph(Player.isPlaying, Player.isBuffering, 20.dp, colors.label) }
            PlayerButton({ Haptics.play(Haptic.SkipNext); skips++; Player.next() }, Modifier.size(button).graphicsLayer { alpha = if (Player.canNext) 1f else 0.3f }, Player.canNext, button, tint = colors.label, label = tr("Next")) { SkipGlyph(true, 15.dp, skips, colors.label) }
            if (!inline && Look.place(PlayerFeature.ListenTogether) == FeaturePlace.Player) PlayerButton({ Haptics.play(Haptic.Tap); com.bitchord.app.ui.player.PartySheets.open() }, Modifier.size(40.dp), disc = 36.dp, tint = colors.label, label = tr("Listen Together")) { SymbolIcon("person.2", 16.dp) }
        }
    }
}

private suspend fun <T> androidx.compose.ui.input.pointer.AwaitPointerEventScope.withTimeoutOrNullPointer(millis: Long, block: suspend androidx.compose.ui.input.pointer.AwaitPointerEventScope.() -> T): T? =
    try { withTimeout(millis, block) } catch (_: PointerEventTimeoutCancellationException) { null }

private fun pillMenu(): List<MenuBlock> {
    val from = Player.playingIndex + 1
    val next = Player.queue.drop(from).take(4)
    return listOf(
        MenuBlock(if (next.isEmpty()) listOf(MenuRow(tr("Nothing Queued"), enabled = false)) else next.mapIndexed { i, entry -> MenuRow(if (entry.artist.isEmpty()) entry.title else "${entry.title} — ${entry.artist}") { Player.playAt(from + i) } } + MenuRow(tr("Clear Up Next"), destructive = true) { Player.clearUpcoming() }),
        MenuBlock(listOfNotNull(if (BestPart.offered) MenuRow(tr("Skip to Best Part"), "flame.fill") { BestPart.jump() } else null)),
        MenuBlock(listOf(
            MenuRow(tr("Queue"), "list.bullet") { Navigation.openPlayer("Queue") }, MenuRow(tr("Lyrics"), "quote.bubble") { Navigation.openPlayer("Lyrics") },
            MenuRow(tr("Open Player"), "arrow.up.left.and.arrow.down.right") { Navigation.openPlayer() },
        )),
    )
}
