/*
 * BitChord Enhanced: the files lyrics are written with (OpenAI's Whisper, MIT),
 * downloaded only when the listener asks for lyrics nobody has.
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option)
 * any later version.
 */

package com.music.bitchord.enhanced

import android.content.Context
import android.util.Log
import com.music.bitchord.data.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

object WriterModels {

    class Model(val fileName: String, val bytes: Long, val sha256: String)

    /** The two halves of one size: what hears the song, and what writes. */
    enum class Size(val ear: Model, val hand: Model) {
        SMALL(
            Model("writer-small-encoder.rten", 112_381_056, "939db46c125d9f514f5a4cb612edc4b439fa0d66afa0cc40f4441f99f266d582"),
            Model("writer-small-decoder.rten", 141_370_112, "7e2107e2c49b0f80be1f6091fbc8e5b3e0a5040abdf57fdb5f3e68062aea427a"),
        ),
        LARGE(
            Model("writer-turbo-encoder.rten", 674_492_352, "aa20b70daa42c9f338c1c11e87d1ed9caee91d8eaee8841b5395563bc2483c4b"),
            Model("writer-turbo-decoder.rten", 161_104_512, "5ac1c3341d3cae5d66a93b12325380fcdba88635f7cc6a9a0b234877c689e22f"),
        ),
        ;

        val models get() = listOf(ear, hand)
        val bytes get() = models.sumOf { it.bytes }
    }

    sealed interface State {
        data object Missing : State
        data class Downloading(val size: Size, val fraction: Float) : State
        data class Failed(val size: Size, val reason: String) : State
        data object Idle : State
    }

    private const val TAG = "WriterModels"
    private const val URL = "https://github.com/dariussbezy/BitChord-Enhanced/releases/download/lyrics-writer-v1/"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var folder: File? = null
    private var job: Job? = null

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    /** Raised when a size arrives or goes, for whoever shows what is there. */
    val changes = MutableStateFlow(0)

    fun init(context: Context) {
        folder = File(context.applicationContext.filesDir, "lyric_writer")
    }

    private fun file(model: Model) = File(folder ?: File("/nonexistent"), model.fileName)

    /** Every copy is checked against its hash before it gets its name, so its size is enough here. */
    fun isReady(size: Size) = size.models.all { file(it).length() == it.bytes }

    fun path(model: Model): String = file(model).absolutePath

    fun download(size: Size) {
        if (job?.isActive == true) return
        job = scope.launch {
            val missing = size.models.filter { file(it).length() != it.bytes }
            val total = missing.sumOf { it.bytes }.toFloat()
            var done = 0L
            _state.value = State.Downloading(size, 0f)
            try {
                for (model in missing) {
                    fetch(model) { _state.value = State.Downloading(size, ((done + it) / total).coerceIn(0f, 1f)) }
                    done += model.bytes
                }
                _state.value = State.Idle
            } catch (e: CancellationException) {
                _state.value = State.Idle
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Not downloaded", e)
                _state.value = State.Failed(size, e.message.orEmpty())
            } finally {
                changes.value++
            }
        }
    }

    fun cancel() {
        job?.cancel()
    }

    fun delete(size: Size) {
        if (job?.isActive == true) return
        for (model in size.models) {
            file(model).delete()
            part(model).delete()
        }
        changes.value++
    }

    private fun part(model: Model) = File(file(model).path + ".part")

    /** Goes on where a broken download stopped: these are most of a gigabyte. */
    private suspend fun fetch(model: Model, progress: (Long) -> Unit) {
        val target = file(model)
        target.parentFile?.mkdirs()
        val part = part(model)
        if (part.length() > model.bytes) part.delete()
        val have = part.length()
        val request = Request.Builder().url(URL + model.fileName).apply { if (have > 0) header("Range", "bytes=$have-") }.build()
        if (have < model.bytes) {
            Http.client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                val goesOn = response.code == 206
                var written = if (goesOn) have else 0L
                val body = response.body ?: throw IOException("Nothing came")
                FileOutputStream(part, goesOn).use { output ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(128 * 1024)
                        var told = 0L
                        while (true) {
                            if (!kotlin.coroutines.coroutineContext.isActive) throw CancellationException()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            written += read
                            if (written - told > 512 * 1024) {
                                told = written
                                progress(written)
                            }
                        }
                    }
                }
            }
        }
        val digest = MessageDigest.getInstance("SHA-256")
        part.inputStream().use { input ->
            val buffer = ByteArray(1 shl 20)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        if (part.length() != model.bytes || hash != model.sha256) {
            part.delete()
            throw IOException("${model.fileName} arrived damaged")
        }
        if (!part.renameTo(target)) throw IOException("${model.fileName} could not be kept")
    }
}
