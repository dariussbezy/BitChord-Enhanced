package com.bitchord.app.player

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import org.json.JSONArray
import org.json.JSONObject

/** A speaker or television on the network that Google Cast reaches. */
data class CastDevice(val id: String, val name: String, val model: String, val address: InetAddress, val port: Int)

/** What announces itself on the network under one kind of service. */
internal class Nearby<T : Any>(context: Context, private val type: String, private val read: (NsdServiceInfo) -> T?, private val changed: (List<T>) -> Unit) {
    private val manager = context.applicationContext.getSystemService(NsdManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val found = java.util.TreeMap<String, T>(String.CASE_INSENSITIVE_ORDER)
    /** Android asks for one service's address at a time. */
    private val waiting = ArrayDeque<NsdServiceInfo>()
    private var asking = false
    private var stopped = false

    private val listener = object : NsdManager.DiscoveryListener {
        override fun onServiceFound(service: NsdServiceInfo) { main.post { waiting += service; ask() } }
        override fun onServiceLost(service: NsdServiceInfo) { main.post { if (found.remove(service.serviceName) != null) tell() } }
        override fun onDiscoveryStarted(type: String) = Unit
        override fun onDiscoveryStopped(type: String) = Unit
        override fun onStartDiscoveryFailed(type: String, code: Int) = Log.note("network: looking for services failed ($code)")
        override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
    }

    fun start() { runCatching { manager.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener) } }
    fun stop() { stopped = true; runCatching { manager.stopServiceDiscovery(listener) } }
    private fun tell() { if (!stopped) changed(found.values.toList()) }

    @Suppress("DEPRECATION")
    private fun ask() {
        if (asking || stopped) return
        val next = waiting.removeFirstOrNull() ?: return
        asking = true
        runCatching {
            manager.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(service: NsdServiceInfo, code: Int) { main.post { asking = false; ask() } }
                override fun onServiceResolved(service: NsdServiceInfo) {
                    main.post {
                        read(service)?.let { found[next.serviceName] = it }
                        tell()
                        asking = false
                        ask()
                    }
                }
            })
        }.onFailure { asking = false }
    }
}

private fun castDevice(service: NsdServiceInfo): CastDevice? {
    fun text(key: String) = service.attributes[key]?.toString(Charsets.UTF_8)
    @Suppress("DEPRECATION") return service.host?.let { CastDevice(text("id") ?: service.serviceName, text("fn") ?: service.serviceName, text("md").orEmpty(), it, service.port) }
}
internal fun castDevices(context: Context, changed: (List<CastDevice>) -> Unit) = Nearby(context, "_googlecast._tcp", ::castDevice) { all -> changed(all.sortedBy { it.name.lowercase() }) }

/** One message of the protocol: a protobuf of seven fields, written and read by hand. */
internal class CastMessage(val source: String, val destination: String, val namespace: String, val payload: String) {
    fun encode(): ByteArray {
        val out = ByteArrayOutputStream()
        fun varint(value: Int) { var v = value; while (v >= 0x80) { out.write(v and 0x7F or 0x80); v = v ushr 7 }; out.write(v) }
        fun number(field: Int, value: Int) { varint(field shl 3); varint(value) }
        fun text(field: Int, value: String) { val bytes = value.toByteArray(); varint(field shl 3 or 2); varint(bytes.size); out.write(bytes) }
        number(1, 0); text(2, source); text(3, destination); text(4, namespace); number(5, 0); text(6, payload)
        return out.toByteArray()
    }

