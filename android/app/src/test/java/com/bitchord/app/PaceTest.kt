package com.bitchord.app

import com.bitchord.app.player.LyricFitter
import com.music.bitchord.data.lyrics.LyricLineDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Words lit by the song's pace until they are heard. The numbers are the iPhone's. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class PaceTest {
    @Test fun words() = assertEquals(
        listOf(5L, 9L, 5L, 7L, 4L, 3L, 6L, 9L, 3L, 1L),
        listOf("love", "Beautiful", "mama", "iubire", "strâng", "ночь", "любовь", "사랑해", "愛", "1999").map(LyricFitter::sungLength),
    )

    @Test fun lines() {
        val lines = LyricFitter.filled(listOf(9000L to "Nu te lasă mama ta", 11000L to "Că te ia de lângă ea", 13000L to "Și îți fură inima", 15000L to "Ultima linie de aici", 30000L to "Gata")
            .map { (at, text) -> LyricLineDto(timeMs = at, text = text) })
        assertTrue(lines.take(4).all { it.words.isNotEmpty() && it.words.first().startMs == it.timeMs })
        assertTrue(lines.take(3).zip(lines.drop(1)).all { (a, b) -> a.words.last().endMs <= b.timeMs })
        // A second voice is said after the line it answers, and before the next one is over.
        val two = LyricFitter.filled(lines.map { it.copy(words = emptyList(), sungUntilMs = null, background = LyricLineDto(it.timeMs, "(e a noastră)")) })
        for ((line, next) in two.take(3).zip(two.drop(1))) {
            val answer = line.background!!
            assertEquals(3, answer.words.size); assertTrue(answer.words.first().startMs > line.words.first().startMs && answer.words.last().endMs <= next.words.first().startMs + 200)
        }
        // Not heard yet: a little later than it says, and still over before the next line.
        val came = LyricFitter.filled(lines.map { it.copy(words = emptyList(), sungUntilMs = null) }, unheard = true)
        assertTrue(came.take(4).all { it.words.first().startMs == it.timeMs + 180 })
        assertTrue(came.take(3).zip(came.drop(1)).all { (a, b) -> a.words.last().endMs <= b.timeMs })
    }
}
