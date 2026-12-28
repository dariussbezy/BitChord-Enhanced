/*
 * BitChord Enhanced: has the shared engine plan the mix between two songs, by
 * the rules of the iPhone app: never two voices at once, no sound said twice,
 * nothing sung cut off, at most 25 seconds left out at either side, and the
 * next song never sped up unless the listener lets it.
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option)
 * any later version.
 */

package com.music.bitchord.enhanced

import android.util.Log
import com.music.bitchord.playback.smart.CurveWindow
import com.music.bitchord.playback.smart.DrawnLanes
import com.music.bitchord.playback.smart.EnergySample
import com.music.bitchord.playback.smart.MixCandidate
import com.music.bitchord.playback.smart.TrackAnalysis
import com.music.bitchord.playback.smart.TransitionPlan
import com.music.bitchord.playback.smart.TransitionStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.math.roundToInt

/** One side of the pair, as the player knows it. */
class MixSong(
    val id: String,
    /** Title and album: a podcast is not mixed. */
    val text: String,
    val durationSec: Double,
    val analysis: TrackAnalysis,
    /** The seconds each line of its timed lyric begins and ends, by turns. */
    val sung: DoubleArray = DoubleArray(0),
)

class MixDirector(private val scope: CoroutineScope, private val ask: (String, String) -> String = NativeCore::ask) {

    /** What a plan was made from. The analyses are told apart by identity: a better one is another object. */
    private class Asked(
        val out: MixSong,
        val into: MixSong,
        val maySpeedUp: Boolean,
        val freeJoins: Boolean,
    ) {
        fun same(other: Asked) = out.id == other.out.id && into.id == other.into.id &&
            out.analysis === other.out.analysis && into.analysis === other.into.analysis &&
            out.sung.contentEquals(other.out.sung) && into.sung.contentEquals(other.into.sung) &&
            abs(out.durationSec - other.out.durationSec) < 0.5 && abs(into.durationSec - other.into.durationSec) < 0.5 &&
            maySpeedUp == other.maySpeedUp && freeJoins == other.freeJoins
    }

    private class Made(val asked: Asked, val plan: TransitionPlan?, val notBefore: Double)

    @Volatile private var made: Made? = null
    private var asking: Asked? = null
    private var job: Job? = null

    /**
     * The plan for this pair, or null while it is being made: made once, off the
     * main thread, and again only when more is known of a song or the playhead
     * has gone past where the mix would have begun.
     */
    fun planFor(
        out: MixSong,
        into: MixSong,
        /** Nothing is planned before this second of the outgoing song. */
        notBeforeSec: Double,
        maySpeedUp: Boolean,
        freeJoins: Boolean = true,
    ): TransitionPlan? {
        val asked = Asked(out, into, maySpeedUp, freeJoins)
        val known = made?.takeIf { it.asked.same(asked) }
        // Asked for from further back, a mix that was given up may fit again.
        val stale = known != null && (
            (known.plan?.transitionStart ?: Double.MAX_VALUE) < notBeforeSec && known.notBefore < notBeforeSec - REPLAN_STEP_SEC ||
                notBeforeSec < known.notBefore - REPLAN_STEP_SEC
            )
        if ((known == null || stale) && (job?.isActive != true || asking?.same(asked) != true)) {
            job?.cancel()
            asking = asked
            job = scope.launch(Dispatchers.Default) {
                val plan = runCatching { read(ask("plan", json.encodeToString(request(asked, notBeforeSec)))) }
                    .onFailure { Log.w(TAG, "No plan for ${out.id} -> ${into.id}", it) }
                    .getOrNull()
                made = Made(asked, plan, notBeforeSec)
            }
        }
        return known?.plan
    }

    @Serializable
    private class Curve(val start: Double, val rate: Double, val values: FloatArray)

    @Serializable
    private class Cue(val time: Double, val score: Double, val kind: String)

    @Serializable
    private class Facts(
        val id: String,
        val text: String,
        val duration: Double,
        val bpm: Double,
        val beatInterval: Double,
        val beatConfidence: Double,
        val firstBeat: Double,
        val beats: List<Double>,
        val downbeats: List<Double>,
        val key: String,
        val keyConfidence: Double,
        val audibleStart: Double,
        val contentEnd: Double,
        val outroStart: Double,
        val mixIn: Double,
        val mixOut: Double,
        val mixInCues: List<Cue>,
        val mixOutCues: List<Cue>,
        val phrases: List<Double>,
        val energy: List<Double>,
        val lowEnergy: List<Double>,
        val voiceGuess: List<Double>,
        val voiceProbability: Double,
        val voices: List<Curve>,
        val sung: DoubleArray,
    )