    companion object {
        const val CONNECTION = "urn:x-cast:com.google.cast.tp.connection"
        const val HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
        const val RECEIVER = "urn:x-cast:com.google.cast.receiver"
        const val MEDIA = "urn:x-cast:com.google.cast.media"
        const val MOST = 64 * 1024

        /** Null for bytes that are not a message. */
        fun decode(data: ByteArray): CastMessage? {
            var at = 0
            fun varint(): Long? {
                var value = 0L; var shift = 0
                while (at < data.size && shift < 64) { val byte = data[at++].toInt(); value = value or ((byte and 0x7F).toLong() shl shift); if (byte and 0x80 == 0) return value; shift += 7 }
                return null
            }
            val texts = HashMap<Int, String>()
            while (at < data.size) {
                val tag = varint() ?: return null
                when ((tag and 7).toInt()) {
                    0 -> varint() ?: return null
                    2 -> {
                        val length = varint() ?: return null
                        if (length < 0 || length > data.size - at) return null
                        texts[(tag shr 3).toInt()] = String(data, at, length.toInt(), Charsets.UTF_8)
                        at += length.toInt()
                    }
                    else -> return null
                }
            }
            val (source, destination, namespace) = Triple(texts[2], texts[3], texts[4])
            return if (source.isNullOrEmpty() || destination.isNullOrEmpty() || namespace.isNullOrEmpty()) null else CastMessage(source, destination, namespace, texts[6].orEmpty())
        }
    }
}

internal interface CastTransport {
    fun send(message: CastMessage)
    fun close()
    var onMessage: (CastMessage) -> Unit
    var onClose: (Exception?) -> Unit
}

/** The encrypted line to a receiver, kept alive by a beat every five seconds. */
internal class CastConnection(private val device: CastDevice, private val sender: String) : CastTransport {
    override var onMessage: (CastMessage) -> Unit = {}
    override var onClose: (Exception?) -> Unit = {}
    private val main = Handler(Looper.getMainLooper())
    private val writer: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { Thread(it, "cast").apply { isDaemon = true } }
    @Volatile private var socket: SSLSocket? = null
    @Volatile private var ended = false
    @Volatile private var missed = 0
    /** This phone's address as the receiver sees it. */
    @Volatile var localAddress: String? = null; private set

    fun start() {
        writer.execute {
            try {
                // Receivers sign for themselves; the line is private to this network either way.
                val anyone = object : X509TrustManager {
                    override fun checkClientTrusted(chain: Array<X509Certificate>, type: String) = Unit
                    override fun checkServerTrusted(chain: Array<X509Certificate>, type: String) = Unit
                    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                }
                val context = SSLContext.getInstance("TLS").apply { init(null, arrayOf(anyone), SecureRandom()) }
                val made = context.socketFactory.createSocket() as SSLSocket
                made.connect(InetSocketAddress(device.address, device.port), 8_000)
                made.startHandshake()
                if (ended) return@execute made.close()
                socket = made
                localAddress = made.localAddress.let { if (it is Inet4Address) it.hostAddress else "[${it.hostAddress?.substringBefore('%')}]" }
                Thread({ listen(made) }, "cast-reader").apply { isDaemon = true }.start()
                writer.scheduleWithFixedDelay({
                    if (missed >= 3) return@scheduleWithFixedDelay finish(IOException("no heartbeat"))
                    missed++
                    write(CastMessage(sender, "receiver-0", CastMessage.HEARTBEAT, """{"type":"PING"}"""))
                }, 5, 5, TimeUnit.SECONDS)
            } catch (e: Exception) { finish(e) }
        }
    }

    override fun send(message: CastMessage) { if (!writer.isShutdown) runCatching { writer.execute { write(message) } } }

    private fun write(message: CastMessage) {
        val out = socket?.outputStream ?: return
        val body = message.encode()
        try {
            out.write(byteArrayOf((body.size ushr 24).toByte(), (body.size ushr 16).toByte(), (body.size ushr 8).toByte(), body.size.toByte()) + body)
            out.flush()
        } catch (e: IOException) { finish(e) }
    }

    private fun listen(socket: SSLSocket) {
        try {
            val input = DataInputStream(socket.inputStream.buffered())
            while (!ended) {
                val length = input.readInt()
                if (length !in 0..CastMessage.MOST) throw IOException("malformed frame")
                val message = CastMessage.decode(ByteArray(length).also(input::readFully)) ?: throw IOException("malformed message")
                missed = 0
                if (message.namespace == CastMessage.HEARTBEAT) { if ("PING" in message.payload) send(CastMessage(sender, message.source, CastMessage.HEARTBEAT, """{"type":"PONG"}""")) }
                else main.post { if (!ended) onMessage(message) }
            }
        } catch (e: Exception) { finish(e) }
    }

