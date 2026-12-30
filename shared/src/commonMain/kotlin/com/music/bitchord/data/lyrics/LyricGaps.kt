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

    /** With the breaks, the second voices under the lines they answer, and a capital at the start of each. */
    fun marked(lines: List<LyricLineDto>): List<LyricLineDto> = withBreaks(voiced(lines))

    /** Whether [kept], from an earlier time, is less than what [fresh] now makes of the same lyric. */
    fun outdated(kept: List<LyricLineDto>, fresh: List<LyricLineDto>): Boolean {
        fun said(lines: List<LyricLineDto>) = lines.filterNot { it.isGap }.map { it.text to it.background?.text }
        return kept.none { it.isGap } && fresh.any { it.isGap } || said(kept) != said(fresh)
    }

    private fun voiced(lines: List<LyricLineDto>): List<LyricLineDto> {
        val out = ArrayList<LyricLineDto>(lines.size)
        for (raw in lines) {
            val line = raw.withSecondVoice()
            val words = line.text.trim()
            // Nothing but a second voice: it belongs to the line it comes behind.
            if (line.background == null && words.length > 2 && words.startsWith('(') && words.indexOf(')') == words.lastIndex) {
                val last = out.lastOrNull()
                if (last != null && !last.isGap && last.background == null && line.timeMs - minOf(last.endMs, last.timeMs + longest(last.text)) <= 1_500L) {
                    out[out.lastIndex] = last.copy(background = line.copy(text = words.begun()))
                } else {
                    out += line.copy(text = words.drop(1).dropLast(1).trim().begun())
                }
                continue
            }
            out += if (line.isGap) line else line.copy(text = line.text.begun(), background = line.background?.let { it.copy(text = it.text.begun()) })
        }
        return out
    }

    /** With the words in brackets at its end underneath it, sung after the rest of it. */
    private fun LyricLineDto.withSecondVoice(): LyricLineDto {
        val parted = copy(text = text.trim().trimEnd('.', ',')).takeIf { it.text.endsWith(')') }?.splitTrailingBracket() ?: return this
        val answer = parted.background?.takeIf { background == null && words.isEmpty() } ?: return this
        val until = sungUntilMs?.takeIf { it > timeMs } ?: return parted
        val letters = { of: String -> of.count(Char::isLetterOrDigit).coerceAtLeast(1) }
        val from = timeMs + (until - timeMs) * letters(parted.text) / (letters(parted.text) + letters(answer.text))
        return parted.copy(sungUntilMs = from, background = answer.copy(timeMs = from, sungUntilMs = until))
    }

    /** A line begins with a capital, behind whatever mark it opens with. */
    private fun String.begun(): String {
        val at = indexOfFirst(Char::isLetterOrDigit)
        return if (at < 0) this else substring(0, at) + this[at].uppercaseChar() + substring(at + 1)
    }

    private fun withBreaks(lines: List<LyricLineDto>): List<LyricLineDto> {
        val out = ArrayList<LyricLineDto>(lines.size + 8)
        var sungUntil = 0L
        var reckoned = false
        for (line in lines) {
            if (line.isGap) continue
            val silence = line.timeMs - sungUntil
            if (silence >= if (reckoned) MIN_RECKONED_MS else MIN_GAP_MS) out += LyricLineDto(sungUntil, "")
            out += line
            val longest = line.timeMs + longest(line.text + line.background?.text.orEmpty())
            val stated = line.background?.endMs?.takeIf { it > line.timeMs } ?: line.sungUntilMs?.takeIf { it > line.timeMs }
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
