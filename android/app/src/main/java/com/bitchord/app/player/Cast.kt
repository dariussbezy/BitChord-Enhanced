package com.bitchord.app.player

import android.content.Context
import android.net.Uri
import android.net.wifi.WifiManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.bitchord.app.App
import com.bitchord.app.ui.kit.tr
import com.bitchord.nativecore.PlaybackState
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Hands a receiver the songs it cannot fetch itself: files, and streams that need more than an address. */
internal open class CastServer(alone: Boolean = false) {
    class Track(val file: String?, val address: String?, val headers: Map<String, String>, val type: String)
    class Reader(val size: Long, val read: (Long, Int) -> ByteArray, val close: () -> Unit)

    private val socket = if (alone) ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1")) else ServerSocket(0)
    private val workers = Executors.newCachedThreadPool { Thread(it, "cast-http").apply { isDaemon = true } }
    /** Only who was told the address finds anything here. */
    protected val token = ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
    private val tracks = LinkedHashMap<String, Track>()
    val port: Int get() = socket.localPort

    init { workers.execute { while (!socket.isClosed) runCatching { val one = socket.accept(); workers.execute { one.use(::answer) } } } }

    fun stop() { runCatching { socket.close() }; workers.shutdownNow() }

    @Synchronized fun serve(track: Track): String {
        while (tracks.size > 1) tracks.remove(tracks.keys.first())
        val name = UUID.randomUUID().toString()
        tracks[name] = track
        return "/$token/$name"
    }
    /** What stands at an address: its kind, and a way to read it. */
    protected open fun find(path: String): Pair<String, () -> Reader>? = track(path)?.let { it.type to { open(it) } }
    @Synchronized private fun track(path: String): Track? = path.split('/').filter { it.isNotEmpty() }.takeIf { it.size == 2 && it[0] == token }?.let { tracks[it[1]] }

    private fun answer(client: Socket) {
        client.soTimeout = 30_000
        val input = client.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val out = client.getOutputStream()
        try {
            val request = (input.readLine() ?: return).split(' ')
            val headers = HashMap<String, String>()
            while (true) { val line = input.readLine() ?: return; if (line.isEmpty()) break; headers[line.substringBefore(':').trim().lowercase()] = line.substringAfter(':').trim(); if (headers.size > 100) return }
            val method = request.firstOrNull()
            if (request.size < 2) return head(out, 400, "Bad Request")
            if (method == "OPTIONS") return head(out, 204, "No Content")
            if (method != "GET" && method != "HEAD") return head(out, 405, "Method Not Allowed")
            val (type, open) = find(request[1]) ?: return head(out, 404, "Not Found")
            val reader = try { open() } catch (_: Exception) { return head(out, 502, "Bad Gateway") }
            try {
                val span = span(headers["range"], reader.size) ?: return head(out, 416, "Range Not Satisfiable", mapOf("Content-Range" to "bytes */${reader.size}"))
                val about = mutableMapOf("Content-Type" to type, "Content-Length" to "${span.last - span.first + 1}")
                if (headers["range"] != null) about["Content-Range"] = "bytes ${span.first}-${span.last}/${reader.size}"
                head(out, if (headers["range"] != null) 206 else 200, if (headers["range"] != null) "Partial Content" else "OK", about)
                if (method == "HEAD") return
                var at = span.first
                while (at <= span.last) {
                    val piece = reader.read(at, minOf(PIECE.toLong(), span.last - at + 1).toInt())
                    if (piece.isEmpty()) return
                    out.write(piece)
                    at += piece.size
                }
                out.flush()
            } finally { reader.close() }
        } catch (_: IOException) { /* The receiver has what it wanted. */ }
    }

    private fun head(out: OutputStream, status: Int, word: String, more: Map<String, String> = mapOf("Content-Length" to "0")) {
        val common = mapOf("Accept-Ranges" to "bytes", "Access-Control-Allow-Origin" to "*", "Access-Control-Allow-Headers" to "*",
            "Access-Control-Expose-Headers" to "Content-Length, Content-Range", "Cache-Control" to "no-store", "Connection" to "close")
        out.write(("HTTP/1.1 $status $word\r\n" + (common + more).entries.joinToString("") { "${it.key}: ${it.value}\r\n" } + "\r\n").toByteArray(Charsets.ISO_8859_1))
        out.flush()
    }

