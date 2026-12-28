package com.bitchord.app.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.bitchord.app.player.Models
import com.bitchord.app.ui.kit.LocalCloseSheet
import com.bitchord.app.ui.kit.MenuBlock
import com.bitchord.app.ui.kit.MenuButton
import com.bitchord.app.ui.kit.MenuRow
import com.bitchord.app.ui.kit.RoundButton
import com.bitchord.app.ui.kit.SheetBar
import com.bitchord.app.ui.kit.Slide
import com.bitchord.app.ui.kit.Spinner
import com.bitchord.app.ui.kit.SymbolIcon
import com.bitchord.app.ui.kit.Field
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Toggle
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.colors
import com.bitchord.app.ui.kit.digits
import com.bitchord.app.ui.kit.rounded
import com.bitchord.app.ui.kit.semibold
import com.bitchord.app.ui.kit.tap
import com.bitchord.app.ui.kit.tr
import com.bitchord.app.ui.pages.Ring

/** A sheet that is a list of rows, with its name on top. */
@Composable
fun FormSheet(title: String, leading: (@Composable () -> Unit)? = null, trailing: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val close = LocalCloseSheet.current
    Column(Modifier.fillMaxSize()) {
        SheetBar(title, leading = leading ?: {}, trailing = trailing ?: { RoundButton("checkmark", tr("Done"), close) })
        // On a sheet everything stands one step higher, so the rows are lighter too.
        androidx.compose.runtime.CompositionLocalProvider(LocalRowGround provides if (colors.dark) colors.tertiaryGrouped else colors.secondaryGrouped) { Form(content) }
    }
}

/** What rows stand on; none is the page's usual. */
private val LocalRowGround = androidx.compose.runtime.compositionLocalOf { Color.Unspecified }
@Composable
fun Form(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 40.dp), Arrangement.spacedBy(24.dp), content = content)

/** Rows that belong together, on one ground. */
@Composable
fun Section(header: String? = null, footer: String? = null, modifier: Modifier = Modifier, rows: @Composable ColumnScope.() -> Unit) = Column(modifier, Arrangement.spacedBy(8.dp)) {
    if (header != null) Text(header, Type.footnote.semibold, colors.secondary, Modifier.padding(start = 16.dp))
    val ground = LocalRowGround.current; val ink = colors.separator; val lines = remember { androidx.compose.runtime.mutableStateListOf<Int>() }
    androidx.compose.ui.layout.Layout({ ColumnRows.rows() }, Modifier.fillMaxWidth().clip(rounded(24.dp)).background(if (ground == Color.Unspecified) colors.secondaryGrouped else ground).drawWithContent {
        drawContent(); for (y in lines) drawLine(ink, Offset(16.dp.toPx(), y.toFloat()), Offset(size.width - 16.dp.toPx(), y.toFloat()), 0.5.dp.toPx().coerceAtLeast(1f))
    }) { items, room ->
        // One under the other, with a line between two that can be seen.
        val placed = items.map { it.measure(room.copy(minWidth = room.maxWidth, minHeight = 0)) }; var y = 0; val at = ArrayList<Int>(); val between = ArrayList<Int>()
        for (item in placed) { if (y > 0 && item.height > 0) between += y; at += y; y += item.height }
        if (between != lines.toList()) { lines.clear(); lines.addAll(between) }
        layout(room.maxWidth, y) { placed.forEachIndexed { i, item -> item.place(0, at[i]) } }
    }
    if (!footer.isNullOrEmpty()) Text(footer, Type.footnote, colors.secondary, Modifier.padding(horizontal = 16.dp))
}

/** For what is written as if it were in a column. */
private object ColumnRows : ColumnScope {
    override fun Modifier.weight(weight: Float, fill: Boolean) = this
    override fun Modifier.align(alignment: Alignment.Horizontal) = this
    override fun Modifier.alignBy(alignmentLine: androidx.compose.ui.layout.VerticalAlignmentLine) = this
    override fun Modifier.alignBy(alignmentLineBlock: (androidx.compose.ui.layout.Measured) -> Int) = this
}

@Composable
fun RowBase(title: String, detail: String? = null, symbol: String? = null, tint: Color? = null, enabled: Boolean = true, onTap: (() -> Unit)? = null, end: @Composable () -> Unit = {}) = Row(
    Modifier.fillMaxWidth().heightIn(min = 52.dp).graphicsLayer { alpha = if (enabled) 1f else 0.4f }.then(if (onTap != null) Modifier.tap(enabled, onTap = onTap) else Modifier).padding(horizontal = 16.dp, vertical = 11.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    if (symbol != null) Box(Modifier.width(26.dp), contentAlignment = Alignment.Center) { SymbolIcon(symbol, 19.dp, tint = tint ?: colors.accent) }
    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) { Text(title, Type.body, if (symbol == null && tint != null) tint else colors.label); if (!detail.isNullOrEmpty()) Text(detail, Type.footnote, colors.secondary) }
    end()
}

