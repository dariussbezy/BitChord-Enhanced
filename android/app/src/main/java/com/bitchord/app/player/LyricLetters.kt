package com.bitchord.app.player

import android.os.Build
import java.text.BreakIterator
import java.text.Normalizer

/** The letters the word timing model tells apart, found by how a word is written. */
class LyricAlphabet(tokens: List<String>) {
    /** Between words, however the model writes that. */
    val gap: List<Int>
    private val exact = HashMap<Int, Int>()
    private val family = HashMap<Int, MutableList<Int>>()

    init {
        val between = ArrayList<Int>()
        tokens.forEachIndexed { column, token ->
            if (token == " " || token == "▁") { between += column; return@forEachIndexed }
            if (token.isEmpty() || token.codePointCount(0, token.length) != 1) return@forEachIndexed
            val letter = token.codePointAt(0)
            if (!isLetter(letter)) return@forEachIndexed
            exact[letter] = column
            family.getOrPut(base(letter)) { ArrayList() } += column
        }
        gap = between
    }

    /** Each letter as the columns that may stand for it: with an accent or without, large or small. */
    fun letters(of: String): List<List<Int>> {
        val known = points(Normalizer.normalize(of, Normalizer.Form.NFKC)).mapNotNull(::columns)
        if (known.isNotEmpty()) return known
        if (Build.VERSION.SDK_INT < 29 || points(of).none(::isLetter)) return emptyList()
        return points(latin(of)).mapNotNull(::columns)
    }

    private fun columns(letter: Int): List<Int>? = if (!isLetter(letter)) null else family[base(letter)] ?: exact[letter]?.let { listOf(it) }

    companion object {
        const val SILENCE = 0

        internal fun points(text: String): List<Int> = text.codePoints().toArray().toList()

        @androidx.annotation.RequiresApi(29)
        private fun latin(text: String): String = android.icu.text.Transliterator.getInstance("Any-Latin").transliterate(text)

        private fun isLetter(point: Int) = when (Character.getType(point).toByte()) {
            Character.UPPERCASE_LETTER, Character.LOWERCASE_LETTER, Character.TITLECASE_LETTER, Character.MODIFIER_LETTER, Character.OTHER_LETTER,
            Character.COMBINING_SPACING_MARK, Character.NON_SPACING_MARK -> true
            else -> false
        }

        private fun base(point: Int): Int {
            val lower = Character.toLowerCase(point)
            return when (lower) {
                in 0x41..0x24F, in 0x1E00..0x1EFF, in 0x370..0x3FF, in 0x1F00..0x1FFF -> Normalizer.normalize(String(Character.toChars(lower)), Normalizer.Form.NFD).codePointAt(0)
                in 0xAC00..0xD7A3 -> lower - (lower - 0xAC00) % 28
                else -> lower
            }
        }
    }
}

/** A lyric laid out for the fit: every letter, whose word it is in, and whose line that is in. */
class LyricLetters private constructor(val lines: List<Line>, val columns: List<List<Int>>, val letters: List<UInt>, val letterWords: List<UInt>, val wordLines: List<UInt>) {
    class Line(val index: Int, val background: Boolean, val startMs: Long, val words: List<String>)

    val saysWhen: Boolean get() = lines.all { it.startMs >= 0 }

    fun only(range: IntRange): LyricLetters {
        val words = wordLines.indices.filter { wordLines[it].toInt() in range }
        val first = words.firstOrNull() ?: 0
        val last = first + words.size
        val kept = letters.indices.filter { letterWords[it].toInt() in first until last }
        return LyricLetters(lines.slice(range), columns, kept.map { letters[it] }, kept.map { letterWords[it] - first.toUInt() }, words.map { wordLines[it] - range.first.toUInt() })
    }

    companion object {
        fun of(source: List<Line>, alphabet: LyricAlphabet): LyricLetters {
            val columns = arrayListOf(listOf(LyricAlphabet.SILENCE), alphabet.gap)
            val known = HashMap<List<Int>, UInt>()
            val lines = ArrayList<Line>(); val letters = ArrayList<UInt>(); val letterWords = ArrayList<UInt>(); val wordLines = ArrayList<UInt>()
            for (line in source) {
                if (line.words.isEmpty()) continue
                for (word in line.words) {
                    for (letter in alphabet.letters(word)) {
                        letters += known.getOrPut(letter) { columns += letter; (columns.size - 1).toUInt() }
                        letterWords += wordLines.size.toUInt()
                    }
                    wordLines += lines.size.toUInt()
                }
                lines += line
            }
            return LyricLetters(lines, columns, letters, letterWords, wordLines)
        }

        /** The words of a line, with those of languages that leave no space told apart. */
        fun words(text: String): List<String> = text.split(Regex("\\s+")).filter { it.isNotEmpty() }.flatMap { word ->
            val points = LyricAlphabet.points(word)
            if (points.none(::isUnspaced)) return@flatMap listOf(word)
            if (points.any(::isGrouped)) return@flatMap dictionary(word)
            val out = ArrayList<String>()
            var open = false
            for (point in points) {
                val one = String(Character.toChars(point))
                val trails = one in TRAILING
                val mark = Character.getType(point).toByte().let { it == Character.NON_SPACING_MARK || it == Character.COMBINING_SPACING_MARK }
                if ((trails || mark) && out.isNotEmpty()) out[out.lastIndex] += one
                else if (isUnspaced(point) && !trails) { out += one; open = false }
                else if (out.isEmpty() || Character.isLetterOrDigit(point) && !open) { out += one; open = true }
                else out[out.lastIndex] += one
            }
            out
        }

        private const val TRAILING = "ぁぃぅぇぉっゃゅょゎァィゥェォッャュョヮー々"

        fun isUnspaced(point: Int) = point in 0x3040..0x30FF || point in 0x3400..0x4DBF || point in 0x4E00..0x9FFF || point in 0xF900..0xFAFF || point in 0xFF66..0xFF9F || isGrouped(point)
        fun isSyllable(point: Int) = point in 0x3040..0x30FF || point in 0x3400..0x4DBF || point in 0x4E00..0x9FFF || point in 0xAC00..0xD7A3 || point in 0xF900..0xFAFF
        private fun isGrouped(point: Int) = point in 0x0E00..0x0EFF || point in 0x1000..0x109F || point in 0x1780..0x17FF

        private fun dictionary(text: String): List<String> {
            val breaks = BreakIterator.getWordInstance().apply { setText(text) }
            val out = ArrayList<String>()
            var from = breaks.first()
            while (true) {
                val until = breaks.next()
                if (until == BreakIterator.DONE) break
                val piece = text.substring(from, until)
                if (out.isEmpty() || piece.any { it.isLetterOrDigit() }) out += piece else out[out.lastIndex] += piece
                from = until
            }
            return out.ifEmpty { listOf(text) }
        }
    }
}
