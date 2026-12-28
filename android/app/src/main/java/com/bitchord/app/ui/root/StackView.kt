package com.bitchord.app.ui.root

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bitchord.app.ui.kit.GlassStage
import com.bitchord.app.ui.kit.LocalReduceMotion
import com.bitchord.app.ui.kit.Menus
import com.bitchord.app.ui.kit.Motion
import com.bitchord.app.ui.kit.RoundButton
import com.bitchord.app.ui.kit.Sheets
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.bold
import com.bitchord.app.ui.kit.colors
import com.bitchord.app.ui.kit.systemTop
import com.bitchord.app.ui.kit.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Goes back a page; null on a tab's first. */
val LocalBack = compositionLocalOf<(() -> Unit)?> { null }
/** The stack a page is on. */
val LocalStack = compositionLocalOf<Stack?> { null }
/** How much of a page's foot the bars cover. */
val LocalFoot = compositionLocalOf { 0.dp }

/** Pages one over the other: a new one comes in from the right, and goes back there under the finger. */
@Composable
fun StackView(stack: Stack, active: Boolean, modifier: Modifier = Modifier, root: @Composable () -> Unit) {
    val still = LocalReduceMotion.current
    val scope = rememberCoroutineScope()
    val kept = rememberSaveableStateHolder()
    // What is drawn may be one page more than there is: the one that is leaving.
    val drawn = remember { mutableStateListOf<Page>().apply { addAll(stack.pages) } }
    val at = remember { Animatable(0f) }
    val wanted = stack.pages.toList()
    LaunchedEffect(wanted) {
        val spec = if (still) Motion.easeInOut<Float>(0.15) else Motion.spring(0.42, 1.0, 0.0005f)
        if (wanted.size > drawn.size) {
            drawn.addAll(wanted.subList(drawn.size, wanted.size)); at.snapTo(1f); at.animateTo(0f, spec)
        } else if (wanted.size < drawn.size) {
            at.animateTo(1f, spec)
            val gone = drawn.toList().drop(wanted.size)
            drawn.clear(); drawn.addAll(wanted); at.snapTo(0f)
            gone.forEach { kept.removeState(System.identityHashCode(it)) }
        } else if (wanted != drawn.toList()) { drawn.clear(); drawn.addAll(wanted) }
    }
    val covered = Navigation.player || Sheets.open.isNotEmpty() || Menus.open != null
    PredictiveBackHandler(active && !covered && wanted.isNotEmpty()) { progress ->
        try { progress.collect { scope.launch { at.snapTo(it.progress * 0.85f) } }; stack.pop() } catch (e: CancellationException) { scope.launch { at.animateTo(0f, Motion.spring(0.34, 0.95)) }; throw e }
    }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val width = constraints.maxWidth.toFloat()
        val moving by remember { derivedStateOf { at.value > 0f } }
        fun back() = stack.pop()
        CompositionLocalProvider(LocalStack provides stack) {
            val count = drawn.size
            // Only what can be seen is there; a page further down keeps its place in its lists.
            for (level in 0..count) {
                if (level < count - 1 || level == count - 1 && !moving && count > 0) continue
                key(if (level == 0) "root" else System.identityHashCode(drawn[level - 1])) {
                    val top = level == count
                    Box(Modifier.fillMaxSize().graphicsLayer {
                        val go = at.value
                        translationX = if (top && count > 0) width * go else if (!top) -width * 0.28f * (1 - go) else 0f
                        if (top && count > 0 && go > 0) { shadowElevation = 24.dp.toPx(); clip = true }
                    }.background(colors.background).then(
                        if (top && count > 0) Modifier.draggable(rememberDraggableState { scope.launch { at.snapTo((at.value + it / width).coerceIn(0f, 1f)) } }, Orientation.Horizontal, onDragStopped = { speed ->
                            if (at.value > 0.38f || speed > 900 && at.value > 0.03f) back() else scope.launch { at.animateTo(0f, Motion.spring(0.34, 0.95)) }
                        }) else Modifier,
                    )) {
                        CompositionLocalProvider(LocalBack provides if (level > 0) ::back else null) {
                            kept.SaveableStateProvider(if (level == 0) "root" else System.identityHashCode(drawn[level - 1])) { if (level == 0) root() else drawn[level - 1].content() }
                        }
                        if (!top) Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black.copy(alpha = 0.18f * (1 - at.value))) })
                    }
                }
            }
        }
    }
}