    private fun open(track: Track): Reader {
        track.file?.let { path ->
            val growing = Growing(path)
            val size = growing.size()
            if (size <= 0) throw IOException("empty")
            val file = RandomAccessFile(path, "r")
            return Reader(size, { at, count -> growing.await(at); file.seek(at); val buffer = ByteArray(count); val got = file.read(buffer); if (got <= 0) ByteArray(0) else buffer.copyOf(got) }, file::close)
        }
        fun fetch(from: Long, count: Int): Pair<ByteArray, Long> {
            val line = URL(track.address).openConnection() as HttpURLConnection
            try {
                line.connectTimeout = 10_000; line.readTimeout = 20_000
                track.headers.forEach(line::setRequestProperty)
                line.setRequestProperty("Range", "bytes=$from-${from + count - 1}")
                if (line.responseCode != 206) throw IOException("HTTP ${line.responseCode}")
                val total = line.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: throw IOException("no size")
                return line.inputStream.use { it.readBytes() } to total
            } finally { line.disconnect() }
        }
        return Reader(fetch(0, 2).second, { at, count -> fetch(at, count).first }, {})
    }

    companion object {
        private const val PIECE = 512 * 1024

        /** What of a file a `Range` header asks for; the whole of it without one that is understood, null for what is not there. */
        internal fun span(header: String?, size: Long): LongRange? {
            val whole = 0 until size
            val asked = header?.lowercase()?.replace(" ", "") ?: return whole
            if (!asked.startsWith("bytes=") || ',' in asked || '-' !in asked) return whole
            val (first, last) = asked.drop(6).split('-', limit = 2)
            if (first.isEmpty()) { val count = last.toLongOrNull() ?: return null; return if (count <= 0) null else maxOf(0, size - count) until size }
            val from = first.toLongOrNull() ?: return null
            if (from >= size) return null
            if (last.isEmpty()) return from until size
            val until = last.toLongOrNull() ?: return null
            return if (until < from) null else from..minOf(until, size - 1)
        }
    }

    /** A file that may still be arriving. */
    class Growing(private val path: String) {
        private val file = File(path)
        fun size(): Long {
            if (!Streams.settled(path)) runCatching { File("$path.len").readText().trim().toLong() }.getOrNull()?.takeIf { it > 0 }?.let { return it }
            await(Long.MAX_VALUE)
            return file.length()
        }
        fun await(offset: Long) {
            var last = file.length(); var since = System.currentTimeMillis()
            while (last <= offset) {
                if (Streams.failed(path)) throw IOException("broken off")
                if (Streams.settled(path)) return
                Thread.sleep(100)
                val now = file.length()
                if (now > last) { last = now; since = System.currentTimeMillis() } else if (System.currentTimeMillis() - since > 30_000) throw IOException("stalled")
            }
        }
    }
}

