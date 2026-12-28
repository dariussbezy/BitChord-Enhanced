package com.bitchord.app.ui.kit

import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.bitchord.app.R

/** The system's colours, by their names on the iPhone. */
@Immutable
class SystemColors(
    val dark: Boolean,
    val label: Color, val secondary: Color, val tertiary: Color, val quaternary: Color,
    val background: Color, val secondaryBackground: Color, val tertiaryBackground: Color,
    val groupedBackground: Color, val secondaryGrouped: Color, val tertiaryGrouped: Color,
    val separator: Color, val fill: Color, val switchOff: Color,
) {
    val accent = Color(0xFFFA2D57)
    val green = if (dark) Color(0xFF30D158) else Color(0xFF34C759)
    val orange = if (dark) Color(0xFFFF9F0A) else Color(0xFFFF9500)
    val red = if (dark) Color(0xFFFF453A) else Color(0xFFFF3B30)
    val yellow = if (dark) Color(0xFFFFD60A) else Color(0xFFFFCC00)
    val blue = if (dark) Color(0xFF0A84FF) else Color(0xFF007AFF)
    val indigo = if (dark) Color(0xFF5E5CE6) else Color(0xFF5856D6)
    val pink = if (dark) Color(0xFFFF375F) else Color(0xFFFF2D55)
    val purple = if (dark) Color(0xFFBF5AF2) else Color(0xFFAF52DE)
    val teal = if (dark) Color(0xFF40C8E0) else Color(0xFF30B0C7)
    val gray = Color(0xFF8E8E93)

    companion object {
        val Dark = SystemColors(
            true, Color.White, Color(0x99EBEBF5), Color(0x4DEBEBF5), Color(0x2EEBEBF5),
            Color.Black, Color(0xFF1C1C1E), Color(0xFF2C2C2E), Color.Black, Color(0xFF1C1C1E), Color(0xFF2C2C2E),
            Color(0x99545458), Color(0x5C787880), Color(0x52787880),
        )
        val Light = SystemColors(
            false, Color.Black, Color(0x993C3C43), Color(0x4D3C3C43), Color(0x2E3C3C43),
            Color.White, Color(0xFFF2F2F7), Color.White, Color(0xFFF2F2F7), Color.White, Color(0xFFF2F2F7),
            Color(0x4A3C3C43), Color(0x33787880), Color(0x29787880),
        )
    }
}

val LocalColors = staticCompositionLocalOf { SystemColors.Dark }

/** What text and symbols are drawn in unless they say otherwise: `foregroundStyle`. */
val LocalInk = compositionLocalOf { Color.White }

val colors: SystemColors @Composable get() = LocalColors.current

/** Everything inside takes [dark] or light colours, as `.environment(\.colorScheme)`. */
@Composable
fun ColorScheme(dark: Boolean, content: @Composable () -> Unit) {
    val scheme = if (dark) SystemColors.Dark else SystemColors.Light
    CompositionLocalProvider(LocalColors provides scheme, LocalInk provides scheme.label, content = content)
}

@Composable
fun Ink(color: Color, content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalInk provides color, content = content)

object Metrics {
    val artworkRadius = 6.dp
    val rowRadius = 8.dp
    val cardRadius = 14.dp
    val rowArt = 44.dp
    val shelfCard = 160.dp
    val gridCard = 140.dp
    val headerArt = 170.dp
    val sectionSpacing = 32.dp
    val headingSpacing = 12.dp
}

private val inter = FontFamily(
    Font(R.font.inter_display_regular, FontWeight.Normal),
    Font(R.font.inter_display_medium, FontWeight.Medium),
    Font(R.font.inter_display_semibold, FontWeight.SemiBold),
    Font(R.font.inter_display_bold, FontWeight.Bold),
    Font(R.font.inter_display_heavy, FontWeight.ExtraBold),
)

/**
 * The system's text styles at the standard size. The tracking is what brings
 * Inter Display to the width San Francisco has at each size.
 */
object Type {
    fun size(points: Float, weight: FontWeight = FontWeight.Normal, leading: Float = points * 1.21f, tracking: Float? = null) = TextStyle(
        fontFamily = inter,
        fontSize = points.sp,
        fontWeight = weight,
        lineHeight = leading.sp,
        letterSpacing = (tracking ?: when {
            points >= 28 -> 0.004f
            points >= 20 -> 0.002f
            points >= 17 -> 0.003f
            points >= 13 -> 0.008f
            else -> 0.016f
        }).em,
        platformStyle = PlatformTextStyle(includeFontPadding = false),
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
    )

    val largeTitle = size(34f, leading = 41f)
    val title = size(28f, leading = 34f)
    val title2 = size(22f, leading = 28f)
    val title3 = size(20f, leading = 25f)
    val headline = size(17f, FontWeight.SemiBold, 22f)
    val body = size(17f, leading = 22f)
    val callout = size(16f, leading = 21f)
    val subheadline = size(15f, leading = 20f)
    val footnote = size(13f, leading = 18f)
    val caption = size(12f, leading = 16f)
    val caption2 = size(11f, leading = 13f)

    val sectionTitle = title2.bold
    val itemTitle = callout.medium
    val itemSubtitle = footnote
}

val TextStyle.medium get() = copy(fontWeight = FontWeight.Medium)
val TextStyle.semibold get() = copy(fontWeight = FontWeight.SemiBold)
val TextStyle.bold get() = copy(fontWeight = FontWeight.Bold)
val TextStyle.heavy get() = copy(fontWeight = FontWeight.ExtraBold)
val TextStyle.digits get() = copy(fontFeatureSettings = "tnum")

@Composable
fun Text(
    text: String,
    style: TextStyle = Type.body,
    color: Color = LocalInk.current,
    modifier: Modifier = Modifier,
    align: TextAlign = TextAlign.Unspecified,
    lines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    /** How small it may get to fit its lines, as `minimumScaleFactor`. */
    shrink: Float = 1f,
) = BasicText(
    text, modifier, style.merge(color = color, textAlign = align), overflow = TextOverflow.Ellipsis, maxLines = lines, minLines = minLines,
    autoSize = if (shrink < 1f) TextAutoSize.StepBased(style.fontSize * shrink, style.fontSize, 0.5.sp) else null,
)

@Composable
fun Text(
    text: AnnotatedString,
    style: TextStyle = Type.body,
    color: Color = LocalInk.current,
    modifier: Modifier = Modifier,
    align: TextAlign = TextAlign.Unspecified,
    lines: Int = Int.MAX_VALUE,
) = BasicText(text, modifier, style.merge(color = color, textAlign = align), overflow = TextOverflow.Ellipsis, maxLines = lines)
