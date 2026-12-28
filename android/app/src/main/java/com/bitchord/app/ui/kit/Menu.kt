package com.bitchord.app.ui.kit

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.bitchord.app.data.Haptic
import com.bitchord.app.data.Haptics

/** One line of a menu. [on] gives it a check mark; [choices] opens a menu of its own. */
class MenuRow(
    val title: String, val symbol: String? = null, val on: Boolean? = null, val enabled: Boolean = true, val destructive: Boolean = false,
    val choices: List<MenuBlock>? = null, val keeps: Boolean = false, val act: () -> Unit = {},
)
/** Lines between two dividers; [side] puts them next to each other, as symbols only. */
class MenuBlock(val rows: List<MenuRow>, val title: String? = null, val side: Boolean = false)

object Menus {
    class Open(val anchor: Rect, val dark: Boolean?, val blocks: () -> List<MenuBlock>)
    var open by mutableStateOf<Open?>(null)
    fun show(anchor: Rect, dark: Boolean? = null, blocks: () -> List<MenuBlock>) {
        if (blocks().all { it.rows.isEmpty() }) return
        Haptics.play(Haptic.Tap)
        open = Open(anchor, dark, blocks)
    }
}

/** A button that opens a menu where it stands. */
@Composable
fun MenuButton(blocks: () -> List<MenuBlock>, modifier: Modifier = Modifier, enabled: Boolean = true, dark: Boolean? = null, label: String? = null, content: @Composable BoxScope.() -> Unit) {
    val place = remember { arrayOf(Rect.Zero) }
    Pressable({ Menus.show(place[0], dark, blocks) }, modifier.onGloballyPositioned { place[0] = it.boundsInRoot() }, enabled, scale = 0.92f, fade = 0.7f, label = label, content = content)
}

/** `.contextMenu`: held down, it opens [blocks]; tapped, it does [onTap]. */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.held(blocks: () -> List<MenuBlock>, dark: Boolean? = null, enabled: Boolean = true, onTap: () -> Unit): Modifier = composed {
    val place = remember { arrayOf(Rect.Zero) }
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    onGloballyPositioned { place[0] = it.boundsInRoot() }
        .graphicsLayer { alpha = if (pressed) 0.6f else 1f }
        .combinedClickable(source, null, enabled, onLongClick = { Menus.show(place[0], dark, blocks) }, hapticFeedbackEnabled = false, onClick = onTap)
}

@Composable
fun MenuHost() {
    var shown by remember { mutableStateOf<Menus.Open?>(null) }
    val open = Menus.open
    val grow = remember { Animatable(0f) }
    LaunchedEffect(open) {
        if (open != null) { shown = open; grow.snapTo(0f); grow.animateTo(1f, Motion.spring(0.36, 0.78)) }
        else if (shown != null) { grow.animateTo(0f, Motion.easeOut(0.18)); shown = null }
    }
    val menu = shown ?: return
    BackHandler(open != null) { Menus.open = null }
    val still = LocalReduceMotion.current
    val edge = with(LocalDensity.current) { 12.dp.roundToPx() }
    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { Menus.open = null } })
    ColorScheme(menu.dark ?: colors.dark) {
        val top = systemTop(); val foot = systemBottom()
        val insets = with(LocalDensity.current) { top.roundToPx() to foot.roundToPx() }
        Layout({ Panel(menu.blocks) }, Modifier.fillMaxSize()) { items, room ->
            val anchor = menu.anchor
            val low = insets.first + edge / 2; val high = room.maxHeight - insets.second - edge / 2
            val below = high - anchor.bottom - edge / 2; val above = anchor.top - low - edge / 2
            val down = below >= above || below > 420.dp.toPx()
            val most = (if (down) below else above).toInt().coerceAtLeast(200.dp.roundToPx())
            val item = items[0].measure(Constraints(maxWidth = room.maxWidth - 2 * edge, maxHeight = most.coerceAtMost((room.maxHeight * 0.72f).toInt())))
            val left = if (anchor.center.x > room.maxWidth / 2) anchor.right - item.width else anchor.left
            val x = left.toInt().coerceIn(edge, maxOf(edge, room.maxWidth - edge - item.width))
            val y = (if (down) anchor.bottom + edge / 2 else anchor.top - edge / 2 - item.height).toInt().coerceIn(low, maxOf(low, high - item.height))
            layout(room.maxWidth, room.maxHeight) {
                item.placeWithLayer(x, y) {
                    val by = grow.value
                    transformOrigin = TransformOrigin(((anchor.center.x - x) / item.width).coerceIn(0f, 1f), if (down) 0f else 1f)
                    if (!still) { val s = 0.25f + 0.75f * by; scaleX = s; scaleY = s }
                    alpha = (by * 2f).coerceIn(0f, 1f)
                }
            }
        }
    }
}

