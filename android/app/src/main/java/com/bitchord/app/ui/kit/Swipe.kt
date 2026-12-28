package com.bitchord.app.ui.kit

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.bitchord.app.data.Haptic
import com.bitchord.app.data.Haptics
import kotlinx.coroutines.launch

class SwipeAction(val title: String, val symbol: String, val color: Color, val act: () -> Unit)

/** Pulled to the left, a row shows what can be done with it; pulled all the way, it does the first. */
@Composable
fun SwipeRow(actions: List<SwipeAction>, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable BoxScope.() -> Unit) {
    if (!enabled || actions.isEmpty()) return Box(modifier, content = content)
    val scope = rememberCoroutineScope()
    val at = remember { Animatable(0f) }
    var width by remember { mutableStateOf(1) }
    var full by remember { mutableStateOf(false) }
    val now by rememberUpdatedState(actions)
    val button = with(LocalDensity.current) { 62.dp.toPx() }
    val open = button * actions.size + with(LocalDensity.current) { 8.dp.toPx() }
    fun close() = scope.launch { at.animateTo(0f, Motion.spring(0.34, 0.9)) }
    Box(modifier.fillMaxWidth().onSizeChanged { width = it.width }) {
        if (at.value < -1f) Row(Modifier.matchParentSize().padding(end = 8.dp), Arrangement.End, Alignment.CenterVertically) {
            for (action in actions.reversed()) {
                val grown = (-at.value / open).coerceIn(0f, 1f)
                Pressable({ close(); action.act() }, Modifier.padding(start = 10.dp).size(52.dp, 44.dp).graphicsLayer { scaleX = grown; scaleY = grown; alpha = grown }.background(action.color, CapsuleShape), label = action.title) { SymbolIcon(action.symbol, 18.dp, tint = Color.White) }
            }
        }
        Box(
            Modifier.fillMaxWidth().offset { IntOffset(at.value.toInt(), 0) }.draggable(
                rememberDraggableState { by ->
                    scope.launch {
                        val to = (at.value + by).coerceAtMost(0f)
                        at.snapTo(to)
                        val past = -to > maxOf(open * 1.5f, width * 0.55f)
                        if (past != full) { full = past; Haptics.play(Haptic.Tick) }
                    }
                }, Orientation.Horizontal,
                onDragStopped = { speed ->
                    if (full) { full = false; scope.launch { at.animateTo(-width.toFloat(), Motion.easeOut(0.18)); now.first().act(); at.animateTo(0f, Motion.spring(0.4, 1.0)) } }
                    else scope.launch { at.animateTo(if (-at.value - speed * 0.12f > open / 2) -open else 0f, Motion.spring(0.36, 0.86), speed) }
                },
            ), content = content,
        )
    }
}
