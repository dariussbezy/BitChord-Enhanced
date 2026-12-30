package com.bitchord.app.ui.kit

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** Short words above what stands at the foot of the screen. */
object Toast {
    enum class Kind { Success, Failure, Info }
    class Notice(val message: String, val kind: Kind, val action: Pair<String, () -> Unit>?, val seconds: Double)
    var current by mutableStateOf<Notice?>(null)

    fun show(message: String, kind: Kind = Kind.Success, action: Pair<String, () -> Unit>? = null) {
        current = Notice(message, kind, action, (1.5 + message.length / 12.0).coerceIn(3.0, 10.0))
    }
    fun failure(message: String) = show(message, Kind.Failure)
    fun queue(message: String) { current = Notice(message, Kind.Info, null, 2.0) }
}

@Composable
fun ToastHost(modifier: Modifier = Modifier, fromTop: Boolean = false) {
    val side = if (fromTop) -1 else 1
    val notice = Toast.current
    var last by remember { mutableStateOf(notice) }
    if (notice != null) last = notice
    LaunchedEffect(notice) { if (notice != null) { delay((notice.seconds * 1000).toLong()); if (Toast.current === notice) Toast.current = null } }
    AnimatedVisibility(notice != null, modifier.padding(horizontal = 16.dp), slideInVertically(Motion.spring(0.36, 0.86)) { it * side } + fadeIn(), slideOutVertically(Motion.spring(0.36, 0.86)) { it * side } + fadeOut()) {
        val shown = last ?: return@AnimatedVisibility
        Row(Modifier.widthIn(max = 420.dp).glass(rounded(if (shown.message.length > 48) 18.dp else 22.dp), blur = 16.dp).padding(horizontal = 14.dp, vertical = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            val (symbol, tint) = when (shown.kind) {
                Toast.Kind.Success -> "checkmark.circle.fill" to colors.green
                Toast.Kind.Failure -> "exclamationmark.triangle.fill" to colors.orange
                Toast.Kind.Info -> "info.circle.fill" to colors.accent
            }
            SymbolIcon(symbol, 16.dp, tint = tint)
            Text(shown.message, Type.callout, colors.label, Modifier.weight(1f, false))
            shown.action?.let { (title, act) -> Text(title, Type.callout.semibold, colors.accent, Modifier.tap { act(); Toast.current = null }) }
        }
    }
}
