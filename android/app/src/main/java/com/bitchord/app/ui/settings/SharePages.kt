package com.bitchord.app.ui.settings

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.bitchord.app.data.Prefs
import com.bitchord.app.data.Secrets
import com.bitchord.app.player.Discord
import com.bitchord.app.player.Player
import com.bitchord.app.ui.kit.Detent
import com.bitchord.app.ui.kit.LocalCloseSheet
import com.bitchord.app.ui.kit.RoundButton
import com.bitchord.app.ui.kit.SheetBar
import com.bitchord.app.ui.kit.Sheets
import com.bitchord.app.ui.kit.Spinner
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.colors
import com.bitchord.app.ui.kit.tr
import com.music.bitchord.data.discord.DiscordBridge
import com.music.bitchord.data.scrobbling.ResonanceManager
import com.music.bitchord.data.settings.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun DiscordPage() = SettingsForm("Discord") {
    Prefs.epoch; var connected by remember { mutableStateOf(!Secrets.get("discord_token").isNullOrEmpty()) }
    if (!connected) {
        Section(footer = tr("Discord has no official way for apps to do this, so BitChord signs in as you. That is against Discord’s terms and at your own risk. Your sign-in stays on this device.")) { ButtonRow(tr("Connect to Discord…")) { Sheets.show(Detent.Large) { DiscordSignIn { Discord.changed(); connected = Discord.connected } } } }
        return@SettingsForm
    }
    @Composable fun switch(key: String, title: String, default: Boolean, set: (Boolean) -> Unit) = ToggleRow(tr(title), Prefs.bool(key, default)) { set(it); Discord.changed() }
    val on = Prefs.bool("discord_rpc_enabled", true); val own = Prefs.bool("discord_advanced_mode")
    Section {
        Prefs.string("discord_username").takeIf { it.isNotEmpty() }?.let { ValueRow(tr("Account"), "@$it") }
        switch("discord_rpc_enabled", "Show What You’re Playing", true, AppSettings::setDiscordRpcEnabled)
    }
    if (on) Section {
        switch("discord_use_details", "Show Song in Status", false, AppSettings::setDiscordUseDetails)
        switch("discord_swap_title", "Swap Title and Artist", false, AppSettings::setDiscordSwapTitle)
        switch("discord_show_audio_quality", "Show Audio Quality", true) { Prefs.put("discord_show_audio_quality", it) }
        switch("discord_advanced_mode", "Customize", false, AppSettings::setDiscordAdvancedMode)
    }
    if (on && own) {
        Section(footer = tr("%@ are replaced with the song’s own.", "{song_name}, {artist_name}, {album_name}")) {
            ChoiceRow(tr("Status"), listOf("online" to "Online", "idle" to "Idle", "dnd" to "Do Not Disturb", "invisible" to "Invisible").map { it.first to tr(it.second) }, Prefs.string("discord_status", "online")) { AppSettings.setDiscordStatus(it); Discord.changed() }
            ChoiceRow(tr("Activity"), listOf("listening" to "Listening", "playing" to "Playing", "watching" to "Watching", "competing" to "Competing").map { it.first to tr(it.second) }, Prefs.string("discord_activity_type", "listening")) { AppSettings.setDiscordActivityType(it); Discord.changed() }
            FieldRow(tr("Name"), Prefs.string("discord_activity_name"), "BitChord") { AppSettings.setDiscordActivityName(it) }
        }
        Section(tr("Song Button")) { switch("discord_button_1_visible", "Show Button", true, AppSettings::setDiscordButton1Visible); if (Prefs.bool("discord_button_1_visible", true)) FieldRow(tr("Label"), Prefs.string("discord_button_1_text"), "Listen on YouTube Music") { AppSettings.setDiscordButton1Text(it) } }
        Section(tr("BitChord Button")) { switch("discord_button_2_visible", "Show Button", true, AppSettings::setDiscordButton2Visible); if (Prefs.bool("discord_button_2_visible", true)) FieldRow(tr("Label"), Prefs.string("discord_button_2_text"), "Visit BitChord") { AppSettings.setDiscordButton2Text(it) } }
    }
    Section { ButtonRow(tr("Disconnect"), colors.red) { Discord.forget(); connected = false } }
}

