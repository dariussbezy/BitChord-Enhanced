package com.bitchord.app.player

import android.annotation.SuppressLint
import android.content.Context
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.music.bitchord.data.http.Http
import com.music.bitchord.data.innertube.CipherUnlockBridge
import com.music.bitchord.data.innertube.Innertube
import com.music.bitchord.data.innertube.PlaybackTokenBridge
import java.io.ByteArrayInputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject

/** A page nobody sees, for the scripts YouTube wants run. It can load nothing itself. */
@SuppressLint("SetJavaScriptEnabled")
private class ScriptPage private constructor(context: Context, agent: String?) {
    private val waiting = ConcurrentHashMap<Int, CompletableDeferred<String>>()
    private val numbers = AtomicInteger()
    private val loaded = CompletableDeferred<Unit>()
    /** Texts too long for a call: the page fetches them by name. */
    val texts = ConcurrentHashMap<String, String>()

    private inner class Host {
        @JavascriptInterface fun done(id: Int, value: String) { waiting.remove(id)?.complete(value) }
        @JavascriptInterface fun failed(id: Int, why: String) { waiting.remove(id)?.completeExceptionally(IllegalStateException(why)) }
        @JavascriptInterface fun text(name: String): String = texts[name].orEmpty()
    }

    private val view = WebView(context).apply {
        settings.javaScriptEnabled = true
        settings.blockNetworkLoads = true
        if (agent != null) settings.userAgentString = agent
        addJavascriptInterface(Host(), "Host")
        webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) { loaded.complete(Unit) }
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                if (request.isForMainFrame) null else WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
        }
    }

    /** The body of an async function; what it returns comes back as text. */
    suspend fun run(body: String): String {
        val id = numbers.incrementAndGet()
        val answer = CompletableDeferred<String>()
        waiting[id] = answer
        withContext(Dispatchers.Main) {
            view.evaluateJavascript("(async function(){$body})().then(v=>Host.done($id,String(v)),e=>Host.failed($id,String(e)))", null)
        }
        return withTimeout(20_000) { answer.await() }
    }

    suspend fun close() = withContext(Dispatchers.Main) { view.destroy() }

    companion object {
        suspend fun open(context: Context, html: String, agent: String? = null): ScriptPage = withContext(Dispatchers.Main) {
            ScriptPage(context, agent).also {
                it.view.loadDataWithBaseURL("https://www.youtube.com", html, "text/html", "utf-8", null)
                withTimeout(15_000) { it.loaded.await() }
            }
        }
    }
}

/** What YouTube asks of a player: its script's transforms, and the token its web pages carry. */
object YouTubeWeb {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var context: Context

    fun install(context: Context) {
        this.context = context.applicationContext
        CipherUnlockBridge.setImpl(Cipher)
        PlaybackTokenBridge.register(Tokens)
    }

    private fun asset(name: String) = context.assets.open("youtube/$name").bufferedReader().use { it.readText() }

    // ---- The player script -------------------------------------------------

    private object Cipher : CipherUnlockBridge.Impl {
        private val lock = Mutex()
        private var player: String? = null
        private var page: ScriptPage? = null

        private suspend fun playerText(): String {
            player?.let { return it }
            val hash = Regex("player\\\\?/([a-z0-9]{8})\\\\?/").find(Http.getText("https://www.youtube.com/iframe_api"))?.groupValues?.get(1)
                ?: error("iframe_api hash not found")
            val text = Http.getText("https://www.youtube.com/s/player/$hash/player_ias.vflset/en_GB/base.js")
            check(text.isNotEmpty() && text.length <= 5 * 1024 * 1024) { "Player script request failed" }
            return text.also { player = it }
        }

        private suspend fun solve(kind: String, challenge: String): String = lock.withLock {
            val ready = page ?: ScriptPage.open(context, "<html><body></body></html>").also { made ->
                made.texts["lib"] = asset("yt.solver.lib.js")
                made.texts["core"] = asset("yt.solver.core.js")
                made.texts["player"] = playerText()
                made.run(
                    """(0,eval)(Host.text('lib'));(0,eval)('var meriyah=lib.meriyah;var astring=lib.astring;');(0,eval)(Host.text('core'));
                    var out=jsc({type:'player',player:Host.text('player'),output_preprocessed:true,requests:[]});
                    window.solved={};Function('_result',out.preprocessed_player)(window.solved);return 'ready';""",
                )
                made.texts.clear()
                page = made
            }
            val answer = ready.run("var f=window.solved['$kind'];if(!f)throw 'Player JavaScript has no $kind transform';return f(${JSONObject.quote(challenge)});")
            check(answer.isNotEmpty() && answer != "undefined" && answer != "null" && !answer.startsWith("enhanced_except_")) { "Player $kind transform returned no solution" }
            answer
        }

        private suspend fun transformed(url: String): String {
            val at = android.net.Uri.parse(url)
            val challenge = at.getQueryParameter("n")?.takeIf { it.isNotEmpty() } ?: return url
            return with(url, "n", solve("n", challenge))
        }

        private fun with(url: String, key: String, value: String): String {
            val base = url.substringBefore('?')
            val kept = url.substringAfter('?', "").split('&').filter { it.isNotEmpty() && it.substringBefore('=') != key }
            return base + "?" + (kept + "$key=${android.net.Uri.encode(value)}").joinToString("&")
        }