@Composable
fun ToggleRow(title: String, on: Boolean, detail: String? = null, symbol: String? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) = RowBase(title, detail, symbol, enabled = enabled) { Toggle(on, enabled, onChange) }

@Composable
fun LinkRow(title: String, value: String? = null, detail: String? = null, symbol: String? = null, enabled: Boolean = true, onTap: () -> Unit) = RowBase(title, detail, symbol, enabled = enabled, onTap = onTap) {
    if (value != null) Text(value, Type.body, colors.secondary, Modifier.padding(start = 4.dp), lines = 1)
    SymbolIcon("chevron.forward", 12.dp, tint = colors.tertiary)
}

@Composable
fun ButtonRow(title: String, tint: Color = colors.accent, symbol: String? = null, enabled: Boolean = true, onTap: () -> Unit) = Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).graphicsLayer { alpha = if (enabled) 1f else 0.4f }.tap(enabled, onTap = onTap).padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { if (symbol != null) SymbolIcon(symbol, 18.dp, tint = tint); Text(title, Type.body, tint) }

@Composable
fun ValueRow(title: String, value: String, detail: String? = null) = RowBase(title, detail) { Text(value, Type.body, colors.secondary, Modifier.padding(start = 8.dp), align = TextAlign.End) }

/** One of several, in a small menu. */
@Composable
fun <T> ChoiceRow(title: String, choices: List<Pair<T, String>>, chosen: T, detail: String? = null, enabled: Boolean = true, onChoose: (T) -> Unit) = MenuButton({ listOf(MenuBlock(choices.map { (value, name) -> MenuRow(name, on = value == chosen) { onChoose(value) } })) }, Modifier.fillMaxWidth(), enabled) {
    RowBase(title, detail, enabled = enabled) { Text(choices.firstOrNull { it.first == chosen }?.second.orEmpty(), Type.body, colors.secondary, Modifier.padding(start = 4.dp), lines = 1); SymbolIcon("chevron.up.chevron.down", 13.dp, tint = colors.secondary) }
}

/** One of several, all of them in sight. */
@Composable
fun PickRow(title: String, on: Boolean, detail: String? = null, enabled: Boolean = true, onTap: () -> Unit) = RowBase(title, detail, enabled = enabled, onTap = onTap) { if (on) SymbolIcon("checkmark", 15.dp, tint = colors.accent) }

@Composable
fun SliderRow(title: String, value: Float, range: ClosedFloatingPointRange<Float>, shown: String, step: Float = 0f, enabled: Boolean = true, onDone: () -> Unit = {}, onChange: (Float) -> Unit) = Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text(title, Type.body); Text(shown, Type.body.digits, colors.secondary) }
    Slide(value, range, step = step, enabled = enabled, onDone = onDone, onChange = onChange)
}

@Composable
fun FieldRow(title: String, value: String, hint: String, secret: Boolean = false, options: KeyboardOptions = KeyboardOptions.Default, onChange: (String) -> Unit) = Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 11.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    if (title.isNotEmpty()) Text(title, Type.body)
    Field(value, onChange, hint, Modifier.weight(1f), secret = secret, options = options, align = if (title.isEmpty()) TextAlign.Unspecified else TextAlign.End)
}

/** One file or several that belong together: get it, watch it come, remove it. */
@Composable
fun ModelRow(title: String, detail: String?, models: List<Models.Model>) {
    val all = models.map { it to Models.status(it) }
    val coming = all.firstOrNull { it.second is Models.Status.Downloading }; val failed = all.firstNotNullOfOrNull { it.second as? Models.Status.Failed }
    val bytes = models.sumOf { it.bytes }
    val got = all.sumOf { (model, status) -> when (status) { Models.Status.Installed -> model.bytes.toDouble(); is Models.Status.Downloading -> model.bytes * status.fraction.toDouble(); else -> 0.0 } } / bytes
    RowBase(title, failed?.reason ?: detail ?: sizeOf(bytes)) {
        when {
            coming != null -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { Ring(got.toFloat(), 22.dp); Text(tr("Cancel"), Type.body, colors.accent, Modifier.tap { Models.cancel(*models.toTypedArray()) }) }
            all.all { it.second == Models.Status.Installed } -> Text(tr("Delete"), Type.body, colors.red, Modifier.tap { Models.delete(*models.toTypedArray()) })
            else -> Text(tr("Get · %@", sizeOf(bytes)), Type.body.semibold, colors.accent, Modifier.tap { Models.download(*models.toTypedArray()) })
        }
    }
}

fun sizeOf(bytes: Long): String = android.text.format.Formatter.formatShortFileSize(com.bitchord.app.App.instance, bytes)
