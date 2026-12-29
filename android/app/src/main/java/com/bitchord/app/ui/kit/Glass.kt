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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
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

/** The first Android that could blur keeps showing what was under the glass before, so it gets the plain material. */
internal val liveBlur = Build.VERSION.SDK_INT >= 32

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
 * and blurs from 12L on; older phones get the material the iPhone had before it.
 */
fun Modifier.glass(shape: Shape = CapsuleShape, tint: Color = Color.Unspecified, blur: Dp = 8.dp, lens: Dp = 18.dp, shadow: Boolean = true, body: Float = 0.5f): Modifier = composed {
    val backdrop = LocalBackdrop.current
    val scheme = LocalColors.current
    val ground = if (scheme.dark) Color(0xFF1A1A1C) else Color(0xFFFAFAFA)
    when {
        LocalReduceTransparency.current -> background(ground.copy(alpha = 0.98f), shape).clip(shape)
        backdrop == null || !liveBlur ->
            background(ground.copy(alpha = if (scheme.dark) 0.86f else 0.9f), shape)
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
                drawRect(ground.copy(alpha = body))
                if (tint != Color.Unspecified) drawRect(tint)
            },
        )
    }
}

/**
 * The soft edge of a page under what floats over it: out of focus and dimmed the most at the very
 * [top], or foot, and gone where the page is read. Older phones have the shade alone.
 */
@Composable
fun SoftEdge(top: Boolean, ground: Color, modifier: Modifier = Modifier, blur: Dp = 10.dp, dim: Float = 0.7f) {
    val page = LocalBackdrop.current
    val soft = page != null && liveBlur && !LocalReduceTransparency.current
    fun fade(vararg stops: Pair<Float, Color>) = if (top) Brush.verticalGradient(*stops) else Brush.verticalGradient(*stops.map { (at, color) -> 1 - at to color }.reversed().toTypedArray())
    Box(modifier) {
        if (soft) Box(Modifier.matchParentSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
            drawContent()
            drawRect(fade(0f to Color.Black, 0.55f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
        }) {
            // Beyond the sides of the screen: a blur thins out at its own edges, and what is under it shows there.
            Box(Modifier.matchParentSize().layout { item, room ->
                val more = (blur * 2).roundToPx()
                val put = item.measure(room.copy(minWidth = room.minWidth + 2 * more, maxWidth = room.maxWidth + 2 * more))
                layout(put.width - 2 * more, put.height) { put.place(-more, 0) }
            }.drawBackdrop(page!!, { RectangleShape }, { blur(blur.toPx()) }, highlight = null, shadow = null))
        }
        Box(Modifier.matchParentSize().drawBehind { drawRect(fade(0f to ground.copy(alpha = dim), 0.5f to ground.copy(alpha = dim * 0.8f), 0.78f to ground.copy(alpha = dim * 0.36f), 1f to ground.copy(alpha = 0f))) })
    }
}

/** The ground of a sheet that leaves some of the page in sight: thick glass, and solid by [solid] once it covers it. */
fun Modifier.sheetGlass(shape: Shape, ground: Color, page: Backdrop?, solid: () -> Float): Modifier = composed {
    if (page == null || !liveBlur || LocalReduceTransparency.current) background(ground, shape)
    // The ground under it as well, for a blur thins out at its own edges.
    else background(ground, shape).drawBackdrop(page, { shape }, { vibrancy(); blur(30.dp.toPx()) }, highlight = null, shadow = null, onDrawSurface = { drawRect(ground.copy(alpha = 0.66f + 0.34f * solid())) })
}

/** Glass over artwork: always the dark one. */
fun Modifier.artworkGlass(shape: Shape = CapsuleShape, tint: Color = Color.Unspecified, backdrop: Boolean = true): Modifier = composed {
    val page = LocalBackdrop.current
    if (page == null || !backdrop || !liveBlur) {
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