    @Serializable
    private class Request(
        val outgoing: Facts,
        val incoming: Facts,
        val freeJoins: Boolean,
        val maySpeedUp: Boolean,
        val heardUntil: Double,
    )

    @Serializable
    private class Planned(
        val style: String,
        val reason: String,
        val start: Double,
        val end: Double,
        val cue: Double,
        val rate: Double,
        val beat: Double,
        val bassSwap: Double? = null,
        val lanes: List<FloatArray>,
    )

    private fun request(asked: Asked, notBefore: Double) =
        Request(facts(asked.out), facts(asked.into), asked.freeJoins, asked.maySpeedUp, notBefore.coerceAtLeast(0.0))

    private fun facts(song: MixSong): Facts {
        val a = song.analysis.takeIf { it.isUsable || it.vocalWindows.isNotEmpty() } ?: TrackAnalysis()
        return Facts(
            id = song.id,
            text = song.text,
            duration = song.durationSec.takeIf { it > 0 } ?: a.duration,
            bpm = a.bpm.sound(),
            beatInterval = a.beatInterval.sound(),
            beatConfidence = a.beatConfidence.sound(),
            firstBeat = a.firstBeat.sound(),
            beats = (a.headBeats?.beats.orEmpty() + a.tailBeats?.beats.orEmpty()).sorted(),
            downbeats = a.downbeats,
            key = a.key,
            keyConfidence = a.keyConfidence.sound(),
            audibleStart = a.audibleStartTime?.sound() ?: 0.0,
            contentEnd = a.contentEndTime.sound(),
            outroStart = a.outroStartTime.sound(),
            mixIn = a.mixInTime.sound(),
            mixOut = a.mixOutTime.sound(),
            mixInCues = a.mixInCandidates.map { it.cue() },
            mixOutCues = a.mixOutCandidates.map { it.cue() },
            phrases = a.phraseBoundaries,
            energy = a.energyCurve.flat(),
            lowEnergy = a.lowEnergyCurve.flat(),
            voiceGuess = a.vocalActivityMask.map { it.sound() },
            voiceProbability = a.vocalProbability.sound(),
            voices = a.vocalWindows.map { it.curve() },
            sung = song.sung,
        )
    }

    private fun Double.sound() = if (isFinite()) this else 0.0
    private fun MixCandidate.cue() = Cue(time.sound(), score.sound(), type)
    private fun List<EnergySample>.flat() = flatMap { listOf(it.time.sound(), it.energy.sound()) }
    private fun CurveWindow.curve() = Curve(startTime, frameRate, values)

    companion object {
        private const val TAG = "MixDirector"

        /** A plan the playhead has passed is made again this many seconds apart, not at every tick. */
        private const val REPLAN_STEP_SEC = 2.0

        private val json = Json { ignoreUnknownKeys = true }

        /** What the listener reads of a style in the stats. */
        private val NAMES = mapOf(
            "dj_blend" to "beat blend",
            "dj_filter" to "filter blend",
            "equal_power" to "crossfade",
            "gapless" to "gapless",
            "one_after_the_other" to "one after the other",
        )

        internal fun read(answer: String): TransitionPlan {
            val planned = json.decodeFromString<Planned>(answer)
            val fade = planned.end - planned.start
            val matched = planned.style == "dj_blend"
            return TransitionPlan(
                markerVisible = fade > 0.25 && planned.style != "gapless",
                reason = planned.reason,
                transitionStart = planned.start,
                transitionEnd = planned.end,
                fadeSeconds = fade,
                transitionStyle = when (planned.style) {
                    "dj_blend" -> TransitionStyle.DJ_BLEND
                    "dj_filter" -> TransitionStyle.DJ_FILTER
                    "gapless" -> TransitionStyle.GAPLESS
                    else -> TransitionStyle.EQUAL_POWER
                },
                incomingCueTime = planned.cue,
                incomingPlaybackRate = planned.rate,
                transitionBeats = if (planned.beat > 0) (fade / planned.beat).roundToInt() else 0,
                bassSwap = planned.bassSwap != null,
                beatSeconds = planned.beat,
                policyReasons = listOf(planned.reason),
                mixStyle = planned.style,
                mixStyleName = NAMES[planned.style] ?: planned.style,
                drawn = DrawnLanes(
                    moments = planned.lanes,
                    beatMatched = matched,
                    bassSwapAt = planned.bassSwap,
                    oneAfterTheOther = planned.style == "one_after_the_other",
                ),
            )
        }
    }
}
