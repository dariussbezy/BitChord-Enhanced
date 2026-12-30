package com.bitchord.app.player

import com.bitchord.nativecore.LyricFitRec
import com.bitchord.nativecore.LyricRestRec
import com.bitchord.nativecore.LyricWordFitRec
import com.bitchord.nativecore.fitLyrics
import com.music.bitchord.data.lyrics.LyricLineDto
import com.music.bitchord.data.lyrics.LyricWordDto
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/** How many of the lines that lack them were given the times of their words. */
data class LyricCoverage(val timed: Int, val total: Int, val anotherSong: Boolean = false)

/**
 * Turns what [LyricListener] hears into times for the words of a lyric, and says
 * which of them to believe. The same steps and the same limits as on the iPhone,
 * where they were measured on songs with known times.
 */
object LyricFitter {
    class Outcome(val lines: List<LyricLineDto>, val coverage: LyricCoverage, val note: String)

    /** How well, per letter, a line must be heard to be believed. */
    private const val HEARD_GUIDED = -7f
    private const val HEARD_ALONE = -3.5f
    private const val HEARD_AROUND = -2.7f
    private const val HEARD_EARLY = -5f
    private const val SUNG_GAIN = 0.35f
    private const val PLAIN_GAIN = 0.8f
    private const val EDITION_MS = 90L
    private const val LEAD_MS = 40L
    private const val SHORTEST_BREAK_MS = 3_000L
    private const val EARLY_SUPPORT = 0.6f
    /** Times written down by hand never agree to the letter; four lines saying the same is no chance. */
    private const val LOOSE_SUPPORT = 0.35f
    private const val LOOSE_LINES = 4
    /** How much later than it says a line is sung, before the song was heard: of 27 songs, 23 had come with lines too early. */
    private const val UNHEARD_MS = 180L
    private const val REACH_MS = 13_000L

    fun needsWords(line: LyricLineDto): Boolean = !line.isGap && line.words.isEmpty() &&
        (line.text.split(Regex("\\s+")).count { it.isNotEmpty() } >= 2 || LyricAlphabet.points(line.text).count(LyricLetters::isUnspaced) >= 2)

    private fun found(sure: Int, of: Int, gain: Float?, share: Double): Boolean =
        if (sure >= of * share) (gain ?: 1f) >= SUNG_GAIN else sure >= 6 && sure * 4 >= of && (gain ?: 0f) >= PLAIN_GAIN

    suspend fun fit(
        lines: List<LyricLineDto>, song: String?, seconds: Double, from: Double = 0.0, soon: Boolean, closely: Boolean = false, decode: LyricListener.Decode,
        playhead: (suspend () -> Double)? = null, early: suspend (List<LyricLineDto>) -> Unit = {},
    ): Outcome? {
        val alphabet = LyricListener.letters() ?: return null
        val letters = LyricLetters.of(slots(lines), alphabet)
        if (letters.letters.size < 12) return null
        val began = System.currentTimeMillis()
        fun took() = ", in %.1f s".format((System.currentTimeMillis() - began) / 1000.0)
        if (!closely) check(lines, letters, song, seconds, from, soon, decode)?.let { return Outcome(it.lines, it.coverage, it.note + took()) }
        coroutineContext.ensureActive()
        val starts = if (letters.saysWhen && !closely) letters.lines.map { it.startMs }.filter { it >= 0 }.sorted() else emptyList()
        val hearing = LyricListener.hear(
            letters.columns, song, seconds, from, whole = soon && !letters.saysWhen, soon = soon, ear = if (closely) LyricListener.CLOSE else LyricListener.QUICK,
            silent = { silent(it, starts) }, decode = decode, playhead = playhead,
        ) { some, range ->
            if (!soon) return@hear true
            val (known, fit) = trusted(letters, some, range) ?: return@hear false.also { Log.note("lyrics: ${range.first}-${range.last + 1} s do not say enough by themselves") }
            val outcome = timed(lines, known, fit, range, closely)
            Log.note("lyrics: words for ${range.first}-${range.last + 1} s ready" + took())
            early(outcome.lines)
            true
        } ?: return null
        coroutineContext.ensureActive()
        var fit = place(letters, hearing, 0)
        if (fit?.guided != true && starts.isNotEmpty() && (0 until seconds.toInt() step LyricListener.QUICK.step).any { silent(it until it + LyricListener.QUICK.step, starts) }) {
            // The line times that said where nobody sings are not this recording's.
            val all = LyricListener.hear(letters.columns, song, seconds, from, soon = soon, decode = decode, playhead = playhead) ?: return null
            fit = place(letters, all, 0)
        }
        return fit?.let { made -> (anotherSong(lines, letters, made, seconds) ?: timed(lines, letters, made, closely = closely)).let { Outcome(it.lines, it.coverage, it.note + took()) } }
    }

