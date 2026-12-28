package com.music.bitchord.enhanced

import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.playback.smart.DrawnLanes
import com.music.bitchord.playback.smart.TrackAnalysis
import com.music.bitchord.playback.smart.TransitionStyle
import com.music.bitchord.ui.player.FeaturePlace
import com.music.bitchord.ui.player.PlayerFeature
import com.music.bitchord.ui.player.PlayerLook
import com.music.bitchord.ui.player.PlayerPreset
import com.music.bitchord.ui.player.PlayerSwitch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class EnhancedTest {

    private val answer = """{"style":"dj_blend","reason":"one tempo","start":200.0,"end":212.0,"cue":4.5,"rate":0.99,"beat":0.5,
        "bassSwap":0.6,"glide":8.0,"lanes":[[0.0,1.0,20000.0,20.0,20000.0,300.0],[1.0,0.0,2000.0,120.0,20000.0,20.0]]}"""

    private fun song(id: String, analysis: TrackAnalysis = TrackAnalysis()) = MixSong(id, id, 230.0, analysis)

    private fun <T : Any> waitFor(what: () -> T?): T {
        repeat(200) {
            what()?.let { return it }
            Thread.sleep(10)
        }
        throw AssertionError("It never came")
    }

    @Test
    fun `a plan arrives as the engine wrote it`() {
        val plan = MixDirector.read(answer)
        assertEquals(TransitionStyle.DJ_BLEND, plan.transitionStyle)
        assertEquals(12_000L, plan.fadeMs)
        assertEquals(24, plan.transitionBeats)
        assertTrue(plan.markerVisible)
        val lanes = plan.drawn!!
        assertTrue(lanes.beatMatched)
        assertEquals(0.5f, lanes.value(DrawnLanes.IN_GAIN, 0.5), 1e-4f)
        assertEquals(1f, lanes.value(DrawnLanes.OUT_GAIN, -1.0), 0f)
        assertEquals(20f, lanes.value(DrawnLanes.IN_HIGH_PASS, 1.0), 0f)
    }

    @Test
    fun `a pair is planned once, and again only when something new is known`() {
        val asked = AtomicInteger()
        val director = MixDirector(CoroutineScope(Dispatchers.Default)) { _, body ->
            asked.incrementAndGet()
            assertTrue(body.contains("\"heardUntil\""))
            answer
        }
        val (a, b) = song("a") to song("b")
        assertNull(director.planFor(a, b, 10.0, maySpeedUp = false))
        waitFor { director.planFor(a, b, 10.0, maySpeedUp = false) }
        // The playhead moves on, and nothing is asked again.
        for (second in 11..190) director.planFor(a, b, second.toDouble(), maySpeedUp = false)
        assertEquals(1, asked.get())
        // Past the beginning of the mix it is laid out anew.
        waitFor { director.planFor(a, b, 205.0, maySpeedUp = false).takeIf { asked.get() == 2 } }
        // And so it is when a song was listened to.
        val heard = song("b", TrackAnalysis(trackId = "b"))
        waitFor { director.planFor(a, heard, 205.0, maySpeedUp = false).takeIf { asked.get() == 3 } }
    }

    @Test
    fun `lines are sung until they end, or until the next begins`() {
        val lines = listOf(
            LyricLine(1_000, "one", sungUntilMs = 3_000),
            LyricLine(4_000, ""),
            LyricLine(9_000, "two"),
            LyricLine(12_000, "three"),
        )
        assertArrayEquals(doubleArrayOf(1.0, 3.0, 9.0, 12.0, 12.0, 18.0), SungLines.spans(lines), 1e-9)
        assertEquals(0, SungLines.spans(listOf(LyricLine(0, "no"), LyricLine(0, "times"))).size)
    }

    @Test
    fun `songs in the listener's language climb a little and no further`() {
        val rows = listOf("top", "a", "b", "c", "d", "ro", "e")
        val lifted = MusicLanguages.lift(rows, movable = { it != "top" }) { if (it == "ro") 3 else 0 }
        assertEquals(listOf("top", "a", "ro", "b", "c", "d", "e"), lifted)
        assertEquals("Când vii", MusicLanguages.words("Când vii (Official Video)"))
        assertEquals("candvii", MusicLanguages.plain("Când vii!"))
    }

    @Test
    fun `clean has nothing on the player and every preset is known again`() {
        val clean = PlayerLook()
        assertEquals(PlayerPreset.CLEAN, clean.preset)
        assertTrue(PlayerFeature.entries.none(clean::onPlayer))
        assertFalse(clean.on(PlayerSwitch.SPEEDS_UP))
        for (preset in PlayerPreset.entries) assertEquals(preset, clean.with(preset).preset)
        val own = clean.put(PlayerFeature.TRANSLATE, FeaturePlace.PLAYER)
        assertNull(own.preset)
        // A preset leaves the listener's own switches alone.
        assertFalse(own.set(PlayerSwitch.EXPLORE_TAB, false).with(PlayerPreset.ORIGINAL).on(PlayerSwitch.EXPLORE_TAB))
        for (feature in PlayerFeature.entries) assertTrue(feature.clean in feature.places && feature.original in feature.places)
    }

    @Test
    fun `what is in brackets is the second voice`() {
        val lyric = WrittenLyrics.lyric(listOf(WrittenLyrics.Line(1_000, 4_000, "Mia mia mia mi amor (mi amor)"), WrittenLyrics.Line(5_000, 6_000, " ")))
        assertEquals("Mia mia mia mi amor", lyric.first { it.text.isNotEmpty() }.text)
        assertEquals("(mi amor)", lyric.first { it.text.isNotEmpty() }.background?.text)
    }
}