@Composable
private fun Panel(blocks: () -> List<MenuBlock>) {
    // A row's own choices take the place of the menu, with a way back on top.
    var inside by remember { mutableStateOf<String?>(null) }
    Box(Modifier.width(254.dp).glass(rounded(26.dp), blur = 22.dp, lens = 14.dp).clip(rounded(26.dp)).pointerInput(Unit) { detectTapGestures { } }) {
        AnimatedContent(inside, transitionSpec = {
            val deeper = targetState != null
            (slideInHorizontally(Motion.smooth(0.32)) { if (deeper) it / 3 else -it / 3 } + fadeIn(Motion.easeOut(0.2))) togetherWith
                (slideOutHorizontally(Motion.smooth(0.32)) { if (deeper) -it / 3 else it / 3 } + fadeOut(Motion.easeOut(0.15))) using SizeTransform(true) { _, _ -> Motion.smooth(0.32) }
        }, label = "menu") { name ->
            val all = blocks()
            val chosen = name?.let { all.flatMap { it.rows }.firstOrNull { row -> row.title == it } }
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                if (chosen != null) { Line(MenuRow(chosen.title, "chevron.backward", keeps = true) { inside = null }); Divider(); chosen.choices.orEmpty().forEachIndexed { i, block -> if (i > 0) Divider(); Block(block) { inside = it } } }
                else all.filter { it.rows.isNotEmpty() }.forEachIndexed { i, block -> if (i > 0) Divider(); Block(block) { inside = it } }
            }
        }
    }
}

@Composable
private fun Block(block: MenuBlock, into: (String) -> Unit) {
    block.title?.let { Text(it, Type.footnote.semibold, colors.secondary, Modifier.padding(start = 20.dp, end = 16.dp, top = 6.dp, bottom = 4.dp), lines = 1) }
    if (block.side) Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 8.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
        for (row in block.rows) Pressable({ Menus.open = null; Haptics.play(Haptic.Tap); row.act() }, Modifier.weight(1f).height(44.dp), row.enabled, label = row.title) { SymbolIcon(row.symbol ?: "circle", 18.dp) }
    } else for (row in block.rows) Line(row, into)
}

@Composable
private fun Line(row: MenuRow, into: (String) -> Unit = {}) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val ink = if (row.destructive) colors.red else colors.label
    @OptIn(ExperimentalFoundationApi::class)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp).clip(rounded(18.dp)).background(if (pressed) colors.fill else Color.Transparent)
            .combinedClickable(source, null, row.enabled) {
                if (row.choices != null) { Haptics.play(Haptic.Tick); into(row.title) }
                else { if (!row.keeps) { Menus.open = null; Haptics.play(Haptic.Tap) }; row.act() }
            }
            .graphicsLayer { alpha = if (row.enabled) 1f else 0.35f }.heightIn(min = 44.dp).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(26.dp), contentAlignment = Alignment.Center) { if (row.on == true && row.symbol == null) SymbolIcon("checkmark", 14.dp, tint = ink) else row.symbol?.let { SymbolIcon(it, 16.dp, tint = ink) } }
        Spacer(Modifier.width(10.dp))
        Text(row.title, Type.body, ink, Modifier.weight(1f), lines = 2)
        if (row.on == true && row.symbol != null) SymbolIcon("checkmark", 13.dp, tint = ink)
        if (row.choices != null) SymbolIcon("chevron.forward", 12.dp, tint = colors.secondary)
    }
}

@Composable
private fun Divider() = Box(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp).height(0.5.dp).background(colors.separator))