    fun silent(seconds: IntRange, starts: List<Long>): Boolean {
        if (starts.size < 8) return false
        val from = seconds.first * 1000L - 20_000; val until = (seconds.last + 1) * 1000L + REACH_MS
        return starts.none { it in from..until }
    }

    /** Hears the beginning of the next song. False where that was enough to go by. */
    suspend fun prepare(lines: List<LyricLineDto>, song: String, seconds: Double, decode: LyricListener.Decode): Boolean {
        if (lines.none(::needsWords)) return false
        val letters = LyricLetters.of(slots(lines), LyricListener.letters() ?: return false)
        if (letters.letters.size < 12) return false
        if (!letters.saysWhen) return true
        val hearing = LyricListener.hear(letters.columns, song, 0, seconds, soon = true, gently = true, decode = decode) ?: return false
        val opening = 0 until min(LyricListener.QUICK.step, kotlin.math.ceil(seconds).toInt())
        return linesSung(letters, opening).count() >= 3 && trusted(letters, hearing, opening) == null
    }

    private suspend fun trusted(letters: LyricLetters, hearing: LyricListener.Hearing, seconds: IntRange): Pair<LyricLetters, LyricFitRec>? {
        val timed = letters.saysWhen
        if (!timed && seconds.first != 0) return null
        val some = (if (timed) near(letters, seconds) else letters) ?: return null
        val fit = place(some, hearing, seconds.first, timed, true) ?: return null
        val (words, sure) = heard(some, fit, HEARD_EARLY)
        val here = some.lines.indices.filter { slot -> words[slot].any { it.startMs >= 0 } }
        val clear = here.count { sure[it] }
        val enough = if (timed) fit.guided && (fit.support >= EARLY_SUPPORT && here.size >= 3 && clear * 2 >= here.size || fit.support >= LOOSE_SUPPORT && Math.round(fit.support * here.size) >= LOOSE_LINES)
            else here.size >= 3 && found(clear, here.size, fit.gain, 0.6)
        return if (enough) some to fit else null
    }

    /** A lyric whose words come with times is listened to in two places only. */
    private suspend fun check(lines: List<LyricLineDto>, letters: LyricLetters, song: String?, length: Double, start: Double, soon: Boolean, decode: LyricListener.Decode): Outcome? {
        if (lines.any(::needsWords)) return null
        val step = LyricListener.QUICK.step
        val seconds = kotlin.math.ceil(length).toInt()
        val windows = (0 until seconds step step).map { from -> (from until min(seconds, from + step)).let { it to wordsSung(letters, it) } }
        val full = windows.indices.filter { windows[it].second >= 40 }
        val here = start.toInt() / step
        val one = full.firstOrNull { it >= here } ?: full.firstOrNull() ?: return null
        val two = full.lastOrNull { it >= one + 2 } ?: full.firstOrNull { it + 2 <= one } ?: return null
        val shifts = ArrayList<Long>()
        for (window in listOf(one, two)) {
            val range = windows[window].first
            val some = near(letters, range) ?: return null
            val hearing = LyricListener.hear(some.columns, song, window, length, soon, gently = window != here, decode = decode) ?: return null
            val fit = place(some, hearing, range.first, true, true)?.takeIf { it.guided } ?: return null
            shifts += agreed(lines, some, fit) ?: return null
        }
        if (abs(shifts[0] - shifts[1]) > EDITION_MS) return null
        val shift = (shifts[0] + shifts[1]) / 2
        val moved = abs(shift) >= EDITION_MS
        return Outcome(if (moved) lines.map { line -> moved(line, shift, line.background?.let { moved(it, shift, null) }) } else lines, LyricCoverage(0, 0),
            "the provider's words checked" + if (moved) ", moved $shift ms" else "")
    }