/** Discord's own page; what it leaves behind for itself is what BitChord signs in with. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun DiscordSignIn(onDone: () -> Unit) {
    val close = LocalCloseSheet.current; var name by remember { mutableStateOf<String?>(null) }; var refused by remember { mutableStateOf(false) }
    val state = remember { object { var view: WebView? = null; var taken = false; var tries = 0 } }
    fun clear() { CookieManager.getInstance().removeAllCookies(null); WebStorage.getInstance().deleteAllData() }
    DisposableEffect(Unit) { onDispose { state.view?.run { stopLoading(); destroy() }; state.view = null; clear(); onDone() } }
    fun own(address: String?): Boolean { val host = address?.let(Uri::parse)?.takeIf { it.scheme == "https" }?.host?.lowercase() ?: return false; return listOf("discord.com", "discordapp.com").any { host == it || host.endsWith(".$it") } }
    fun read() {
        val view = state.view ?: return
        val path = view.url?.let(Uri::parse)?.path.orEmpty()
        if (state.taken || !own(view.url) || path.startsWith("/login") || path.startsWith("/register") || state.tries++ > 12) return
        view.evaluateJavascript("(function(){try{var f=document.createElement('iframe');document.body.appendChild(f);var t=f.contentWindow.localStorage.token;document.body.removeChild(f);return t?JSON.parse(t):''}catch(e){return ''}})()") { said ->
            val token = said.orEmpty().trim('"')
            if (state.taken || !own(state.view?.url)) return@evaluateJavascript
            if (token.length < 50 || token.any { it.isWhitespace() } || token.count { it == '.' } != 2) { view.postDelayed(::read, 500); return@evaluateJavascript }
            state.taken = true
            DiscordBridge.validateToken(token) { ok, who -> Player.scope.launch { if (ok) { name = who; Discord.changed() } else refused = true } }
        }
    }
    Column(Modifier.fillMaxSize()) {
        SheetBar("Discord", trailing = { if (name != null) RoundButton("checkmark", tr("Done"), close) })
        Text(name?.let { tr("Signed in as %@", it) } ?: if (refused) tr("Token rejected.") else tr("Sign in to Discord. BitChord reads the token Discord stores locally — never your password."), Type.footnote, if (refused) colors.orange else colors.secondary, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp))
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView({ context -> WebView(context).apply {
                state.view = this
                settings.javaScriptEnabled = true; settings.domStorageEnabled = true; settings.allowFileAccess = false; settings.allowContentAccess = false
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.isForMainFrame && !own(request.url.toString())
                    override fun onPageFinished(view: WebView, url: String?) { state.tries = 0; read() }
                    // Signed in, the page changes its address without loading another.
                    override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) { state.tries = 0; read() }
                }
                CookieManager.getInstance().removeAllCookies { post { WebStorage.getInstance().deleteAllData(); loadUrl("https://discord.com/login") } }
            } }, Modifier.fillMaxSize())
        }
    }
}

@Composable
fun ResonancePage() = SettingsForm("Resonance") {
    Prefs.epoch; val scope = rememberCoroutineScope()
    var server by remember { mutableStateOf(Prefs.string("resonance_server")) }; var user by remember { mutableStateOf(Prefs.string("resonance_username")) }; var key by remember { mutableStateOf(Secrets.get("resonance_api_key").orEmpty()) }
    var checking by remember { mutableStateOf(false) }; var answer by remember { mutableStateOf<Boolean?>(null) }
    val complete = server.isNotBlank() && user.isNotBlank() && key.isNotEmpty(); val on = Prefs.bool("resonance_enabled")
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Section {
            FieldRow(tr("Server"), server, "https://", options = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false)) { server = it; AppSettings.setResonanceServer(it.trim()); answer = null }
            FieldRow(tr("Username"), user, tr("Required")) { user = it; AppSettings.setResonanceUsername(it.trim()); answer = null }
            FieldRow(tr("API Key"), key, tr("Required"), true) { key = it.trim(); AppSettings.setResonanceApiKey(key); answer = null }
            RowBase(tr("Test Connection"), tint = colors.accent, enabled = complete && !checking, onTap = { checking = true; scope.launch { answer = try { withContext(Dispatchers.IO) { ResonanceManager.checkCredentials(server.trim(), user.trim(), key) } } catch (e: CancellationException) { throw e } catch (_: Exception) { false }; checking = false } }) { if (checking) Spinner(18.dp) }
        }
        Text(tr(when (answer) { true -> "Connected"; false -> "The server didn’t accept these details."; null -> "Resonance is a scrobbling server you run yourself. Create the API key there first." }), Type.footnote, when (answer) { true -> colors.green; false -> colors.red; null -> colors.secondary }, Modifier.padding(horizontal = 16.dp))
    }
    Section {
        ToggleRow(tr("Scrobble Songs"), on && complete, enabled = complete) { AppSettings.setResonanceEnabled(it) }
        if (on && complete) { val share = (Prefs.get("resonance_threshold_percent") as? Int) ?: 45; SliderRow(tr("After Playing"), share.toFloat(), 10f..100f, "$share%", 5f) { AppSettings.setResonanceThresholdPercent(it.toInt()) } }
    }
    if (complete) Section { ButtonRow(tr("Disconnect"), colors.red) { AppSettings.clearResonance(); server = ""; user = ""; key = ""; answer = null } }
}
