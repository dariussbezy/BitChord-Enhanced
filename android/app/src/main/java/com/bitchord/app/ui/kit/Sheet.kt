package com.bitchord.app.ui.kit

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.kyant.shapes.RoundedRectangle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** What comes up from below: as tall as the screen, half of it, or as its content. */
enum class Detent { Fits, Medium, Large }

class Sheet(val detents: List<Detent> = listOf(Detent.Large), val dark: Boolean? = null, val onClose: () -> Unit = {}, val content: @Composable () -> Unit) {
    internal var closing by mutableStateOf(false)
}

object Sheets {
    val open = mutableStateListOf<Sheet>()
    fun show(vararg detents: Detent = arrayOf(Detent.Large), dark: Boolean? = null, onClose: () -> Unit = {}, content: @Composable () -> Unit) { open += Sheet(detents.toList(), dark, onClose, content) }
    fun close() { open.lastOrNull { !it.closing }?.closing = true }
    fun closeAll() = open.forEach { it.closing = true }
}

/** Closes the sheet it is read in. */
val LocalCloseSheet = staticCompositionLocalOf<() -> Unit> { {} }

@Composable
fun SheetHost() {
    val page = LocalBackdrop.current
    // Inside a sheet there is the sheet to see through a button, not the page behind it.
    CompositionLocalProvider(LocalBackdrop provides null) { for (sheet in Sheets.open.toList()) key(sheet) { SheetPanel(sheet, page) } }
}

@Composable
private fun SheetPanel(sheet: Sheet, page: com.kyant.backdrop.Backdrop?) = ColorScheme(sheet.dark ?: colors.dark) {
    val scope = rememberCoroutineScope()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val whole = constraints.maxHeight.toFloat()
        val top = with(density) { (systemTop() + 10.dp).toPx() }
        // How far down it stands: 0 is as high as it goes.
        val at = remember { Animatable(whole) }
        var height by remember { mutableStateOf(0f) }
        val stops = remember(whole, top) { sheet.detents.map { when (it) { Detent.Large, Detent.Fits -> 0f; Detent.Medium -> (whole - top) * 0.46f } }.sorted() }
        fun settle(speed: Float) {
            val size = if (height > 0) height else whole - top
            val aim = at.value + speed * 0.18f
            if (aim > (stops.last() + size) / 2f && (at.value > stops.last() + 20 || speed > 900)) { sheet.closing = true; return }
            scope.launch { at.animateTo(stops.minBy { kotlin.math.abs(it - aim) }, Motion.spring(0.4, 0.9), speed) }
        }
        LaunchedEffect(sheet.closing) {
            if (sheet.closing) { at.animateTo(whole, Motion.spring(0.38, 1.0)); Sheets.open.remove(sheet); sheet.onClose() }
            else at.animateTo(stops.last(), Motion.spring(0.44, 0.92))
        }
        BackHandler(!sheet.closing) { sheet.closing = true }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = (1 - at.value / whole).coerceIn(0f, 1f) }.background(Color.Black.copy(alpha = 0.32f)).pointerInput(Unit) { detectTapGestures { sheet.closing = true } })
        val pull = remember {
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    if (source != NestedScrollSource.UserInput || available.y >= 0 || at.value <= 0f) return Offset.Zero
                    val to = (at.value + available.y).coerceAtLeast(0f); val used = to - at.value
                    scope.launch { at.snapTo(to) }
                    return Offset(0f, used)
                }
                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                    if (source != NestedScrollSource.UserInput || available.y <= 0) return Offset.Zero
                    scope.launch { at.snapTo(at.value + available.y) }
                    return available
                }
                override suspend fun onPreFling(available: Velocity): Velocity {
                    if (at.value == 0f || at.value in stops) return Velocity.Zero
                    settle(available.y); return available
                }
            }
        }
        val fits = sheet.detents.singleOrNull() == Detent.Fits
        val glassy by remember(sheet, stops) { androidx.compose.runtime.derivedStateOf { fits || stops.last() > 0f && at.value > 1f } }
        val shape = if (fits) RoundedRectangle(34.dp) else androidx.compose.foundation.shape.RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp)
        Box(
            Modifier.align(if (fits) Alignment.BottomCenter else Alignment.TopCenter)
                .then(if (fits) Modifier.padding(horizontal = 8.dp).padding(bottom = 8.dp + systemBottom()) else Modifier.padding(top = with(density) { top.toDp() }))
                .graphicsLayer { translationY = at.value.coerceAtLeast(0f) }
                .widthIn(max = 640.dp).fillMaxWidth()
                .then(if (fits) Modifier.heightIn(max = with(density) { (whole - top - 8 * density.density).toDp() }) else Modifier.fillMaxSize())
                .then((if (colors.dark) Color(0xFF1C1C1E) else Color(0xFFF2F2F7)).let { ground ->
                    val low = stops.last()
                    // All the way up it covers the page, and there is nothing to see through it.
                    if (glassy) Modifier.sheetGlass(shape, ground, page) { if (low > 0f) 1 - (at.value / low).coerceIn(0f, 1f) else 0f } else Modifier.background(ground, shape)
                }).clip(shape)
                .pointerInput(Unit) { detectTapGestures { } }
                .nestedScroll(pull)
                .draggable(rememberDraggableState { by -> scope.launch { at.snapTo((at.value + by).coerceAtLeast(0f)) } }, Orientation.Vertical, onDragStopped = { settle(it) }),
        ) {
            androidx.compose.ui.layout.Layout({ CompositionLocalProvider(LocalCloseSheet provides { sheet.closing = true }) { Box(if (fits) Modifier.fillMaxWidth().imePadding() else Modifier.fillMaxSize()) { sheet.content() } } }) { items, room ->
                val item = items[0].measure(room); height = item.height.toFloat()
                layout(item.width, item.height) { item.place(0, 0) }
            }
            Box(Modifier.align(Alignment.TopCenter).padding(top = 6.dp).size(36.dp, 5.dp).background(colors.tertiary, CapsuleShape))
        }
    }
}