    private suspend fun place(letters: LyricLetters, hearing: LyricListener.Hearing, start: Int, openStart: Boolean = false, openEnd: Boolean = false): LyricFitRec? = withContext(Dispatchers.Default) {
        val shift = start * 1000L
        val fit = fitLyrics(hearing.values, hearing.columns.toUInt(), hearing.frameMs, letters.letters, letters.letterWords, letters.wordLines,
            letters.lines.mapIndexed { slot, line -> if (line.startMs < 0 || shares(letters, slot)) -1 else max(0, line.startMs - shift) }, openStart, openEnd)
        if (shift > 0 && fit != null) {
            fit.rests = fit.rests.filter { it.startMs > 0 }.map { LyricRestRec(it.startMs + shift, it.endMs + shift) }
            fit.words = fit.words.map { if (it.startMs < 0) it else LyricWordFitRec(it.startMs + shift, it.endMs + shift, it.confidence) }
        }
        fit
    }

    /** A second voice that came with the time of the line it answers, and none of its own: it is sung somewhere after it. */
    private fun shares(letters: LyricLetters, slot: Int): Boolean = letters.lines[slot].background && slot > 0 && letters.lines[slot - 1].startMs == letters.lines[slot].startMs

    private fun near(letters: LyricLetters, seconds: IntRange): LyricLetters? {
        if (!letters.saysWhen) return null
        val first = letters.lines.indexOfFirst { it.startMs >= seconds.first * 1000L - REACH_MS }
        val last = letters.lines.indexOfLast { it.startMs <= (seconds.last + 1) * 1000L + REACH_MS }
        return if (first < 0 || last - first < 2) null else letters.only(first..last)
    }

    private fun linesSung(letters: LyricLetters, seconds: IntRange): IntRange {
        val from = if (seconds.first == 0) 0L else (seconds.first + 1) * 1000L
        val first = if (letters.saysWhen) letters.lines.indexOfFirst { it.startMs >= from } else -1
        if (first < 0) return IntRange.EMPTY
        val last = letters.lines.indexOfFirst { it.startMs > seconds.last * 1000L }.let { if (it < 0) letters.lines.size else it } - 1
        return first until max(first, last)
    }

    private fun wordsSung(letters: LyricLetters, seconds: IntRange): Int = linesSung(letters, seconds).let { inside -> if (inside.count() >= 3) inside.sumOf { letters.lines[it].words.size } else 0 }

    private fun slots(lines: List<LyricLineDto>): List<LyricLetters.Line> {
        val timed = lines.any { it.timeMs > 0 }
        return lines.flatMapIndexed { index, line ->
            if (line.isGap) return@flatMapIndexed emptyList()
            fun slot(part: LyricLineDto, background: Boolean): LyricLetters.Line {
                val start = part.words.firstOrNull()?.startMs ?: if (part.timeMs > 0) part.timeMs else line.timeMs
                return LyricLetters.Line(index, background, if (timed && (start > 0 || index == 0)) start else -1, if (part.words.isEmpty()) LyricLetters.words(part.text) else part.words.map { it.text })
            }
            listOfNotNull(slot(line, false), line.background?.let { slot(it, true) })
        }
    }

    private class Heard(val words: List<MutableList<LyricWordFitRec>>, val sure: BooleanArray) { operator fun component1() = words; operator fun component2() = sure }

