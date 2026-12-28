package com.bitchord.app.ui.kit

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp

/** A tap without Android's ripple; the iPhone answers with the thing pressed itself. */
fun Modifier.tap(enabled: Boolean = true, label: String? = null, onTap: () -> Unit): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val named = if (label != null) semantics { contentDescription = label } else this
    named.clickable(source, null, enabled, role = Role.Button, onClick = onTap)
}

/**
 * `.buttonStyle(.plain)` and its relatives: what is pressed grows fainter, or
 * smaller when [scale] says so, and springs back.
 */
@Composable
fun Pressable(
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    scale: Float = 1f,
    fade: Float = 0.5f,
    label: String? = null,
    align: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val shown by animateFloatAsState(if (pressed) 1f else 0f, if (pressed) Motion.easeOut(0.1) else Motion.spring(0.42, 0.7))
    val still = LocalReduceMotion.current
    Box(
        modifier
            .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier)
            .graphicsLayer {
                if (!still) { val by = 1 - (1 - scale) * shown; scaleX = by; scaleY = by }
                alpha = (1 - (1 - fade) * shown.coerceIn(0f, 1f)) * if (enabled) 1f else 0.35f
            }
            .clickable(source, null, enabled, role = Role.Button, onClick = onTap),
        contentAlignment = align, content = content,
    )
}

/** The player's buttons: the glyph shrinks into a disc that lights behind it. */
@Composable
fun PlayerButton(
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    disc: Dp? = null,
    pressedScale: Float = 0.86f,
    tint: Color = Color.White,
    label: String? = null,
    dims: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val shown by animateFloatAsState(if (pressed) 1f else 0f, if (pressed) Motion.easeOut(0.1) else Motion.spring(0.42, 0.58))
    val still = LocalReduceMotion.current
    Box(
        modifier
            .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier)
            .drawBehind {
                if (disc != null && shown > 0.01f) {
                    val radius = disc.toPx() / 2 * if (still) 1f else 0.7f + 0.3f * shown.coerceIn(0f, 1f)
                    drawCircle(tint.copy(alpha = (0.16f * shown).coerceIn(0f, 1f)), radius)
                }
            }
            .clickable(source, null, enabled, role = Role.Button, onClick = onTap),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.graphicsLayer {
                if (!still) { val by = 1 - (1 - pressedScale) * shown; scaleX = by; scaleY = by }
                alpha = if (enabled || !dims) 1f else 0.3f
            },
            contentAlignment = Alignment.Center, content = content,
        )
    }
}
