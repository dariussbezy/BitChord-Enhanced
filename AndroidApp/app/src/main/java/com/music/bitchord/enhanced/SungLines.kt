/*
 * BitChord Enhanced: when somebody sings in a song, from its timed lyric, for
 * Automix: no line is cut and no two voices meet.
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option)
 * any later version.
 */

package com.music.bitchord.enhanced

import android.util.Log
import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.data.lyrics.LyricsRepository
import com.music.bitchord.data.settings.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch

object SungLines {

    private const val KEPT = 32

    /** A line without an end is taken to be sung no longer than this. */
    private const val LONGEST_LINE_MS = 6_000L

    private val none = DoubleArray(0)
    private val known = object : LinkedHashMap<String, DoubleArray>(KEPT, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, DoubleArray>) = size > KEPT
    }
    private val asked = HashSet<String>()

    /** What is known now; empty while nobody has looked the lyric up. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun of(id: String): DoubleArray {
        synchronized(known) { known[id] }?.let { return it }
        // The player's own lookup, where there was one, answers for free.
        val found = LyricsRepository.recent(id)?.takeIf { it.isCompleted && !it.isCancelled } ?: return none
        val sung = runCatching { spans(found.getCompleted()?.lines.orEmpty()) }.getOrDefault(none)
        synchronized(known) { known[id] = sung }
        return sung
    }

    /** Looks the lyric of a song about to be mixed up, once, where lyrics are on at all. */
    fun ask(scope: CoroutineScope, id: String, title: String, artist: String, album: String?, durationMs: Long) {
        if (durationMs <= 0 || title.isBlank() || !AppSettings.syncedLyrics.value) return
        if (LyricsRepository.recent(id) != null || synchronized(known) { id in known }) return
        synchronized(asked) { if (!asked.add(id)) return }
        scope.launch(Dispatchers.IO) {
            try {
                LyricsRepository.lyrics(
                    videoId = id,
                    title = title,
                    artist = artist,
                    durationMs = durationMs,
                    album = album,
                    sources = AppSettings.lyricsSources.value,
                    order = AppSettings.lyricsSourceOrder.value,
                    prioritizeSyllableSync = AppSettings.prioritizeSyllableSync.value,
                )
            } catch (e: CancellationException) {
                synchronized(asked) { asked.remove(id) }
                throw e
            } catch (e: Exception) {
                Log.d("SungLines", "No lyric for $id: $e")
            }
        }
    }

    /** Beginning and end of each line in seconds, by turns; empty for a lyric with no times. */
    internal fun spans(lines: List<LyricLine>): DoubleArray {
        val timed = lines.filter { it.text.isNotBlank() }
        // A plain text has every line at zero.
        if (timed.size < 2 || timed.count { it.timeMs > 0 } < timed.size / 2) return none
        val out = ArrayList<Double>(timed.size * 2)
        timed.forEachIndexed { i, line ->
            val next = timed.getOrNull(i + 1)?.timeMs ?: Long.MAX_VALUE
            val end = if (line.hasKnownEnd) line.endMs else minOf(line.timeMs + LONGEST_LINE_MS, next)
            if (end > line.timeMs) {
                out += line.timeMs / 1000.0
                out += end / 1000.0
            }
        }
        return out.toDoubleArray()
    }
}
