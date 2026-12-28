package com.bitchord.app.ui.player

import com.music.bitchord.data.lyrics.LyricAlignment
import com.music.bitchord.data.lyrics.LyricFocus
import com.music.bitchord.data.lyrics.LyricLineDto
import com.music.bitchord.data.lyrics.LyricWordDto

/** A word and when it is sung; [from] and [to] are its place in the line's text. */
class SungWord(val from: Int, val to: Int, val startMs: Long, val endMs: Long)

/** Words set as one text. */
class SungText(val text: String, val words: List<SungWord>)

class LyricRow(
    val id: Int, val gap: Boolean, val timed: Boolean, val secondVoice: Boolean, val rightToLeft: Boolean,
    val lead: SungText, val backing: SungText?, val timeMs: Long, val untilMs: Long,
)

data class LyricFocusState(val active: List<Int> = emptyList(), val lead: Int = 0, val gap: Int? = null)

/** A lyric made ready to be shown: its rows, and which of them is sung when. */
class LyricPage(val lines: List<LyricLineDto>) {
    val synced = LyricFocus.isSynced(lines)
    private val starts = starts(lines)
    val rows = lines.mapIndexed { i, line -> row(line, i, if (i + 1 < lines.size) starts[i + 1] else line.endMs) }
    val duet = lines.any { it.alignment == LyricAlignment.End }
    private val ends = lines.map { it.endMs }
    private val holds = lines.map { it.hasKnownEnd || it.background?.hasKnownEnd == true }

    private fun lastStarted(ms: Long, noGaps: Boolean = false): Int = starts.indices.lastOrNull { starts[it] <= ms && !(noGaps && rows[it].gap) } ?: -1
    private fun lead(latest: Int): Long = if (latest < 0 || latest + 1 >= starts.size) 350 else (starts[latest + 1] - ends[latest]).coerceIn(350, 500)

    fun focus(ms: Long): LyricFocusState {
        if (!synced || rows.isEmpty()) return LyricFocusState()
        val latest = lastStarted(ms)
        val active = (0..latest).filter { !rows[it].gap && (it == latest || holds[it] && ms < ends[it]) }
        val lead = active.firstOrNull() ?: lastStarted(ms + lead(latest), noGaps = true)
        return LyricFocusState(active, lead.coerceIn(0, rows.size - 1), latest.takeIf { it >= 0 && rows[it].gap })
    }

    /** When it is next worth looking again. */
    fun next(ms: Long): Long? {
        if (!synced) return null
        val ahead = ms + lead(lastStarted(ms))
        var next = Long.MAX_VALUE
        starts.firstOrNull { it > ahead }?.let { next = ms + it - ahead }
        for (i in starts.indices) {
            if (starts[i] > ms) next = minOf(next, starts[i])
            if (holds[i] && ends[i] > ms) next = minOf(next, ends[i])
            if (starts[i] > ms + 10_000) break
        }
        return next.takeIf { it != Long.MAX_VALUE }
    }

    private fun row(line: LyricLineDto, index: Int, until: Long): LyricRow {
        val lead: SungText; val backing: SungText?
        val background = line.background
        if (background != null && background.text.isNotEmpty()) {
            lead = set(line.words, line.text); backing = set(background.words, background.text.replace("(", "").replace(")", ""))
        } else {
            val (plain, behind) = split(line.text)
            val inside = behind(line.words.map { it.text })
            lead = set(line.words.filterIndexed { i, _ -> !inside[i] }, plain)
            backing = if (line.words.isEmpty()) behind?.let { SungText(it, emptyList()) } else set(line.words.filterIndexed { i, _ -> inside[i] }, "")
        }
        val timed = line.timeMs > 0 || line.sungUntilMs != null || line.words.any { it.startMs > 0 || it.endMs > 0 } || (background?.timeMs ?: 0) > 0 || index == 0 && synced
        return LyricRow(index, line.isGap, timed, line.alignment == LyricAlignment.End, rightToLeft(line.text),
            if (lead.text.isEmpty()) SungText("♪", emptyList()) else lead, backing?.takeIf { it.text.isNotEmpty() }, line.timeMs, until)
    }

    companion object {
        private fun starts(lines: List<LyricLineDto>): LongArray {
            val raw = lines.map { line -> if (line.timeMs != 0L) line.timeMs else line.words.minOfOrNull { it.startMs } ?: line.background?.words?.minOfOrNull { it.startMs } ?: 0L }
            val known = raw.indices.map { it == 0 || raw[it] > 0 }
            val out = raw.toLongArray()
            var before = 0; var i = 1
            while (i < raw.size) {
                if (known[i]) { before = i++; continue }
                var next = i
                while (next < raw.size && !known[next]) next++
                for (missing in i until next) out[missing] = if (next < raw.size) raw[before] + maxOf(raw[next] - raw[before], 0) * (missing - before) / (next - before) else raw[before] + 86_400_000L + missing - before
                i = next
            }
            return out
        }

        private fun set(words: List<LyricWordDto>, plain: String): SungText {
            if (words.isEmpty()) return SungText(plain, emptyList())
            val text = StringBuilder(); val out = ArrayList<SungWord>()
            for (word in words) {
                val said = word.text.replace("(", "").replace(")", "").trim()
                if (said.isEmpty()) continue
                if (text.isNotEmpty() && !joined(text, said)) text.append(' ')
                out += SungWord(text.length, text.length + said.length, word.startMs, word.endMs)
                text.append(said)
            }
            return SungText(text.toString(), out)
        }

        private fun unspaced(c: Char) = c in '\u3040'..'\u30ff' || c in '\u3400'..'\u4dbf' || c in '\u4e00'..'\u9fff' || c in '\uf900'..'\ufaff' || c in '\uff66'..'\uff9f' || c in '\u0e00'..'\u0eff' || c in '\u1000'..'\u109f' || c in '\u1780'..'\u17ff'
        private fun joined(left: CharSequence, right: String) = left.lastOrNull(Char::isLetter)?.let(::unspaced) == true && right.firstOrNull(Char::isLetter)?.let(::unspaced) == true

        /** Which words stand in brackets: they are sung behind the others. */
        private fun behind(words: List<String>): List<Boolean> {
            var depth = 0
            val inside = words.map { word ->
                val here = depth > 0 || word.trim().startsWith("(")
                for (c in word) { if (c == '(') depth++; if (c == ')') depth--; if (depth < 0) return words.map { false } }
                here
            }
            return if (depth != 0 || inside.all { it }) words.map { false } else inside
        }

        private fun split(text: String): Pair<String, String?> {
            var depth = 0; val lead = StringBuilder(); val behind = StringBuilder()
            for (c in text) when (c) {
                '(' -> { depth++; if (depth == 1 && behind.isNotEmpty()) behind.append(' ') }
                ')' -> { depth--; if (depth < 0) return text to null }
                else -> (if (depth > 0) behind else lead).append(c)
            }
            fun tidy(part: CharSequence) = part.split(' ').filter { it.isNotEmpty() }.joinToString(" ")
            val a = tidy(lead); val b = tidy(behind)
            return if (depth != 0 || b.isEmpty()) text to null else if (a.isEmpty()) b to null else a to b
        }

        fun rightToLeft(text: String): Boolean {
            val first = text.firstOrNull(Char::isLetter) ?: return false
            return Character.getDirectionality(first).let { it == Character.DIRECTIONALITY_RIGHT_TO_LEFT || it == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC }
        }
    }
}