    /** What was sent before this still goes out. */
    override fun close() {
        if (ended) return
        ended = true
        runCatching { writer.execute { runCatching { socket?.close() } } }
        writer.shutdown()
    }

    private fun finish(error: Exception?) {
        if (ended) return
        ended = true
        runCatching { socket?.close() }
        writer.shutdownNow()
        main.post { onClose(error) }
    }
}

/** What is said to a receiver and what it answers: the player it runs, the song in it, where that is. */
internal class CastSession(private val sender: String, private val clock: () -> Long = SystemClock::elapsedRealtime) {
    sealed interface Event {
        data object Ready : Event
        data object Status : Event
        data object Finished : Event
        data object TrackFailed : Event
        class Closed(val error: Exception?) : Event
    }
    enum class Play { Loading, Playing, Paused, Ended }

    var onEvent: ((Event) -> Unit)? = null
    var ready = false; private set
    var play = Play.Ended; private set
    var duration = 0.0; private set
    var volume = 1f; private set
    private var transport: CastTransport? = null
    private var transportId: String? = null
    private var appSession: String? = null
    private var mediaSession: Int? = null
    private var next = 1
    private var pendingLoad: Int? = null
    private var replaced: Int? = null
    private var ended: Int? = null
    private var reported = 0.0
    private var reportedAt = 0L
    /** Until the receiver has moved, what it says of its place is from before. */
    private var pendingSeek: Pair<Int, Long>? = null

    val position: Double
        get() {
            if (play != Play.Playing) return reported
            val now = reported + (clock() - reportedAt) / 1000.0
            return if (duration > 0) minOf(now, duration) else now
        }

    fun open(over: CastTransport) {
        transport = over
        over.onMessage = ::receive
        over.onClose = ::end
        connect("receiver-0")
        send(CastMessage.RECEIVER, "receiver-0", JSONObject().put("type", "LAUNCH").put("requestId", next++).put("appId", PLAYER))
    }

    fun close() {
        val transport = transport ?: return
        onEvent = null
        appSession?.let { send(CastMessage.RECEIVER, "receiver-0", JSONObject().put("type", "STOP").put("requestId", next++).put("sessionId", it)) }
        transportId?.let { send(CastMessage.CONNECTION, it, JSONObject().put("type", "CLOSE")) }
        send(CastMessage.CONNECTION, "receiver-0", JSONObject().put("type", "CLOSE"))
        this.transport = null
        ready = false
        transport.close()
    }

    fun load(url: String, type: String, title: String, artist: String?, album: String?, artwork: String?, seconds: Double?, at: Double, autoplay: Boolean) {
        val to = transportId ?: return
        val id = next++
        pendingLoad = id
        replaced = mediaSession
        pendingSeek = null
        play = Play.Loading
        reported = at
        duration = seconds ?: 0.0
        val about = JSONObject().put("metadataType", 3).put("title", title).putOpt("artist", artist).putOpt("albumName", album)
        if (artwork != null) about.put("images", JSONArray().put(JSONObject().put("url", artwork)))
        val media = JSONObject().put("contentId", url).put("contentType", type).put("streamType", "BUFFERED").put("metadata", about)
        if (seconds != null) media.put("duration", seconds)
        send(CastMessage.MEDIA, to, JSONObject().put("type", "LOAD").put("requestId", id).putOpt("sessionId", appSession).put("media", media).put("autoplay", autoplay).put("currentTime", at))
    }

    fun play() { media("PLAY") }
    fun pause() { media("PAUSE") }
    fun refresh() { media("GET_STATUS") }
    fun seek(to: Double) {
        reported = to
        reportedAt = clock()
        pendingSeek = media("SEEK", to)?.let { it to clock() + 3_000 }
    }
    fun changeVolume(level: Float) {
        volume = level.coerceIn(0f, 1f)
        send(CastMessage.RECEIVER, "receiver-0", JSONObject().put("type", "SET_VOLUME").put("requestId", next++).put("volume", JSONObject().put("level", volume.toDouble())))
    }

