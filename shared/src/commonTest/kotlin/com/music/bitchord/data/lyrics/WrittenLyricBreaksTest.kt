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

    @Test fun aSecondVoiceStandsUnderItsLine() {
        val said = WrittenLyricBreaks.marked(listOf(line(1_000, 5_000, "că viața mea (e a noastră)"), line(5_500, 7_000, "(wow)"), line(7_200, 9_000, "te iubesc (mult) de tot"), line(9_100, 9_600, "(hei)"), line(30_000, 31_000, "(oh)")))
        assertEquals(listOf("Că viața mea", "Wow", "Te iubesc (mult) de tot", "", "Oh"), said.map { it.text })
        assertEquals(listOf("(E a noastră)", null, "(Hei)", null, null), said.map { it.background?.text })
        assertEquals(true, said[0].background!!.timeMs in 2_500..4_000); assertEquals(5_000L, said[0].endMs); assertEquals(said[0].background!!.timeMs, said[0].sungUntilMs)
    }

    @Test fun whatWasKeptBeforeIsSeenToBeOld() {
        val raw = listOf(line(1_000, 5_000, "că viața mea (e a noastră)"), line(5_500, 7_000, "Da"))
        val fresh = WrittenLyricBreaks.marked(raw)
        assertEquals(true, WrittenLyricBreaks.outdated(raw, fresh)); assertEquals(false, WrittenLyricBreaks.outdated(fresh, fresh))
    }

    @Test fun nothingIsMarkedTwice() {
        val once = WrittenLyricBreaks.marked(listOf(line(12_000, 15_000), line(31_000, 34_000)))
        assertEquals(once, WrittenLyricBreaks.marked(once)); assertEquals(emptyList(), WrittenLyricBreaks.marked(emptyList()))
    }
}
