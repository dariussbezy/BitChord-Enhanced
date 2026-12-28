package com.bitchord.app.ui.kit

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle

/** What glass drawn here lets through: the page it floats over. */
val LocalBackdrop = compositionLocalOf<Backdrop?> { null }

/** "Reduce Dynamic Blur" in Settings: plain fills in place of glass. */
val LocalReduceTransparency = staticCompositionLocalOf { false }

val CapsuleShape: Shape = Capsule()
fun rounded(radius: Dp): Shape = RoundedRectangle(radius)

/** A page and the glass over it: [glass] refracts what [page] draws. */
@Composable
fun GlassStage(modifier: Modifier = Modifier, page: @Composable BoxScope.() -> Unit, glass: @Composable BoxScope.() -> Unit) {
    val backdrop: LayerBackdrop = rememberLayerBackdrop()
    Box(modifier) {
        Box(Modifier.matchParentSize().layerBackdrop(backdrop), content = page)
        CompositionLocalProvider(LocalBackdrop provides backdrop) { glass() }
    }
}

/**
 * Liquid Glass in [shape]: `glassEffect(.regular)`. Android refracts from 13 on
 * and blurs from 12 on; older phones get the material the iPhone had before it.
 */
fun Modifier.glass(shape: Shape = CapsuleShape, tint: Color = Color.Unspecified, blur: Dp = 8.dp, lens: Dp = 18.dp, shadow: Boolean = true): Modifier = composed {
    val backdrop = LocalBackdrop.current
    val scheme = LocalColors.current
    val body = if (scheme.dark) Color(0xFF1A1A1C) else Color(0xFFFAFAFA)
    when {
        LocalReduceTransparency.current -> background(body.copy(alpha = 0.98f), shape).clip(shape)
        backdrop == null || Build.VERSION.SDK_INT < 31 ->
            background(body.copy(alpha = if (scheme.dark) 0.86f else 0.9f), shape)
                .then(if (tint != Color.Unspecified) Modifier.background(tint, shape) else Modifier)
                .border(0.5.dp, Color.White.copy(alpha = 0.16f), shape).clip(shape)
        else -> drawBackdrop(
            backdrop = backdrop,
            shape = { shape },
            effects = {
                vibrancy()
                blur(blur.toPx())
                if (Build.VERSION.SDK_INT >= 33) lens(lens.toPx(), lens.toPx() * 1.2f)
            },
            highlight = { Highlight.Default.copy(alpha = if (scheme.dark) 0.55f else 0.8f) },
            shadow = { if (shadow) Shadow(radius = 18.dp, color = Color.Black.copy(alpha = if (scheme.dark) 0.3f else 0.1f)) else null },
            onDrawSurface = {
                drawRect(body.copy(alpha = if (scheme.dark) 0.42f else 0.5f))
                if (tint != Color.Unspecified) drawRect(tint)
            },
        )
    }
}

/** Glass over artwork: always the dark one. */
fun Modifier.artworkGlass(shape: Shape = CapsuleShape, tint: Color = Color.Unspecified, backdrop: Boolean = true): Modifier = composed {
    val page = LocalBackdrop.current
    if (page == null || !backdrop || Build.VERSION.SDK_INT < 31) {
        background(Color.White.copy(alpha = 0.13f), shape)
            .then(if (tint != Color.Unspecified) Modifier.background(tint, shape) else Modifier)
            .border(0.5.dp, Color.White.copy(alpha = 0.18f), shape).clip(shape)
    } else drawBackdrop(
        backdrop = page,
        shape = { shape },
        effects = {
            vibrancy()
            blur(6.dp.toPx())
            if (Build.VERSION.SDK_INT >= 33) lens(12.dp.toPx(), 16.dp.toPx())
        },
        highlight = { Highlight.Default.copy(alpha = 0.6f) },
        shadow = null,
        onDrawSurface = {
            drawRect(Color.Black.copy(alpha = 0.12f))
            if (tint != Color.Unspecified) drawRect(tint)
        },
    )
}
