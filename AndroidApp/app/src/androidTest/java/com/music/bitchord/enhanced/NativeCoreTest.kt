package com.music.bitchord.enhanced

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.music.bitchord.playback.smart.BeatSide
import com.music.bitchord.playback.smart.CurveWindow
import com.music.bitchord.playback.smart.EnergySample
import com.music.bitchord.playback.smart.TrackAnalysis
import com.music.bitchord.playback.smart.TransitionPlan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/** The engine as it is in the APK: that it loads, and that a pair goes in and a plan comes out. */
@RunWith(AndroidJUnit4::class)
class NativeCoreTest {

    private fun song(id: String, sung: ClosedFloatingPointRange<Double>): MixSong {
        val beats = (0 until 480).map { it * 0.5 }
        val rate = 44_100.0 / 1024
        fun heard(from: Double, to: Double) = CurveWindow(from, rate, FloatArray(((to - from) * rate).toInt()) { if (from + it / rate in sung) 0.7f else 0.03f })
        return MixSong(
            id, id, 240.0,
            TrackAnalysis(
                status = TrackAnalysis.STATUS_READY, trackId = id, duration = 240.0, bpm = 120.0, beatInterval = 0.5, beatConfidence = 0.8,
                downbeats = beats.filterIndexed { i, _ -> i % 4 == 0 }, contentEndTime = 240.0, outroStartTime = 215.0, mixOutTime = 232.0,
                energyCurve = (0 until 240).map { EnergySample(it.toDouble(), 0.8) },
                headBeats = BeatSide(beats.take(90), beats.take(90).filterIndexed { i, _ -> i % 4 == 0 }, 120.0, 0.8),
                tailBeats = BeatSide(beats.takeLast(130), beats.takeLast(130).filterIndexed { i, _ -> i % 4 == 0 }, 120.0, 0.8),
                vocalWindows = listOf(heard(0.0, 22.0), heard(21.0, 45.0), heard(172.0, 195.0), heard(194.0, 217.0), heard(216.0, 240.0)),
            ),
        )
    }

    @Test
    fun twoSongsAreMixedWhereNobodySings() {
        assertTrue("The library is not in the APK", NativeCore.available)
        val director = MixDirector(CoroutineScope(Dispatchers.Default))
        val (out, into) = song("a", 12.0..205.0) to song("b", 20.0..220.0)
        var plan: TransitionPlan? = null
        repeat(600) {
            plan = plan ?: director.planFor(out, into, 30.0, maySpeedUp = false)
            if (plan == null) Thread.sleep(50)
        }
        val made = plan ?: return fail("No plan came")
        assertTrue("${made.transitionStart}..${made.transitionEnd}: ${made.reason}", made.transitionStart >= 204.0 && made.transitionEnd > 214.0)
        assertTrue(made.incomingCueTime <= 25.5 && made.incomingPlaybackRate <= 1.0005)
        assertTrue(made.fadeMs > 5_000)
        assertEquals(129, made.drawn!!.moments.size)
    }

    @Test
    fun aRefusalIsAnException() {
        try {
            NativeCore.ask("nothing like this")
            fail("It was answered")
        } catch (e: RuntimeException) {
            assertTrue(e.message.orEmpty().contains("nothing like this"))
        }
        assertEquals("null", NativeCore.ask("writing"))
    }
}