/** Whether the tab bar has made itself small, out of the way of what is read. */
object Bars {
    var small by mutableStateOf(false)
    val watch = object : NestedScrollConnection {
        private var sum = 0f
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (consumed.y != 0f) { if (sum * consumed.y < 0) sum = 0f; sum += consumed.y; if (sum < -60) small = true else if (sum > 40) small = false }
            else if (available.y > 0) small = false
            return Offset.Zero
        }
    }
}

/**
 * A page with a title: large at the top of the list, small in the bar once it
 * has been scrolled away. The bar is only a soft shade with round glass buttons.
 */
@Composable
fun ListPage(
    title: String, modifier: Modifier = Modifier, list: LazyListState = rememberLazyListState(), large: Boolean = true, trailing: (@Composable RowScope.() -> Unit)? = null, spacing: Dp = 0.dp,
    background: (@Composable BoxScope.() -> Unit)? = null, titleShown: (() -> Boolean)? = null, over: (@Composable BoxScope.() -> Unit)? = null, bar: Boolean = true, foot: Dp = LocalFoot.current, top: Dp? = null, ground: Color = colors.background, content: LazyListScope.() -> Unit,
) {
    val room = systemTop()
    val stack = LocalStack.current
    val row = large && LocalBack.current == null
    // As much as the buttons beside it need.
    var buttons by remember { mutableStateOf(0) }
    val titleRoom = with(androidx.compose.ui.platform.LocalDensity.current) { buttons.toDp() } + 28.dp
    LaunchedEffect(stack?.again) { if ((stack?.again ?: 0) > 0) list.animateScrollToItem(0) }
    val gone by remember(list, titleShown) { derivedStateOf { titleShown?.invoke() ?: (list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > if (row) 100 else if (large) 90 else 8) } }
    GlassStage(modifier.fillMaxSize().background(ground), page = {
        background?.invoke(this)
        LazyColumn(Modifier.fillMaxSize().nestedScroll(Bars.watch), list, PaddingValues(top = top ?: (room + if (row) 4.dp else if (bar) 56.dp else 8.dp), bottom = foot + 16.dp), verticalArrangement = Arrangement.spacedBy(spacing)) {
            // A tab's own title stands in the row of the buttons; a page's stands under it.
            if (row) item("title") { Box(Modifier.padding(start = 20.dp, end = titleRoom).height(52.dp), contentAlignment = Alignment.CenterStart) { Text(title, Type.largeTitle.bold, lines = 1, shrink = 0.5f) } }
            else if (large) item("title") { Text(title, Type.largeTitle.bold, modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 10.dp), lines = 1, shrink = 0.6f) }
            content()
        }
    }) {
        val shade = ground
        val shown by androidx.compose.animation.core.animateFloatAsState(if (gone) 1f else 0f, Motion.easeInOut(0.2), label = "bar")
        Box(Modifier.fillMaxWidth().height(room + 72.dp).graphicsLayer { alpha = shown }.drawBehind { drawRect(Brush.verticalGradient(0f to shade.copy(alpha = 0.94f), 0.5f to shade.copy(alpha = 0.8f), 0.78f to shade.copy(alpha = 0.36f), 1f to shade.copy(alpha = 0f))) })
        if (bar) TitleBar(title, { shown }, trailing) { buttons = it }
        over?.invoke(this)
    }
}

@Composable
fun BoxScope.TitleBar(title: String, shown: () -> Float, trailing: (@Composable RowScope.() -> Unit)?, onWidth: (Int) -> Unit = {}) {
    val back = LocalBack.current
    Box(Modifier.fillMaxWidth().padding(top = systemTop() + 4.dp, start = 16.dp, end = 16.dp).height(44.dp)) {
        if (back != null) RoundButton("chevron.backward", tr("Back"), back, Modifier.align(Alignment.CenterStart))
        Text(title, Type.headline, modifier = Modifier.align(Alignment.Center).padding(horizontal = 64.dp).graphicsLayer { alpha = shown() }, align = TextAlign.Center, lines = 1)
        if (trailing != null) Row(Modifier.align(Alignment.CenterEnd).onSizeChanged { onWidth(it.width) }, Arrangement.spacedBy(10.dp), Alignment.CenterVertically, trailing)
    }
}