/** Plays on a speaker or television instead of the phone. The queue and all that belongs to it stay here. */
object Cast {
    var devices by mutableStateOf<List<CastDevice>>(emptyList()); private set
    /** The one that is asked or in use. */
    var device by mutableStateOf<CastDevice?>(null); private set
    var casting by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null)
    var volume by mutableStateOf(1f); private set
    val connecting: Boolean get() = device != null && !casting

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var browser: Nearby<CastDevice>? = null
    private var connection: CastConnection? = null
    private var session: CastSession? = null
    private var server: CastServer? = null
    private var timeout: Job? = null
    private var loading: Job? = null
    private var clock: Job? = null
    private var upcoming: Pair<String, Deferred<Source>>? = null
    private var pauseWhenLoaded = false
    private val wifi by lazy { @Suppress("DEPRECATION") App.instance.getSystemService(WifiManager::class.java).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "bitchord:cast").apply { setReferenceCounted(false) } }

    val position: Double? get() = if (casting) session?.position else null

    fun look(context: Context) { error = null; if (browser == null) browser = castDevices(context) { devices = it }.also { it.start() } }
    fun stopLooking() { browser?.stop(); browser = null }

    fun connect(to: CastDevice) {
        if (device != null) disconnect(false)
        error = null
        device = to
        val sender = "sender-" + UUID.randomUUID().toString().take(8)
        val line = CastConnection(to, sender)
        val talk = CastSession(sender)
        talk.onEvent = { if (session === talk) handle(it) }
        connection = line
        session = talk
        line.start()
        talk.open(line)
        timeout = scope.launch { delay(15_000); handle(CastSession.Event.Closed(IOException("timed out"))) }
    }

    /** Back to the phone, which goes on where the receiver was if [resume]. */
    fun disconnect(resume: Boolean) {
        val at = position ?: 0.0
        val playing = session?.play == CastSession.Play.Playing || session?.play == CastSession.Play.Loading
        val was = casting
        timeout?.cancel(); loading?.cancel(); clock?.cancel(); upcoming?.second?.cancel()
        loading = null; upcoming = null
        casting = false; device = null
        session?.close(); session = null; connection = null
        server?.stop(); server = null
        runCatching { wifi.release() }
        if (was) Player.returnFromReceiver(at, resume && playing)
    }

    private fun handle(event: CastSession.Event) {
        val session = session ?: return
        when (event) {
            CastSession.Event.Ready -> {
                timeout?.cancel()
                val (at, playing) = Player.handOverToReceiver()
                casting = true
                volume = session.volume
                runCatching { wifi.acquire() }
                clock = scope.launch { var ticks = 0; while (true) { delay(500); Player.followReceiver(session, loading != null); if (++ticks % 20 == 0) session.refresh() } }
                Player.current?.let { load(it, at, playing) }
            }
            CastSession.Event.Status -> if (casting) {
                if (pauseWhenLoaded && loading == null && session.play == CastSession.Play.Playing) { pauseWhenLoaded = false; session.pause() }
                volume = session.volume
                Player.followReceiver(session, loading != null)
            }
            CastSession.Event.Finished -> if (loading == null) Player.receiverFinishedTrack()
            CastSession.Event.TrackFailed -> if (loading == null) Player.receiverRefusedTrack(device?.name.orEmpty())
            is CastSession.Event.Closed -> {
                val name = device?.name.orEmpty()
                val connected = casting
                disconnect(false)
                if (!connected) error = tr("Couldn’t connect to %@.", name)
                else if (event.error != null) error = tr("The connection to %@ was lost.", name).also { com.bitchord.app.ui.kit.Toast.failure(it) }
            }
        }
    }

    fun toggle() {
        val session = session ?: return
        if (loading != null) { pauseWhenLoaded = !pauseWhenLoaded; return }
        when (session.play) {
            CastSession.Play.Playing -> session.pause()
            CastSession.Play.Paused -> session.play()
            CastSession.Play.Loading -> pauseWhenLoaded = !pauseWhenLoaded
            CastSession.Play.Ended -> Player.current?.let { load(it, Player.now(), true) }
        }
    }
    fun pause() { if (loading != null || session?.play == CastSession.Play.Loading) pauseWhenLoaded = true else session?.pause() }
    fun seek(to: Double) { val session = session ?: return; session.seek(maxOf(0.0, to)); Player.followReceiver(session, loading != null) }
    fun changeVolume(level: Float) { volume = level.coerceIn(0f, 1f); session?.changeVolume(volume) }

    // ---- What it plays from -------------------------------------------------

    private class Source(val direct: String?, val track: CastServer.Track?, val type: String, val seconds: Double?)
    private class Refused : Exception()

    fun load(entry: QueueEntry, at: Double, autoplay: Boolean) {
        loading?.cancel()
        pauseWhenLoaded = false
        if (session?.play == CastSession.Play.Playing) session?.pause()
        Streams.release(setOfNotNull(entry.id, Player.nextEntry?.id))
        val ready = upcoming?.takeIf { it.first == entry.id }?.second
        if (ready == null) upcoming?.second?.cancel()
        upcoming = null
        loading = scope.launch {
            try {
                val source = ready?.await() ?: source(entry)
                val url = source.direct ?: run {
                    val server = server ?: CastServer().also { server = it }
                    val host = connection?.localAddress ?: throw Refused()
                    "http://$host:${server.port}${server.serve(source.track!!)}"
                }
                session?.load(url, source.type, entry.title, entry.artist.ifEmpty { null }, entry.albumName, Artwork.sized(entry.thumbnailUrl, 1080)?.takeIf { it.startsWith("http") },
                    source.seconds ?: entry.durationSeconds.takeIf { it > 0 }, at, autoplay)
                loading = null
                Player.nextEntry?.takeIf { it.id != entry.id }?.let { next -> upcoming = next.id to scope.async { source(next) } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                loading = null
                Log.note("cast could not load: ${e.message ?: "not a kind it plays"}", entry.id)
                Player.receiverRefusedTrack(device?.name.orEmpty())
            }
        }
    }

    private suspend fun source(entry: QueueEntry): Source = with(Dispatchers.IO) {
        kotlinx.coroutines.withContext(this) {
            val found = Streams.resolve(entry)
            val seconds = found.seconds?.toDouble()
            val path = found.source.removePrefix("file://")
            if (path.startsWith("/")) {
                val type = kind(path) ?: throw Refused()
                return@withContext Source(null, CastServer.Track(path, null, emptyMap(), type), type, seconds)
            }
            if (!path.startsWith("http")) throw Refused()
            val type = kind(Uri.parse(path), found.codec) ?: throw Refused()
            // An address on this phone means nothing to a receiver.
            if (found.headers.isEmpty() && !path.startsWith("http://127.0.0.1")) Source(path, null, type, seconds) else Source(null, CastServer.Track(null, path, found.headers, type), type, seconds)
        }
    }

    /** The type of a file, read from the file: its name does not settle it. Null when a receiver cannot play it. */
    internal fun kind(path: String): String? {
        val head = runCatching { RandomAccessFile(path, "r").use { file -> ByteArray(12).also(file::readFully) } }.getOrNull() ?: return null
        fun has(text: String, at: Int = 0) = text.indices.all { head[at + it] == text[it].code.toByte() }
        fun byte(at: Int) = head[at].toInt() and 0xFF
        return when {
            has("fLaC") -> "audio/flac"
            has("OggS") -> "audio/ogg"
            has("RIFF") && has("WAVE", 8) -> "audio/wav"
            byte(0) == 0x1A && byte(1) == 0x45 && byte(2) == 0xDF && byte(3) == 0xA3 -> "audio/webm"
            has("ID3") -> "audio/mpeg"
            byte(0) == 0xFF && byte(1) and 0xF6 == 0xF0 -> "audio/aac"
            byte(0) == 0xFF && byte(1) and 0xE0 == 0xE0 -> "audio/mpeg"
            has("ftyp", 4) -> if (Dolby.mimeOf(path).let { it == null || it == "audio/mp4a-latm" }) "audio/mp4" else null
            else -> null
        }
    }

    private fun kind(address: Uri, codec: String?): String? {
        address.takeIf { it.isHierarchical }?.getQueryParameter("mime")?.let { return it }
        val end = address.lastPathSegment.orEmpty().substringAfterLast('.', "").lowercase()
        if (end == "m3u8") return "application/x-mpegURL"
        when (codec.orEmpty().lowercase()) {
            "flac" -> return "audio/flac"
            "mp3", "mpeg" -> return "audio/mpeg"
            "opus" -> return "audio/webm"
            "aac", "mp4", "m4a", "mp4a" -> return "audio/mp4"
            "", "unknown" -> Unit
            else -> return null
        }
        return when (end) {
            "flac" -> "audio/flac"; "mp3" -> "audio/mpeg"; "ogg", "opus" -> "audio/ogg"; "wav" -> "audio/wav"; "webm" -> "audio/webm"
            "alac", "dsf", "dff", "aif", "aiff", "ec3", "ac3", "eac3" -> null
            else -> "audio/mp4"
        }
    }
}
