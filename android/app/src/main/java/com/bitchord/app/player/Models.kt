package com.bitchord.app.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import com.bitchord.app.App
import com.bitchord.app.ui.kit.tr
import com.bitchord.nativecore.configureAnalyzer
import com.bitchord.nativecore.configureKaraokeModel
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** The files that listen: each is fetched when wanted, and believed only once its hash is right. */
object Models {
    private const val HOME = "https://github.com/dariussbezy/BitChord-Enhanced/releases/download/"

    enum class Model(val file: String, private val word: String, private val note: String, val bytes: Long, val sha256: String, tag: String, name: String, val elsewhere: String? = null) {
        Vocals("vocals_umxhq_int8.onnx", "Vocal Detection", "Keeps two singers from overlapping.", 23_209_009,
            "7eba6bebce0cc2e2d3b5c0e490a8074e66ce27f64170c6802b245740dcaf21ef", "models-v1", "vocals_umxhq_int8.onnx",
            "https://github.com/bagumamartin/BitChord/releases/download/model-umxhq-vocals-v1/vocals_umxhq_int8.onnx"),
        Stems("model_stems_scnet_q8.onnx", "Karaoke Stems", "Splits a song into vocals, drums, bass and other.", 26_844_182,
            "2b7ea1b451dc18a4c51d25ffbd4e4b3d4570bd9a1798425ba421f05b29abede5", "models-v1", "model_stems_scnet_q8.onnx",
            "https://github.com/kushagrasinghx/BitChord/releases/download/v1.11.1/model_stems_scnet_q8.onnx"),
        Lyrics("lyric-ear.rten", "Word Timing", "Lights each word as it is sung.", 365_142_192,
            "d12d384a2129215727047061ee63d042175228037cad71f7627632cb8486d52e", "lyrics-writer-v1", "lyric-ear.rten"),
        WriterEarSmall("writer-small-encoder.rten", "Lyrics Writer", "Writes down what is sung.", 112_381_056,
            "939db46c125d9f514f5a4cb612edc4b439fa0d66afa0cc40f4441f99f266d582", "lyrics-writer-v1", "writer-small-encoder.rten"),
        WriterHandSmall("writer-small-decoder.rten", "Lyrics Writer", "Writes down what is sung.", 141_370_112,
            "7e2107e2c49b0f80be1f6091fbc8e5b3e0a5040abdf57fdb5f3e68062aea427a", "lyrics-writer-v1", "writer-small-decoder.rten"),
        WriterEar("writer-turbo-encoder.rten", "Lyrics Writer", "Writes down what is sung.", 674_492_352,
            "aa20b70daa42c9f338c1c11e87d1ed9caee91d8eaee8841b5395563bc2483c4b", "lyrics-writer-v1", "writer-turbo-encoder.rten"),
        WriterHand("writer-turbo-decoder.rten", "Lyrics Writer", "Writes down what is sung.", 161_104_512,
            "5ac1c3341d3cae5d66a93b12325380fcdba88635f7cc6a9a0b234877c689e22f", "lyrics-writer-v1", "writer-turbo-decoder.rten");

        val url = "$HOME$tag/$name"
        val title: String get() = tr(word)
        val detail: String get() = tr(note)
    }

    sealed interface Status {
        data object Missing : Status
        data object Installed : Status
        class Downloading(val fraction: Float) : Status
        class Failed(val reason: String) : Status
    }

    private val folder by lazy { File(App.instance.filesDir, "models").apply { mkdirs() } }
    private val status = mutableStateMapOf<Model, Status>()
    private val jobs = HashMap<Model, Job>()
    /** Goes up when a file arrives or goes. */
    var epoch by mutableIntStateOf(0); private set

    private fun file(model: Model) = File(folder, model.file)
    fun installed(model: Model): Boolean { epoch; return file(model).length() == model.bytes }
    fun status(model: Model): Status = status[model] ?: if (installed(model)) Status.Installed else Status.Missing
    fun path(model: Model): String? = file(model).takeIf { it.length() == model.bytes }?.path

    fun download(vararg models: Model) {
        for (model in models) {
            if (installed(model) || jobs[model]?.isActive == true) continue
            status[model] = Status.Downloading(0f)
            jobs[model] = Player.scope.launch {
                try {
                    withContext(Dispatchers.IO) { fetch(model) { fraction -> launch(Dispatchers.Main) { if (status[model] is Status.Downloading) status[model] = Status.Downloading(fraction) } } }
                    status[model] = Status.Installed
                    epoch++
                    load()
                    if (model == Model.Vocals) Player.prepareNext()
                    if (model == Model.Lyrics) com.bitchord.app.player.Lyrics.timingChanged()
                } catch (e: CancellationException) {
                    status.remove(model)
                    throw e
                } catch (e: Exception) {
                    status[model] = Status.Failed(e.message ?: "$e")
                }
            }
        }
    }

    fun cancel(vararg models: Model) = models.forEach { jobs.remove(it)?.cancel() }

    fun delete(vararg models: Model) {
        for (model in models) { cancel(model); file(model).delete(); File(file(model).path + ".part").delete(); status.remove(model) }
        epoch++
        Player.scope.launch { load() }
    }

    private suspend fun fetch(model: Model, told: (Float) -> Unit) {
        var last: Exception? = null
        for (address in listOfNotNull(model.url, model.elsewhere)) {
            try { return fetch(model, address, told) } catch (e: CancellationException) { throw e } catch (e: Exception) { last = e }
        }
        throw last ?: IOException(model.file)
    }

    private suspend fun fetch(model: Model, address: String, told: (Float) -> Unit) {
        val target = file(model)
        val part = File(target.path + ".part")
        if (part.length() > model.bytes) part.delete()
        val have = part.length()
        if (have < model.bytes) {
            val request = Request.Builder().url(address).apply { if (have > 0) header("Range", "bytes=$have-") }.build()
            client.newCall(request).execute().use { answer ->
                if (!answer.isSuccessful) throw IOException("HTTP ${answer.code}")
                val goesOn = answer.code == 206
                var written = if (goesOn) have else 0L
                FileOutputStream(part, goesOn).use { out ->
                    val buffer = ByteArray(128 * 1024)
                    val input = answer.body.byteStream()
                    var shown = 0f
                    while (true) {
                        coroutineContext.ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        out.write(buffer, 0, count)
                        written += count
                        val fraction = written / model.bytes.toFloat()
                        if (fraction - shown >= 0.01f) { shown = fraction; told(fraction.coerceAtMost(1f)) }
                    }
                }
            }
        }
        val digest = MessageDigest.getInstance("SHA-256")
        part.inputStream().use { input -> val buffer = ByteArray(256 * 1024); while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) } }
        if (digest.digest().joinToString("") { "%02x".format(it) } != model.sha256) { part.delete(); throw IOException(tr("The download was damaged. Try again.")) }
        if (!part.renameTo(target)) throw IOException("rename")
    }

    private val client: OkHttpClient by lazy { OkHttpClient() }

    /** Tells the engine which files there are to listen with. */
    suspend fun load() {
        if (Player.engine == null) return
        val vocals = path(Model.Vocals).orEmpty()
        val stems = path(Model.Stems).orEmpty()
        val wanted = Player.automix
        withContext(Dispatchers.IO) {
            runCatching { configureAnalyzer("", if (wanted) vocals else "") }
            runCatching { configureKaraokeModel(stems) }
        }
    }
}