/** A sheet's top: its name in the middle, a round glass button on either side. */
@Composable
fun SheetBar(title: String, modifier: Modifier = Modifier, leading: (@Composable () -> Unit)? = null, trailing: (@Composable () -> Unit)? = null) {
    val close = LocalCloseSheet.current
    Box(modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 10.dp).height(44.dp), contentAlignment = Alignment.Center) {
        Text(title, Type.headline, modifier = Modifier.padding(horizontal = 56.dp), align = TextAlign.Center, lines = 1)
        Box(Modifier.align(Alignment.CenterStart)) { if (leading != null) leading() else RoundButton("xmark", tr("Close"), close) }
        if (trailing != null) Box(Modifier.align(Alignment.CenterEnd)) { trailing() }
    }
}

/** `.buttonStyle(.glass)` in a circle, as the buttons of a navigation bar. */
@Composable
fun RoundButton(symbol: String, label: String, onTap: () -> Unit, modifier: Modifier = Modifier, side: Dp = 44.dp, tint: Color = LocalInk.current, fill: Color = Color.Unspecified, enabled: Boolean = true) =
    Pressable(onTap, modifier.size(side), enabled, scale = 1.08f, fade = 0.85f, label = label) {
        Box(Modifier.matchParentSize().glass(CapsuleShape, tint = fill, blur = 10.dp, lens = 10.dp, shadow = false))
        SymbolIcon(symbol, 17.dp, tint = tint)
    }

/** A question with its answers, in the middle of the screen: `.alert`. */
object Alerts {
    class Button(val title: String, val destructive: Boolean = false, val cancel: Boolean = false, val act: () -> Unit = {})
    class Alert(val title: String, val message: String?, val buttons: List<Button>, val body: (@Composable ColumnScope.() -> Unit)?)
    var open by mutableStateOf<Alert?>(null)
    fun show(title: String, message: String? = null, vararg buttons: Button = arrayOf(Button(tr("OK"), cancel = true)), body: (@Composable ColumnScope.() -> Unit)? = null) { open = Alert(title, message, buttons.toList(), body) }
    fun confirm(title: String, message: String?, action: String, destructive: Boolean = true, act: () -> Unit) =
        show(title, message, Button(tr("Cancel"), cancel = true), Button(action, destructive, act = act))
}

@Composable
fun AlertHost() {
    val open = Alerts.open
    var shown by remember { mutableStateOf(open) }
    val grow = remember { Animatable(0f) }
    LaunchedEffect(open) {
        if (open != null) { shown = open; grow.snapTo(0f); grow.animateTo(1f, Motion.spring(0.32, 0.86)) }
        else { grow.animateTo(0f, Motion.easeOut(0.18)); shown = null }
    }
    val alert = shown ?: return
    BackHandler(open != null) { Alerts.open = null; alert.buttons.firstOrNull { it.cancel }?.act?.invoke() }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = grow.value.coerceIn(0f, 1f) }.background(Color.Black.copy(alpha = 0.28f)).pointerInput(Unit) { detectTapGestures { } }.imePadding(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.graphicsLayer { val s = 1.12f - 0.12f * grow.value; scaleX = s; scaleY = s }.width(300.dp).glass(rounded(34.dp), blur = 24.dp, lens = 14.dp).padding(16.dp),
        ) {
            Text(alert.title, Type.headline, modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 6.dp))
            alert.message?.let { Text(it, Type.subheadline, colors.secondary, Modifier.padding(start = 8.dp, end = 8.dp, top = 6.dp)) }
            alert.body?.invoke(this)
            Spacer(Modifier.height(18.dp))
            @Composable fun button(it: Alerts.Button, modifier: Modifier) = Pressable({ Alerts.open = null; it.act() }, modifier.height(48.dp).clip(CapsuleShape).background(if (!it.cancel && !it.destructive) colors.accent else colors.fill), scale = 0.97f, fade = 0.8f) {
                Text(it.title, Type.body.medium, if (it.destructive) colors.red else if (it.cancel) colors.label else Color.White, Modifier.padding(horizontal = 8.dp), lines = 1, shrink = 0.7f)
            }
            if (alert.buttons.size == 2) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { alert.buttons.sortedBy { !it.cancel }.forEach { button(it, Modifier.weight(1f)) } }
            else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { alert.buttons.forEach { button(it, Modifier.fillMaxWidth()) } }
        }
    }
}
