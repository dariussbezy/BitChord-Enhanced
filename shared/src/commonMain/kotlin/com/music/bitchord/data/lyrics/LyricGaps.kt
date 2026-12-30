package com.music.bitchord.data.lyrics

/** Shorter instrumental breaks aren't worth interrupting the line for. */
internal const val MIN_GAP_MS = 4_000L

/**
 * Marks the instrumental stretches with blank lines, the way an LRC file
 * marks them with a bare timestamp.
 */
internal fun List<LyricLineDto>.withInstrumentalGaps(): List<LyricLineDto> {
    if (isEmpty()) return this
    val out = ArrayList<LyricLineDto>(size + 4)
    if (first().timeMs >= MIN_GAP_MS) out += LyricLineDto(0L, "")
    forEachIndexed { index, line ->
        out += line
        val next = getOrNull(index + 1) ?: return@forEachIndexed
        if (!line.hasKnownEnd) return@forEachIndexed
        val silence = next.timeMs - line.endMs
        if (silence >= MIN_GAP_MS && line.endMs > line.timeMs) out += LyricLineDto(line.endMs, "")
    }
    return out
}

/**
 * The breaks in a lyric that a service wrote down by ear.
 *
 * Such a service says when a line ends, but some let a line last until the
 * next one begins, through whatever is played between them. A line is not held
 * to be sung for longer than its words can take, slowly.
 */
object WrittenLyricBreaks {
    /** Where an end is only reckoned, a break has to be plain to see. */
    private const val MIN_RECKONED_MS = 6_000L

    fun marked(lines: List<LyricLineDto>): List<LyricLineDto> {
        val out = ArrayList<LyricLineDto>(lines.size + 8)
        var sungUntil = 0L
        var reckoned = false
        for (line in lines) {
            if (line.isGap) continue
            val silence = line.timeMs - sungUntil
            if (silence >= if (reckoned) MIN_RECKONED_MS else MIN_GAP_MS) out += LyricLineDto(sungUntil, "")
            out += line
            val longest = line.timeMs + longest(line.text)
            val stated = line.sungUntilMs?.takeIf { it > line.timeMs }
            val end = minOf(stated ?: longest, longest)
            // A second voice may go on under the lines after it.
            if (end >= sungUntil) { sungUntil = end; reckoned = stated == null || stated > longest }
        }
        return out
    }

    private fun longest(text: String): Long = 1_500L + text.sumOf { letter ->
        when {
            !letter.isLetterOrDigit() -> 0L
            // A sign that is a syllable, or more than one.
            letter.code in 0x3040..0x30FF || letter.code in 0x3400..0x9FFF || letter.code in 0xAC00..0xD7AF -> 700L
            else -> 230L
        }
    }
}