    private fun heard(letters: LyricLetters, fit: LyricFitRec, asked: Float? = null, closely: Boolean = false): Heard {
        val words = List(letters.lines.size) { ArrayList<LyricWordFitRec>() }
        letters.wordLines.forEachIndexed { index, line -> words[line.toInt()] += fit.words[index] }
        val scores = letters.lines.mapIndexed { slot, line ->
            // A syllable stands for several letters and is heard less surely.
            val room = if (line.words.any { word -> LyricAlphabet.points(word).any(LyricLetters::isSyllable) }) 1.6f else 1f
            val known = words[slot].map { it.confidence }.filter { !it.isNaN() }
            if (known.isEmpty() || words[slot].any { it.startMs < 0 }) null else known.sum() / known.size / room
        }
        val least = max(if (fit.guided) (if (closely) HEARD_EARLY else HEARD_GUIDED) else HEARD_ALONE + if (closely) 0.5f else 0f, asked ?: Float.NEGATIVE_INFINITY)
        val sure = BooleanArray(scores.size) { slot -> scores[slot]?.let { it >= least } ?: false }
        if (!fit.guided) {
            val sung = scores.indices.filter { scores[it] != null }
            sung.forEachIndexed { place, slot ->
                val around = sung.subList(max(0, place - 2), min(sung.size, place + 3)).mapNotNull { scores[it] }
                if (around.sum() / around.size < HEARD_AROUND + if (closely) 0.3f else 0f) sure[slot] = false
            }
        }
        return Heard(words, sure)
    }

    private fun anotherSong(lines: List<LyricLineDto>, letters: LyricLetters, fit: LyricFitRec, seconds: Double): Outcome? {
        val gain = fit.gain ?: return null
        val last = letters.lines.lastOrNull() ?: return null
        if (gain >= SUNG_GAIN || fit.words.size < seconds || last.startMs >= 0 && last.startMs < seconds * 600) return null
        return Outcome(lines, LyricCoverage(0, lines.count(::needsWords), true), "another song's words, %.2f better than none".format(gain))
    }

    private class Fresh(var lead: List<LyricWordDto>? = null, var background: List<LyricWordDto>? = null)

    internal fun timed(lines: List<LyricLineDto>, letters: LyricLetters, fit: LyricFitRec, within: IntRange? = null, closely: Boolean = false): Outcome {
        val (words, sure) = heard(letters, fit, if (within == null) null else HEARD_EARLY, closely)
        var here = letters.lines.indices
        if (within != null) {
            val sung = here.filter { slot -> words[slot].any { it.startMs >= 0 } }
            here = if (sung.isEmpty()) IntRange.EMPTY else sung.first()..sung.last()
            if (sung.isNotEmpty()) {
                // A line cut by the edge of what was heard is left for the next part.
                if (within.first > 0 && words[sung.first()].first { it.startMs >= 0 }.startMs < within.first * 1000L + 600) sure[sung.first()] = false
                val last = sung.last()
                if (words[last].last().endMs > (within.last + 1) * 1000L - 500) {
                    sure[last] = false
                    if (!fit.guided) words[last].replaceAll { LyricWordFitRec(-1, -1, it.confidence) }
                }
            }
        }
        val given = providerTimes(lines, letters, words, sure)
        val fresh = HashMap<Int, Fresh>()
        letters.lines.forEachIndexed { slot, line ->
            if (!sure[slot]) return@forEachIndexed
            val made = line.words.mapIndexed { index, text ->
                val word = words[slot][index]
                val start = max(0, word.startMs - LEAD_MS)
                LyricWordDto(startMs = start, endMs = max(start + 1, if (index == line.words.lastIndex) word.endMs else word.endMs - LEAD_MS), text = text)
            }
            fresh.getOrPut(line.index) { Fresh() }.let { if (line.background) it.background = made else it.lead = made }
        }
        val lineShift = HashMap<Int, Long>()
        if (fit.guided) letters.lines.forEachIndexed { slot, line -> if (!line.background && slot < fit.lineOffsetsMs.size) lineShift[line.index] = fit.lineOffsetsMs[slot] }
        val wholeShift = if (fit.guided) fit.offsetMs else 0
        val paced = if (fit.guided) paced(letters, words, sure, fit.lineOffsetsMs, here) else emptyMap()
        val placed = !fit.guided && found(here.count { sure[it] }, here.count(), fit.gain, 0.5)
        if (!fit.guided && !placed) fresh.clear()
        val heardAt = HashMap<Int, Long>()
        if (placed) letters.lines.forEachIndexed { slot, line -> if (!line.background) words[slot].firstOrNull { it.startMs >= 0 }?.let { heardAt[line.index] = it.startMs } }
        var timedLines = 0; var total = 0
        val out = lines.mapIndexed { index, line ->
            fun retimed(part: LyricLineDto, heard: List<LyricWordDto>?, background: LyricLineDto?): LyricLineDto {
                if (part.words.isNotEmpty() && given != Given.OtherRecording) return moved(part, (given as? Given.Shifted)?.by ?: 0, background)
                if (!heard.isNullOrEmpty()) return part.copy(timeMs = max(1, heard.first().startMs), words = heard, sungUntilMs = heard.last().endMs, background = background)
                heardAt[index]?.let { return part.copy(timeMs = max(1, it), words = emptyList(), sungUntilMs = null, background = background) }
                val guess = if (part.words.isEmpty() && part.text == line.text) paced[index] else null
                return if (guess.isNullOrEmpty()) moved(part, lineShift[index] ?: wholeShift, background)
                else part.copy(timeMs = max(1, guess.first().startMs), words = guess, sungUntilMs = guess.last().endMs, background = background)
            }
            val background = line.background?.let { retimed(it, fresh[index]?.background, null) }
            if (needsWords(line)) { total++; if (fresh[index]?.lead != null) timedLines++ }
            retimed(line, fresh[index]?.lead, background)
        }
        val note = "%d of %d lines, offset %d ms (%.0f%% agree), %s, fit %.1f%s".format(timedLines, total, fit.offsetMs, fit.support * 100, if (fit.guided) "by line times" else "by ear", fit.score, given.note)
        return Outcome(withBreaks(inOrder(answered(out)), if (fit.guided || placed) fit.rests else emptyList()), LyricCoverage(timedLines, total), note)
    }

