package com.bitchord.app.player

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.bitchord.app.data.Auth
import com.bitchord.app.data.Prefs
import com.bitchord.app.ui.kit.tr
import com.music.bitchord.data.listentogether.PartyCoordinator
import com.music.bitchord.data.listentogether.PartyDriftJudge
import com.music.bitchord.data.listentogether.PartyOutgoingJson
import com.music.bitchord.data.listentogether.PartyPreview
import com.music.bitchord.data.listentogether.PartySocketBridge
import com.music.bitchord.data.listentogether.PartyState
import com.music.bitchord.data.listentogether.PartyTrack
import com.music.bitchord.data.settings.AppSettings
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** Several phones, one queue: the party, and this phone keeping step with it. */
object Party {
    var state by mutableStateOf(PartyState()); private set
    var busy by mutableStateOf(false); private set
    var failure by mutableStateOf<String?>(null)
    private val all get() = PartyCoordinator
    private var following: Job? = null
    private val judge = PartyDriftJudge()
    private var loaded: String? = null
    private var pausedByParty = false
    private var touchedAt: Long? = null
    private var own = false
    private var reported = -1L

    val now: Long get() = SystemClock.elapsedRealtime()
    val inParty get() = state.inParty
    val code: String get() = all.session.code
    val link: String? get() = all.inviteLink()
    val hasServer: Boolean get() { Prefs.epoch; return all.defaultServer().isNotEmpty() }
    var server: String get() = Prefs.string("listen_together_server"); set(value) = AppSettings.setListenTogetherServer(value)
    val nickname: String get() = Prefs.string("listen_together_nickname").ifEmpty { Auth.accountName.orEmpty() }
    val positionMs: Long? get() = all.session.current.takeIf { it.clockSynced }?.let { all.session.correctedPosition(it.playback, now) }

    fun install() {
        PartySocketBridge.setImpl(Socket)
        all.localNowMs = { now }
        all.onStateChanged = { new -> Player.scope.launch { state = new; if (all.membership != null) follow() else rest() } }
        Player.hooks.intent = { if (!own) { pausedByParty = false; if (following != null) touchedAt = now } }
    }

