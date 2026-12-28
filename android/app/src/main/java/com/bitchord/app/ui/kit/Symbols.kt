package com.bitchord.app.ui.kit

import android.content.Context
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.min

/** A symbol: what to fill and what to stroke, in a box of its own size. */
class Symbol(val width: Float, val height: Float, private val parts: List<Part>) {
    class Part(val path: Path, val fills: Boolean, val stroke: Float, val color: Color?)

    fun DrawScope.draw(tint: Color, area: Size = size) {
        val by = min(area.width / width, area.height / height)
        translate((area.width - width * by) / 2, (area.height - height * by) / 2) {
            scale(by, by, androidx.compose.ui.geometry.Offset.Zero) {
                for (part in parts) {
                    val color = part.color ?: tint
                    if (part.fills) drawPath(part.path, color)
                    if (part.stroke > 0) drawPath(part.path, color, style = Stroke(part.stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
        }
    }
}

/** The symbols by the names the iPhone calls them, read from `assets/symbols.tsv` as they are first drawn. */
object Symbols {
    private var lines: Map<String, String> = emptyMap()
    private val made = HashMap<String, Symbol?>()

    fun load(context: Context) {
        lines = context.assets.open("symbols.tsv").bufferedReader().useLines { all ->
            all.associate { it.substringBefore('\t') to it.substringAfter('\t') }
        }
    }

    operator fun get(name: String): Symbol? = made.getOrPut(name) { lines[name]?.let(::make) }

    private fun make(line: String): Symbol {
        val fields = line.split('\t')
        return Symbol(fields[0].toFloat(), fields[1].toFloat(), fields.drop(2).map { text ->
            val (kind, transform, stroke, color, data) = text.split('~', limit = 5)
            val path = PathParser().parsePathString(data).toPath()
            if (transform.isNotEmpty()) path.transform(matrix(transform))
            if (kind == "e") path.fillType = PathFillType.EvenOdd
            Symbol.Part(path, kind != "s", stroke.toFloatOrNull() ?: 0f,
                color.takeIf { it.isNotEmpty() }?.let { Color(android.graphics.Color.parseColor(it)) })
        })
    }

    /** SVG's list of steps as one: the last of them reaches the points first. */
    private fun matrix(text: String): Matrix {
        var whole = floatArrayOf(1f, 0f, 0f, 1f, 0f, 0f)
        fun join(n: FloatArray) {
            val m = whole
            whole = floatArrayOf(
                m[0] * n[0] + m[2] * n[1], m[1] * n[0] + m[3] * n[1],
                m[0] * n[2] + m[2] * n[3], m[1] * n[2] + m[3] * n[3],
                m[0] * n[4] + m[2] * n[5] + m[4], m[1] * n[4] + m[3] * n[5] + m[5],
            )
        }
        for (step in Regex("(\\w+)\\(([^)]*)\\)").findAll(text)) {
            val n = step.groupValues[2].trim().split(Regex("[ ,]+")).map { it.toFloat() }
            when (step.groupValues[1]) {
                "translate" -> join(floatArrayOf(1f, 0f, 0f, 1f, n[0], n.getOrElse(1) { 0f }))
                "scale" -> join(floatArrayOf(n[0], 0f, 0f, n.getOrElse(1) { n[0] }, 0f, 0f))
                "rotate" -> {
                    val a = Math.toRadians(n[0].toDouble())
                    if (n.size == 3) join(floatArrayOf(1f, 0f, 0f, 1f, n[1], n[2]))
                    join(floatArrayOf(kotlin.math.cos(a).toFloat(), kotlin.math.sin(a).toFloat(), -kotlin.math.sin(a).toFloat(), kotlin.math.cos(a).toFloat(), 0f, 0f))
                    if (n.size == 3) join(floatArrayOf(1f, 0f, 0f, 1f, -n[1], -n[2]))
                }
                "matrix" -> join(n.toFloatArray())
            }
        }
        return Matrix().apply {
            this[0, 0] = whole[0]; this[0, 1] = whole[1]; this[1, 0] = whole[2]
            this[1, 1] = whole[3]; this[3, 0] = whole[4]; this[3, 1] = whole[5]
        }
    }
}

/**
 * A system symbol at a type size, as `Image(systemName:)` with a font of that
 * size: its box is a third larger than the type, which is where the iPhone's
 * drawings end up.
 */
@Composable
fun SymbolIcon(name: String, size: Dp, modifier: Modifier = Modifier, tint: Color = LocalInk.current) =
    Glyph(name, size * 1.3f, modifier, tint)

/** One of the app's own drawings (`bch-…`), fitted into a square of [side]. */
@Composable
fun Glyph(name: String, side: Dp, modifier: Modifier = Modifier, tint: Color = LocalInk.current) {
    val symbol = remember(name) { Symbols[name] }
    Spacer(modifier.size(side).drawBehind { symbol?.run { draw(tint) } })
}

/** The same with a width and a height of its own. */
@Composable
fun Glyph(name: String, width: Dp, height: Dp, modifier: Modifier = Modifier, tint: Color = LocalInk.current) {
    val symbol = remember(name) { Symbols[name] }
    Spacer(modifier.size(width, height).drawBehind { symbol?.run { draw(tint) } })
}