        private fun answer(callback: CipherUnlockBridge.ResultCallback, work: suspend () -> String) {
            scope.launch {
                try { callback.onResult(work(), null) } catch (e: Exception) { callback.onResult(null, e.message ?: e.toString()) }
            }
        }

        override fun signatureTimestamp(callback: CipherUnlockBridge.ResultCallback) = answer(callback) {
            Regex("(?:signatureTimestamp|sts)\\s*[:=]\\s*(\\d{5})").find(playerText())?.groupValues?.get(1) ?: error("signatureTimestamp not found in base.js")
        }

        override fun unlockCipher(videoId: String, cipher: String, callback: CipherUnlockBridge.ResultCallback) = answer(callback) {
            val parts = cipher.split('&').associate { android.net.Uri.decode(it.substringBefore('=')) to android.net.Uri.decode(it.substringAfter('=', "")) }
            val base = parts["url"] ?: error("signatureCipher missing url/s")
            val signature = parts["s"] ?: error("signatureCipher missing url/s")
            transformed(with(base, parts["sp"] ?: "signature", solve("sig", signature)))
        }

        override fun transformUrl(url: String, callback: CipherUnlockBridge.ResultCallback) = answer(callback) { transformed(url) }
    }

    // ---- The web page's token ----------------------------------------------

    private object Tokens : PlaybackTokenBridge.Provider {
        private const val AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.3"
        private class Session(val page: ScriptPage, val streaming: String, val until: Long)
        private var key = ""
        private var session: Deferred<Session>? = null
        private val lock = Any()

        override fun generate(videoId: String, visitorData: String, callback: PlaybackTokenBridge.TokenCallback) {
            scope.launch {
                try {
                    val ready = ready(visitorData)
                    val token = withTimeout(8_000) { mint(ready.page, videoId) }
                    callback.onResult(token, ready.streaming)
                } catch (_: Exception) {
                    callback.onResult(null, null)
                }
            }
        }

        override fun invalidate() = synchronized(lock) { session = null }

        private suspend fun ready(visitor: String): Session {
            val wanted = "${Innertube.sessionGeneration}:$visitor"
            val flight = synchronized(lock) {
                val now = session
                val stale = now != null && now.isCompleted && runCatching { now.getCompleted().until < System.currentTimeMillis() }.getOrDefault(true)
                if (key == wanted && now != null && !stale) now
                else scope.async { prepare(visitor) }.also { key = wanted; session = it }
            }
            return try { flight.await() } catch (e: Exception) {
                synchronized(lock) { if (session === flight) session = null }
                throw e
            }
        }

        private suspend fun ask(answer: String?): String {
            val reply = CompletableDeferred<String>()
            PlaybackTokenBridge.challenge(answer) { json, message ->
                if (json != null) reply.complete(json) else reply.completeExceptionally(IllegalStateException(message))
            }
            return reply.await()
        }

        private suspend fun prepare(visitor: String): Session {
            val page = ScriptPage.open(context, asset("po_token.html"), AGENT)
            page.texts["challenge"] = challenge(ask(null)).toString()
            val answer = page.run("window.bitChordSignal=await runBotGuard(JSON.parse(Host.text('challenge')));return window.bitChordSignal.botguardResponse;")
            val integrity = JSONArray(ask(answer))
            val bytes = bytes(integrity.getString(0)).joinToString(",") { (it.toInt() and 0xFF).toString() }
            page.run("await createPoTokenMinter(window.bitChordSignal.webPoSignalOutput,new Uint8Array([$bytes]));return 'ready';")
            val seconds = integrity.getDouble(1)
            return Session(page, mint(page, visitor), System.currentTimeMillis() + ((seconds - 600).coerceAtLeast(0.0) * 1000).toLong())
        }

        private suspend fun mint(page: ScriptPage, identifier: String): String {
            val input = identifier.encodeToByteArray().joinToString(",") { (it.toInt() and 0xFF).toString() }
            val numbers = page.run("return Array.from(await obtainPoToken(new Uint8Array([$input]))).join(',');")
            val bytes = numbers.split(',').map { it.toInt().toByte() }.toByteArray()
            return Base64.encodeToString(bytes, Base64.NO_WRAP).replace('+', '-').replace('/', '_')
        }

        private fun bytes(text: String): ByteArray {
            val plain = text.replace('-', '+').replace('_', '/').replace('.', '=')
            return Base64.decode(plain + "=".repeat((4 - plain.length % 4) % 4), Base64.DEFAULT)
        }

        private fun challenge(raw: String): JSONObject {
            val outer = JSONArray(raw)
            val coded = if (outer.length() > 1) outer.opt(1) as? String else null
            val values = if (coded != null) JSONArray(bytes(coded).map { (it + 97).toByte() }.toByteArray().decodeToString()) else outer.getJSONArray(0)
            val scripts = values.getJSONArray(1)
            val script = (0 until scripts.length()).firstNotNullOf { scripts.opt(it) as? String }
            return JSONObject().put("messageId", values.get(0)).put("interpreterHash", values.get(3)).put("program", values.getString(4))
                .put("globalName", values.getString(5)).put("clientExperimentsStateBlob", values.opt(7))
                .put("interpreterJavascript", JSONObject().put("privateDoNotAccessOrElseSafeScriptWrappedValue", script))
        }
    }
}