    /** Lines that were not heard clearly run at the pace of those that were. */
    private fun paced(letters: LyricLetters, words: List<List<LyricWordFitRec>>, sure: BooleanArray, offsets: List<Long>, here: IntRange): Map<Int, List<LyricWordDto>> {
        if (here.count { sure[it] } * 2 < here.count() || offsets.size != letters.lines.size) return emptyMap()
        val paces = letters.lines.indices.mapNotNull { slot ->
            if (!sure[slot] || words[slot].size < 2) null else (words[slot].last().startMs - words[slot].first().startMs) / letters.lines[slot].words.dropLast(1).sumOf(::sungLength)
        }.sorted()
        if (paces.isEmpty()) return emptyMap()
        // A little slower than most, for words must not run ahead of the voice.
        val pace = (paces[paces.size / 2] * 11 / 10).coerceIn(45, 280)
        val out = HashMap<Int, List<LyricWordDto>>()
        letters.lines.forEachIndexed { slot, line ->
            if (slot !in here || sure[slot] || line.background || line.startMs < 0) return@forEachIndexed
            var start = max(0, line.startMs + offsets[slot])
            val before = (slot - 1 downTo 0).firstOrNull { !letters.lines[it].background }
            if (before != null && sure[before]) start = max(start, words[before].lastOrNull()?.startMs ?: 0)
            val after = (slot + 1 until letters.lines.size).firstOrNull { !letters.lines[it].background }
            val until = after?.let { if (sure[it]) words[it].firstOrNull()?.startMs ?: 0 else letters.lines[it].startMs + offsets[it] }
            val total = line.words.sumOf(::sungLength)
            val length = lengthOf(total * pace, until?.let { it - start })
            if (total <= 0 || length < total * 25) return@forEachIndexed
            var said = 0L
            out[line.index] = line.words.map { word -> val from = start + length * said / total; said += sungLength(word); LyricWordDto(startMs = from, endMs = start + length * said / total, text = word) }
        }
        return out
    }

    private val vowels = "aeiouyæøœаеёиоуыэюяіїєαεηιουω".toSet()

    /** How long a word takes to sing, against others: by its syllables, and half as much by its letters. */
    fun sungLength(word: String): Long {
        var letters = 0L; var syllables = 0L; var whole = 0L; var inVowel = false
        // Accents stand by themselves then, and are no letters.
        for (letter in LyricAlphabet.points(java.text.Normalizer.normalize(word.lowercase(), java.text.Normalizer.Form.NFD))) {
            // Of a Korean syllable, which has come apart too, its first sound counts.
            if (LyricLetters.isUnspaced(letter) || letter in 0x1100..0x115F) { whole += 3; continue }
            if (letter in 0x1160..0x11FF || !Character.isLetter(letter)) continue
            letters++
            val vowel = Character.isBmpCodePoint(letter) && letter.toChar() in vowels
            if (vowel && !inVowel) syllables++
            inVowel = vowel
        }
        return max(1L, whole + if (letters > 0) (max(1L, syllables) * 3 + letters) / 2 else 0)
    }

