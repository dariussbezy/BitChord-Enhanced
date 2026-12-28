package com.bitchord.app.player

import com.bitchord.app.data.Files
import com.bitchord.app.data.Prefs
import com.bitchord.app.data.Secrets
import com.music.bitchord.data.discord.DiscordBridge
import com.music.bitchord.data.settings.AppSettings
import java.util.concurrent.TimeUnit
import kotlin.math.pow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** What plays, on the listener's Discord profile. The line is there only while there is something to tell. */
object Discord {
    private val client by lazy { OkHttpClient.Builder().readTimeout(0, TimeUnit.SECONDS).build() }
    private var socket: WebSocket? = null
    private var turn = 0
    private var ready = false
    private var answered = true
    private var last: Long = 0
    private var failures = 0
    private var beat: Job? = null
    private var again: Job? = null
    private var rest: Job? = null
    private var presence: String? = null
    private var request = 0
    private var told: String? = null
    private val token: String get() = Secrets.get("discord_token").orEmpty()
    /** Kept beside the token: opening the keystore every second is work. */
    var connected = false; private set
    private val wanted: Boolean get() = connected && Prefs.bool("discord_rpc_enabled", true)

    fun start() {
        Player.scope.launch(Dispatchers.IO) { connected = token.isNotEmpty() }
        var playing = false; var song: String? = null; var place = 0.0
        Player.hooks.changed += {
            val now = Player.isPlaying; val id = Player.current?.id
            if (now && (!playing || id != song)) publish() else if (!now && playing) rest = Player.scope.launch { delay(180_000); close() }
            if (now) rest?.cancel()
            playing = now; song = id
        }
        // A better file has landed, or the listener has moved in the song.
        Player.hooks.second += {
            val at = Player.now(); val moved = kotlin.math.abs(at - place) > 4; place = at
            if (wanted && Player.isPlaying && (moved || quality() != told)) publish()
        }
    }

    /** A setting was moved, or somebody signed in. */
    fun changed() { connected = token.isNotEmpty(); if (!wanted) close() else if (Player.isPlaying) publish() }
    fun forget() { close(); AppSettings.setDiscordToken(""); AppSettings.setDiscordUsername(""); connected = false }

    private fun close() { presence = null; failures = 0; again?.cancel(); drop() }

    private fun quality(): String? = if (!Prefs.bool("discord_show_audio_quality", true)) null else Player.nerd?.let { line(it.codec, it.kbps.toInt(), it.sampleRate.toInt(), it.channels.toInt(), it.bitDepth.toInt()) }

    private fun publish() {
        if (!wanted) return
        val entry = Player.current ?: return
        val mine = ++request; val asked = System.currentTimeMillis(); val at = (Player.now() * 1000).toLong(); val speed = Player.speed.toFloat()
        told = quality()
        fun tell(picture: String?) {
            val text = DiscordBridge.presencePayload(entry.title, entry.artist, entry.albumName, at + ((System.currentTimeMillis() - asked) * speed).toLong(), (Player.duration * 1000).toLong(), speed, entry.videoId, picture, told)
            presence = text
            if (ready) socket?.send(text) else if (socket == null && again?.isActive != true) open()
        }
        val known = DiscordBridge.cachedArtwork(entry.thumbnailUrl)
        tell(known)
        if (known == null && entry.thumbnailUrl != null) DiscordBridge.resolveArtwork(token, entry.thumbnailUrl) { picture -> if (picture != null) Player.scope.launch { if (mine == request && wanted) tell(picture) } }
    }

    private fun open() {
        drop()
        val mine = turn
        socket = client.newWebSocket(Request.Builder().url("wss://gateway.discord.gg/?v=9&encoding=json").build(), object : WebSocketListener() {
            private fun main(body: () -> Unit) { Player.scope.launch { if (mine == turn) body() } }
            override fun onMessage(webSocket: WebSocket, text: String) = main { hear(text) }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = main { later(code) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = main { later(null) }
        })
    }
    private fun drop() { turn++; beat?.cancel(); ready = false; answered = true; last = 0; socket?.close(1000, null); socket = null }

    private fun later(code: Int?) {
        drop()
        // Refused for what it is, not for the moment: asking again would only be refused again.
        if (code in setOf(4004, 4010, 4011, 4012, 4013, 4014)) { Log.note("discord closed the line with $code"); presence = null; return }
        if (presence == null || !wanted) return
        failures++
        again = Player.scope.launch { delay((minOf(60.0, 2.0.pow(minOf(failures, 6))) * 1000).toLong()); if (wanted && presence != null) open() }
    }

    private fun hear(text: String) {
        val said = runCatching { Files.json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
        said["s"]?.takeIf { it != JsonNull }?.jsonPrimitive?.contentOrNull?.toLongOrNull()?.let { last = it }
        when (said["op"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()) {
            10 -> {
                val every = said["d"]?.jsonObject?.get("heartbeat_interval")?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()?.toLong() ?: return
                beat?.cancel()
                beat = Player.scope.launch { while (true) { delay(maxOf(5_000, every)); if (!answered) { later(null); break }; pulse() } }
                socket?.send(DiscordBridge.identifyPayload(token))
            }
            0 -> if (said["t"]?.jsonPrimitive?.contentOrNull == "READY") { ready = true; failures = 0; presence?.let { socket?.send(it) } }
            1 -> pulse()
            11 -> answered = true
            7, 9 -> later(null)
        }
    }
    private fun pulse() { answered = false; socket?.send(DiscordBridge.heartbeatPayload(last)) }

    // ---- What the sound is, in one line --------------------------------------

    internal fun line(codec: String, kbps: Int, rate: Int, channels: Int, bits: Int): String? {
        val kind = codec.lowercase()
        val lossless = kind.endsWith("flac") || kind.endsWith("alac") || kind.endsWith("raw") || kind == "pcm" || kind == "pcm float" || kind.startsWith("dsd")
        val name = if (kind.endsWith("eac3-joc")) "◗◖ Dolby Atmos" else if (!lossless) return null else if (bits > 16 || rate > 48_000) "Hi-Res Lossless" else "Lossless"
        val parts = mutableListOf(name, when { kind.endsWith("eac3-joc") -> "E-AC-3 JOC"; kind.endsWith("raw") -> "PCM"; else -> codec.substringAfterLast('/').uppercase() })
        if (kbps > 0) parts += "$kbps kbps"
        if (bits > 0) parts += "$bits-bit"
        fun short(value: Double, unit: String) = "%.4f".format(java.util.Locale.ROOT, value).trimEnd('0').trimEnd('.') + " " + unit
        if (rate > 0) parts += if (rate >= 1_000_000) short(rate / 1e6, "MHz") else "%.1f".format(java.util.Locale.ROOT, rate / 1000.0).removeSuffix(".0") + " kHz"
        if (channels > 0) parts += when (channels) { 1 -> "Mono"; 2 -> "Stereo"; else -> "$channels ch" }
        return parts.joinToString(" · ").take(128).trim()
    }
}
