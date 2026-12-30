package com.music.bitchord.data.lyrics

import kotlin.test.Test
import kotlin.test.assertEquals

class WrittenLyricBreaksTest {
    private fun line(from: Long, until: Long?, text: String = "And I will always love you") = LyricLineDto(from, text, sungUntilMs = until)
    private fun breaks(vararg lines: LyricLineDto) = WrittenLyricBreaks.marked(lines.toList()).filter { it.isGap }.map { it.timeMs }

    @Test fun theIntroAndEveryLongRestAreMarked() =
        assertEquals(listOf(0L, 19_000L), breaks(line(12_000, 15_000), line(15_500, 19_000), line(31_000, 34_000), line(36_500, 39_000)))

    @Test fun aLineSaidToLastThroughTheSoloIsNotSungAllThatTime() {
        val found = breaks(line(1_000, 30_000), line(30_000, 34_000))
        assertEquals(1, found.size); assertEquals(true, found[0] in 5_000..9_000)
        // A held note is no solo.
        assertEquals(emptyList(), breaks(line(1_000, 11_000), line(11_000, 14_000)))
    }

    @Test fun aSecondVoiceGoingOnIsNoBreak() = assertEquals(emptyList(), breaks(line(500, 12_000, "And I will always love you, and I will always love you"), line(2_000, 3_000, "ooh"), line(12_500, 15_000)))

    @Test fun nothingIsMarkedTwice() {
        val once = WrittenLyricBreaks.marked(listOf(line(12_000, 15_000), line(31_000, 34_000)))
        assertEquals(once, WrittenLyricBreaks.marked(once)); assertEquals(emptyList(), WrittenLyricBreaks.marked(emptyList()))
    }
}