    /** Words lit at an even pace until they have been heard. */
    /** [unheard] for a lyric as it came: its lines are mostly a little early. */
    fun filled(lines: List<LyricLineDto>, unheard: Boolean = false): List<LyricLineDto> {
        fun start(line: LyricLineDto) = line.words.firstOrNull()?.startMs ?: line.timeMs
        var until: Long? = null
        val room = arrayOfNulls<Long>(lines.size)
        for (index in lines.indices.reversed()) { val at = start(lines[index]); if (at > 0 || index == 0) { room[index] = until?.let { it - at }; until = at } }
        class Part(val words: List<String>, val weights: List<Long>, val total: Long)
        val parts = HashMap<Int, Part>()
        val paces = ArrayList<Long>()
        lines.forEachIndexed { index, line ->
            if (!needsWords(line) || line.timeMs <= 0 && index != 0) return@forEachIndexed
            val words = LyricLetters.words(line.text)
            if (words.size < 2) return@forEachIndexed
            val weights = words.map(::sungLength)
            parts[index] = Part(words, weights, weights.sum())
            room[index]?.let { if (it > 0) paces += it / weights.sum() }
        }
        if (paces.size < 3) return answered(lines)
        paces.sort()
        // The quicker lines leave no rest before the next one, so they say how fast the song is
        // sung, and most of it is sung a little slower. Words must not run ahead of the voice.
        val pace = (paces[paces.size / 5] * 23 / 20).coerceIn(45, 160)
        return answered(lines.mapIndexed { index, line ->
            val part = parts[index] ?: return@mapIndexed line
            val wait = if (unheard) min(UNHEARD_MS, (room[index] ?: Long.MAX_VALUE) / 8).coerceAtLeast(0) else 0
            val start = line.timeMs + wait
            val length = lengthOf(part.total * pace, room[index]?.let { it - wait })
            if (length < part.total * 25) return@mapIndexed line
            var said = 0L
            line.copy(words = part.words.mapIndexed { i, word -> val from = start + length * said / part.total; said += part.weights[i]; LyricWordDto(startMs = from, endMs = start + length * said / part.total, text = word) },
                sungUntilMs = start + length)
        })
    }

    /**
     * Words for a second voice that was not heard clearly: said right after the line it answers, at that line's pace, or
     * from its own time where it came with one. It stood there unlit otherwise, whatever the first voice did.
     */
    internal fun answered(lines: List<LyricLineDto>): List<LyricLineDto> {
        fun start(line: LyricLineDto) = line.words.firstOrNull()?.startMs ?: line.timeMs
        return lines.mapIndexed { index, line ->
            val answer = line.background?.takeIf { it.words.isEmpty() && it.text.isNotBlank() } ?: return@mapIndexed line
            val first = line.words.firstOrNull() ?: return@mapIndexed line; val last = line.words.last()
            val words = LyricLetters.words(answer.text)
            val total = words.sumOf(::sungLength)
            if (words.isEmpty() || total <= 0) return@mapIndexed line
            val pace = ((last.endMs - first.startMs) / line.words.sumOf { sungLength(it.text) }).coerceIn(45, 160)
            val own = answer.timeMs > line.timeMs + 200 && answer.timeMs > first.startMs + 200
            var from = if (own) answer.timeMs else last.endMs
            val next = lines.drop(index + 1).firstOrNull { start(it) > 0 }?.let(::start)
            // No room before the next line: it is sung along with the end of this one.
            if (next != null) from = min(from, max(first.startMs, next - total * pace))
            val length = lengthOf(total * pace, next?.let { max(it - from, total * pace) })
            var said = 0L
            line.copy(background = answer.copy(timeMs = max(1, from), sungUntilMs = from + length, words = words.map { word ->
                val at = from + length * said / total; said += sungLength(word)
                LyricWordDto(startMs = at, endMs = from + length * said / total, text = word)
            }))
        }
    }

