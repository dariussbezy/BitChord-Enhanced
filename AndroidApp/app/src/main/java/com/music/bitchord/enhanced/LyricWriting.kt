/*
 * BitChord Enhanced: writes down what is sung in a song that no source has a
 * lyric for, with the second voice under the line it answers. Only when it is
 * asked to: it is a minute or two of work for the processor.
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option)
 * any later version.
 */

package com.music.bitchord.enhanced

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import androidx.core.net.toUri
import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.data.lyrics.withBackgroundVocals
import com.music.bitchord.data.lyrics.withInstrumentalGaps
import com.music.bitchord.data.model.Song
import com.music.bitchord.playback.AudioCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** The lyrics written on this phone, corrected ones included: a file a song. */
object WrittenLyrics {

    @Serializable
    data class Line(val start: Long, val end: Long, val text: String)

    @Serializable
    data class Written(val id: String, val title: String, val artist: String, val art: String? = null, val lines: List<Line>, val at: Long)

    internal val json = Json { ignoreUnknownKeys = true }
    private var folder: File? = null

    /** Raised with every change. */
    val changes = MutableStateFlow(0)

    fun init(context: Context) {
        folder = File(context.applicationContext.filesDir, "written_lyrics")
    }

    private fun file(id: String): File? = folder?.let { folder ->
        val name = MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).take(16).joinToString("") { "%02x".format(it) }
        File(folder, "$name.json")
    }

    fun of(id: String): Written? = file(id)?.takeIf { it.exists() }
        ?.let { runCatching { json.decodeFromString<Written>(it.readText()) }.getOrNull() }

    fun all(): List<Written> = folder?.listFiles().orEmpty()
        .mapNotNull { runCatching { json.decodeFromString<Written>(it.readText()) }.getOrNull() }
        .sortedByDescending { it.at }

    fun keep(song: Written) {
        val target = file(song.id) ?: return
        target.parentFile?.mkdirs()
        val part = File(target.path + ".part")
        part.writeText(json.encodeToString(song))
        part.renameTo(target)
        changes.value++
    }

    fun remove(id: String) {
        file(id)?.delete()
        changes.value++
    }

    /** As the player shows them: what is in brackets goes under its line. */
    fun lyric(lines: List<Line>): List<LyricLine> = lines.filter { it.text.isNotBlank() }
        .map { LyricLine(timeMs = maxOf(1L, it.start), text = it.text.trim(), sungUntilMs = it.end) }
        .withBackgroundVocals()
        .withInstrumentalGaps()
}

@SuppressLint("StaticFieldLeak") // The application's own context.
object LyricWriting {

    sealed interface State {
        data object Idle : State
        /** All of the song has to be on the phone first. */
        data object Waiting : State
        data class Writing(val progress: Float) : State
        data object NothingSung : State
        data class Failed(val reason: String) : State
    }

    data class Now(val songId: String? = null, val state: State = State.Idle, val lines: List<WrittenLyrics.Line> = emptyList())

    @Serializable
    private class Ask(
        val encoder: String,
        val decoder: String,
        val source: String,
        val seconds: Double,
        val from: Double,
        val languages: List<String>,
    )

    @Serializable
    private class SoFar(val progress: Double, val lines: List<WrittenLyrics.Line>)

    private const val TAG = "LyricWriting"

    /** How long a song may take to arrive before this gives up on it. */
    private const val LONGEST_WAIT_SECONDS = 150

    private var app: Context? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    /** The song the player last looked a lyric up for, and how long it is. */
    class Playing(val song: Song, val durationMs: Long)

    val playing = MutableStateFlow<Playing?>(null)

    private val _now = MutableStateFlow(Now())
    val now: StateFlow<Now> = _now

    fun init(context: Context) {
        app = context.applicationContext
        WriterModels.init(context)
        WrittenLyrics.init(context)
    }

    /** The larger one needs a gigabyte to work in. */
    val size: WriterModels.Size?
        get() = WriterModels.Size.entries.reversed().firstOrNull(WriterModels::isReady)

    fun write(song: Song, durationSec: Double, fromSec: Double) {
        val context = app ?: return
        val size = size ?: return
        if (durationSec < 5 || !NativeCore.available) return
        stop()
        _now.value = Now(song.videoId, State.Waiting)
        job = scope.launch {
            var copy: File? = null
            try {
                val source = wholeFile(context, song).also { copy = it }
                val watch = launch { follow(song.videoId) }
                val answer = try {
                    NativeCore.ask(
                        "write",
                        WrittenLyrics.json.encodeToString(
                            Ask(
                                WriterModels.path(size.ear), WriterModels.path(size.hand), source.absolutePath,
                                durationSec, fromSec, MusicLanguages.chosen + "en",
                            ),
                        ),
                    )
                } finally {
                    watch.cancel()
                }
                if (_now.value.songId != song.videoId) return@launch
                val lines = WrittenLyrics.json.decodeFromString<List<WrittenLyrics.Line>>(answer)
                if (lines.isEmpty()) {
                    _now.value = Now(song.videoId, State.NothingSung)
                } else {
                    WrittenLyrics.keep(
                        WrittenLyrics.Written(song.videoId, song.title, song.artist, song.thumbnailUrl, lines, System.currentTimeMillis()),
                    )
                    _now.value = Now(song.videoId)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Not written", e)
                if (_now.value.songId == song.videoId) _now.value = Now(song.videoId, State.Failed(e.message.orEmpty()))
            } finally {
                copy?.delete()
            }
        }
    }

    /** The lines come in as they are heard. */
    private suspend fun follow(id: String) {
        while (true) {
            delay(700)
            val soFar = runCatching { WrittenLyrics.json.decodeFromString<SoFar?>(NativeCore.ask("writing")) }.getOrNull() ?: continue
            if (_now.value.songId == id) _now.value = Now(id, State.Writing(soFar.progress.toFloat()), soFar.lines)
        }
    }

    fun stop() {
        if (_now.value.state is State.Writing) runCatching { NativeCore.ask("stopWriting") }
        job?.cancel()
        job = null
        _now.value = Now()
    }

    /** The engine reads files, and a cached song is in pieces. */
    private suspend fun wholeFile(context: Context, song: Song): File {
        val folder = File(context.cacheDir, "lyric_writer").apply {
            deleteRecursively()
            mkdirs()
        }
        song.localUri?.let { local ->
            val target = File(folder, "song")
            context.contentResolver.openInputStream(local.toUri())?.use { input -> target.outputStream().use(input::copyTo) }
                ?: throw IOException("The file cannot be read")
            return target
        }
        repeat(LONGEST_WAIT_SECONDS) {
            AudioCache.completeCopyOf(song.videoId)?.let { whole ->
                val target = File(folder, "song.${whole.extension}")
                target.outputStream().use { AudioCache.copyOut(whole, it) { _, _ -> } }
                return target
            }
            delay(1_000)
        }
        throw IOException("The song did not arrive in full")
    }
}