    private suspend fun <T> doing(act: suspend () -> T): T? { busy = true; failure = null; return try { act() } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e.message?.ifEmpty { null } ?: tr("Couldn’t reach the party server."); null } finally { busy = false; state = all.session.current } }
    suspend fun create(name: String, size: Int): Boolean { AppSettings.setListenTogetherNickname(name); return doing { all.create(name, true); if (size != 5) all.setMaxMembers(size); true } ?: false }
    suspend fun look(code: String): PartyPreview? = doing { all.preview(code) }
    suspend fun join(code: String, name: String): Boolean { AppSettings.setListenTogetherNickname(name); return doing { all.join(code, name); true } ?: false }
    suspend fun leave() { doing { all.leave() } }

    fun entry(track: PartyTrack) = QueueEntry(track.videoId, track.title, track.artist, "yt:${track.videoId}", track.thumbnailUrl, fromAutoplay = track.fromAutoplay)
    private fun track(entry: QueueEntry) = PartyTrack(entry.videoId ?: entry.id, entry.title, entry.artist, entry.thumbnailUrl, (entry.durationSeconds * 1000).toLong().takeIf { it > 0 }, entry.fromAutoplay)
    /** A song for everybody; false when only the host may choose. */
    fun play(entry: QueueEntry): Boolean { val track = track(entry); if (!all.setTrack(track)) return false; all.queueAdd(listOf(track)); return true }
    fun add(entry: QueueEntry) = all.queueAdd(listOf(track(entry)))

    // ---- Keeping step ------------------------------------------------------

    private fun follow() { if (following != null) return; judge.reset(); loaded = null; pausedByParty = false; touchedAt = null; following = Player.scope.launch { while (isActive) { step(); delay(700) } } }
    private fun rest() { following?.cancel(); following = null; judge.reset(); loaded = null; pausedByParty = false; touchedAt = null }
    private inline fun quietly(act: () -> Unit) { own = true; try { act() } finally { own = false } }

    private fun step() {
        val party = all.session.current; if (!party.inParty) return rest()
        val playback = party.playback; val song = playback.track
        if (song != null && song.videoId != loaded) { pausedByParty = false; loaded = song.videoId; if (Player.current?.videoId != song.videoId) quietly { Player.play(listOf(entry(song))) }; return }
        if (song == null && loaded != null) { quietly { Player.pause() }; loaded = null; return }
        // A song this phone's owner began is everybody's now.
        val mine = Player.current
        if (touchedAt != null && mine != null && mine.videoId != null && mine.videoId != loaded && party.canControl) { loaded = mine.videoId; play(mine); return }
        val there = positionMs ?: playback.positionMs
        if (pausedByParty && playback.isPlaying) { pausedByParty = false; if (!Player.isPlaying && mine?.videoId == loaded) { quietly { Player.seek(there / 1000.0); Player.toggle() }; return } }
        when (val what = judge.onTick(there, (Player.now() * 1000).toLong(), Player.isPlaying, playback.isPlaying, now)) {
            is PartyDriftJudge.Decision.Seek -> quietly { Player.seek(what.seekToMs / 1000.0) }
            PartyDriftJudge.Decision.Pause -> if (Player.isPlaying) { pausedByParty = true; quietly { Player.pause() } }
            else -> Unit
        }
        touchedAt?.let { if (now - it > 4_500) touchedAt = null }
        if (party.canControl && touchedAt == null) { val at = (Player.now() * 1000).toLong(); if (reported < 0 || kotlin.math.abs(at - reported) >= 1_000 || !Player.isPlaying) { reported = at; all.report(at, Player.isPlaying) } }
    }

    // ---- The line to the server --------------------------------------------

    private object Socket : PartySocketBridge.Impl {
        private val client by lazy { OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS).build() }
        @Volatile private var live: WebSocket? = null
        private var loop: Job? = null

        override fun connect(base: String, code: String, token: String, onFrame: PartySocketBridge.FrameCallback) {
            stop()
            val clean = base.trim(); val address = (if (clean.startsWith("http://") || clean.startsWith("https://")) clean else "https://$clean") + "/ws/parties/$code"
            loop = Player.scope.launch {
                var attempt = 0
                while (isActive) {
                    val ended = CompletableDeferred<Boolean>()
                    val socket = client.newWebSocket(Request.Builder().url(address).header("Authorization", "Bearer $token").build(), object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) { attempt = 0 }
                        override fun onMessage(webSocket: WebSocket, text: String) { if (text.isEmpty()) return; onFrame.onFrame(text); if (Regex("\"type\"\\s*:\\s*\"bye\"").containsMatchIn(text)) ended.complete(true) }
                        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
                        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { if (ended.complete(false)) onFrame.onFrame(null) }
                        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { if (ended.isCompleted) return; when (response?.code) { 401 -> { onFrame.onTerminal("bad_token"); ended.complete(true) }; 404 -> { onFrame.onTerminal("no_such_party"); ended.complete(true) }; else -> if (ended.complete(false)) onFrame.onFrame(null) } }
                    })
                    live = socket
                    val ping = launch { while (isActive) { delay(if (attempt == 0) 5_000 else 1_000); socket.send(PartyOutgoingJson.ping(now)) } }
                    launch { delay(300); socket.send(PartyOutgoingJson.ping(now)) }
                    val over = try { ended.await() } finally { ping.cancel(); live = null; socket.cancel() }
                    if (over) break
                    attempt++; delay((500L shl attempt.coerceAtMost(6)).coerceAtMost(30_000))
                }
            }
        }
        override fun stop() { loop?.cancel(); loop = null; live?.close(1001, null); live = null }
        override fun sendRaw(json: String) { live?.send(json) }
    }
}