    /** How long a line is said for: a little longer where there is more room for it, and never up to the next one. */
    internal fun lengthOf(said: Long, room: Long?): Long =
        if (room == null || said <= 0) said else min((said * max(room / said.toDouble(), 0.3).pow(0.15)).toLong(), room * 9 / 10)

    private fun withBreaks(lines: List<LyricLineDto>, rests: List<LyricRestRec>): List<LyricLineDto> {
        fun gap(at: Long) = LyricLineDto(timeMs = at, text = "")
        val out = ArrayList<LyricLineDto>()
        var marked: Long? = null
        var before = 0L
        for (line in lines) {
            if (line.isGap) { marked = marked ?: line.timeMs; continue }
            val coming = line.words.firstOrNull()?.startMs ?: line.timeMs
            if (coming > 0) {
                val heard = rests.lastOrNull { it.endMs <= coming + 1_000 && it.endMs > coming - 1_500 && it.startMs + 200 >= before }
                val began = heard?.startMs ?: marked?.let { max(it, before) }
                if (began != null && coming - began >= SHORTEST_BREAK_MS) out += gap(if (out.isEmpty()) began else max(1, began))
                before = max(before, line.words.lastOrNull()?.endMs ?: coming)
                marked = null
            } else marked?.let { out += gap(it); marked = null }
            out += line
        }
        marked?.let { out += gap(max(it, before)) }
        return out
    }

    private sealed interface Given {
        val note: String
        data object Fine : Given { override val note = "" }
        class Shifted(val by: Long) : Given { override val note = ", moved the provider's words $by ms" }
        data object OtherRecording : Given { override val note = ", the provider's words are for another recording" }
    }

    private fun differences(lines: List<LyricLineDto>, letters: LyricLetters, words: List<List<LyricWordFitRec>>, sure: BooleanArray): List<Long> {
        val out = ArrayList<Long>()
        letters.lines.forEachIndexed { slot, line ->
            if (!sure[slot]) return@forEachIndexed
            val part = (if (line.background) lines[line.index].background else lines[line.index]) ?: return@forEachIndexed
            if (part.words.size != words[slot].size) return@forEachIndexed
            part.words.forEachIndexed { i, theirs -> val ours = words[slot][i]; if (ours.confidence > -2) out += ours.startMs - theirs.startMs }
        }
        return out.sorted()
    }

    private fun agreed(lines: List<LyricLineDto>, letters: LyricLetters, fit: LyricFitRec): Long? {
        val (words, sure) = heard(letters, fit)
        val differences = differences(lines, letters, words, sure)
        if (differences.size < 20) return null
        val middle = differences[differences.size / 2]
        return if (differences.count { abs(it - middle) <= 250 } * 10 >= differences.size * 8) middle else null
    }

    private fun providerTimes(lines: List<LyricLineDto>, letters: LyricLetters, words: List<List<LyricWordFitRec>>, sure: BooleanArray): Given {
        val differences = differences(lines, letters, words, sure)
        if (differences.size < 20) return Given.Fine
        val middle = differences[differences.size / 2]
        val agreeing = differences.count { abs(it - middle) <= 250 }
        if (agreeing * 10 >= differences.size * 6) return if (abs(middle) >= EDITION_MS) Given.Shifted(middle) else Given.Fine
        return if (agreeing * 10 < differences.size * 3) Given.OtherRecording else Given.Fine
    }

    private fun moved(line: LyricLineDto, by: Long, background: LyricLineDto?) = line.copy(
        timeMs = if (line.timeMs > 0) max(1, line.timeMs + by) else line.timeMs,
        words = if (by == 0L) line.words else line.words.map { it.copy(startMs = max(0, it.startMs + by), endMs = max(1, it.endMs + by)) },
        sungUntilMs = line.sungUntilMs?.let { max(1, it + by) }, background = background)

    private fun inOrder(lines: List<LyricLineDto>): List<LyricLineDto> {
        var next = Long.MAX_VALUE
        return lines.asReversed().map { line ->
            val start = line.words.firstOrNull()?.startMs ?: line.timeMs
            val out = if (line.words.isNotEmpty() || line.timeMs <= next) line else line.copy(timeMs = next)
            if (start > 0) next = min(next, max(start, 1))
            out
        }.asReversed()
    }
}