    private fun receive(message: CastMessage) {
        val said = runCatching { JSONObject(message.payload) }.getOrNull() ?: return
        when (message.namespace) {
            CastMessage.CONNECTION -> if (said.optString("type") == "CLOSE" && (message.source == transportId || message.source == "receiver-0")) end(null)
            CastMessage.RECEIVER -> when (said.optString("type")) {
                "LAUNCH_ERROR" -> end(IOException("refused"))
                "RECEIVER_STATUS" -> said.optJSONObject("status")?.let(::receiverMoved)
            }
            CastMessage.MEDIA -> mediaMoved(said)
        }
    }

    private fun receiverMoved(status: JSONObject) {
        status.optJSONObject("volume")?.let { if (it.has("level")) volume = it.optDouble("level", 1.0).toFloat() }
        val apps = status.optJSONArray("applications")
        val app = apps?.let { list -> (0 until list.length()).map(list::getJSONObject).firstOrNull { it.optString("appId") == PLAYER } }
        val id = app?.optString("transportId")?.ifEmpty { null }
        // Somebody else has taken the receiver, or it was sent away.
        if (id == null) { if (ready) end(null) else tell(Event.Status); return }
        if (ready && id != transportId) return end(null)
        appSession = app.optString("sessionId").ifEmpty { null }
        if (ready) return tell(Event.Status)
        transportId = id
        ready = true
        connect(id)
        tell(Event.Ready)
    }

    private fun mediaMoved(said: JSONObject) {
        when (said.optString("type")) {
            "LOAD_FAILED", "INVALID_REQUEST", "INVALID_PLAYER_STATE" -> {
                if (pendingLoad == null || said.optInt("requestId", -1) != pendingLoad) return
                pendingLoad = null
                play = Play.Ended
                tell(Event.TrackFailed)
            }
            "MEDIA_STATUS" -> {
                val status = said.optJSONArray("status")?.optJSONObject(0) ?: return
                if (!status.has("mediaSessionId")) return
                val id = status.getInt("mediaSessionId")
                if (pendingLoad != null) {
                    if (id == replaced || status.optString("idleReason") in setOf("INTERRUPTED", "CANCELLED")) return
                    pendingLoad = null
                } else if (mediaSession?.let { id < it } == true) return
                mediaSession = id
                apply(status, said.optInt("requestId", -1))
            }
        }
    }

    private fun apply(status: JSONObject, answering: Int) {
        status.optJSONObject("media")?.optDouble("duration", 0.0)?.let { if (it > 0) duration = it }
        pendingSeek?.let { (request, until) -> if (answering == request || clock() > until) pendingSeek = null }
        if (pendingSeek == null) { reported = if (status.has("currentTime")) status.optDouble("currentTime", 0.0) else position; reportedAt = clock() }
        when (status.optString("playerState")) {
            "PLAYING" -> play = Play.Playing
            "PAUSED" -> play = Play.Paused
            "IDLE" -> {
                val reason = status.optString("idleReason")
                if (reason.isEmpty()) play = Play.Loading
                else {
                    play = Play.Ended
                    if (ended == mediaSession) return
                    ended = mediaSession
                    if (reason == "FINISHED") return tell(Event.Finished)
                    if (reason == "ERROR") return tell(Event.TrackFailed)
                }
            }
            else -> play = Play.Loading
        }
        tell(Event.Status)
    }

    private fun end(error: Exception?) {
        val transport = transport ?: return
        this.transport = null
        ready = false
        transport.close()
        tell(Event.Closed(error))
    }

    private fun tell(event: Event) { onEvent?.invoke(event) }
    private fun connect(to: String) = send(CastMessage.CONNECTION, to, JSONObject().put("type", "CONNECT"))
    private fun media(type: String, at: Double? = null): Int? {
        val to = transportId ?: return null
        val session = mediaSession ?: return null
        if (pendingLoad != null) return null
        val id = next++
        send(CastMessage.MEDIA, to, JSONObject().put("type", type).put("requestId", id).put("mediaSessionId", session).apply { if (at != null) put("currentTime", at) })
        return id
    }
    private fun send(namespace: String, to: String, payload: JSONObject) { transport?.send(CastMessage(sender, to, namespace, payload.toString())) }

    companion object { const val PLAYER = "CC1AD845" }
}
