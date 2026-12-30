package com.bitchord.app.ui.pages

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.bitchord.app.data.Auth
import com.bitchord.app.data.Haptic
import com.bitchord.app.data.Haptics
import com.bitchord.app.data.SignInCapture
import com.bitchord.app.data.activeProfile
import com.bitchord.app.data.displayName
import com.bitchord.app.player.Player
import com.bitchord.app.ui.kit.Alerts
import com.bitchord.app.ui.kit.ButtonLook
import com.bitchord.app.ui.kit.CapsuleButton
import com.bitchord.app.ui.kit.CapsuleShape
import com.bitchord.app.ui.kit.Cover
import com.bitchord.app.ui.kit.Detent
import com.bitchord.app.ui.kit.LocalCloseSheet
import com.bitchord.app.ui.kit.Pressable
import com.bitchord.app.ui.kit.RoundButton
import com.bitchord.app.ui.kit.SheetBar
import com.bitchord.app.ui.kit.Sheets
import com.bitchord.app.ui.kit.Spinner
import com.bitchord.app.ui.kit.SymbolIcon
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.colors
import com.bitchord.app.ui.kit.glass
import com.bitchord.app.ui.kit.rounded
import com.bitchord.app.ui.kit.semibold
import com.bitchord.app.ui.kit.tap
import com.bitchord.app.ui.kit.tr
import com.bitchord.app.ui.root.Navigation
import com.music.bitchord.data.innertube.AuthBridge
import com.music.bitchord.data.innertube.Innertube
import com.music.bitchord.data.http.Http
import kotlin.coroutines.resume
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject

/** Whoever it is, as a round picture or the first letter of the name. */
@Composable
fun Avatar(url: String?, name: String, side: Dp) {
    if (url != null) return Cover(url, side, circle = true)
    var hash = 0; for (c in name.trim()) hash = hash * 31 + c.code
    Box(Modifier.size(side).background(Color.hsv(((hash and 0x7fffffff) % 360).toFloat(), 0.55f, 0.75f), CapsuleShape), contentAlignment = Alignment.Center) { Text(name.trim().take(1).uppercase(), Type.body.semibold.copy(fontSize = (side.value * 0.42f).sp), Color.White.copy(alpha = 0.95f)) }
}

/** The round button in a tab's corner. */
@Composable
fun AccountButton() = Pressable({ Sheets.show(Detent.Fits) { AccountSheet() } }, Modifier.size(44.dp).glass(), scale = 0.9f, label = tr("Account")) {
    val name = Auth.accountName
    if (Auth.signedIn && !name.isNullOrEmpty()) Avatar(Auth.accountPhotoUrl, name, 36.dp) else SymbolIcon("person.fill", 17.dp, tint = colors.label.copy(alpha = 0.65f))
}

@Composable
private fun Group(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth().clip(rounded(22.dp)).background(colors.secondaryGrouped), content = content)

@Composable
private fun Line(symbol: String, title: String, tint: Color? = null, opens: Boolean = false, onTap: () -> Unit) = Row(Modifier.fillMaxWidth().tap(onTap = onTap).padding(horizontal = 16.dp, vertical = 13.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) { SymbolIcon(symbol, 17.dp, tint = tint ?: colors.secondary) }
    Text(title, Type.body, tint ?: colors.label, Modifier.weight(1f), lines = 1)
    if (opens) SymbolIcon("chevron.forward", 12.dp, tint = colors.tertiary)
}

@Composable
internal fun AccountSheet() {
    val close = LocalCloseSheet.current
    LaunchedEffect(Auth.listeningAs?.accountId) { Auth.refreshChannels() }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 8.dp)) {
        SheetBar(tr("Account"), leading = {}, trailing = { RoundButton("checkmark", tr("Done"), close) })
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(20.dp)) {
            if (Auth.signedIn) {
                val profile = Auth.listeningAs?.activeProfile; val name = profile?.name ?: Auth.accountName ?: tr("Signed In")
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
                    Avatar(profile?.avatar ?: Auth.accountPhotoUrl, name, 72.dp)
                    Column(horizontalAlignment = Alignment.CenterHorizontally) { Text(name, Type.title3.semibold, align = TextAlign.Center, lines = 2); listOf(Auth.accountEmail, profile?.handle).firstOrNull { !it.isNullOrEmpty() }?.let { Text(it, Type.subheadline, colors.secondary, lines = 1) } }
                }
                val accounts = Auth.accounts.filter { it.profiles.isNotEmpty() }
                if (accounts.sumOf { it.profiles.size } > 1) for (account in accounts) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (accounts.size > 1) account.email.ifEmpty { account.displayName } else tr("Channels"), Type.footnote, colors.secondary, Modifier.padding(start = 16.dp))
                    Group { for (one in account.profiles) Row(Modifier.fillMaxWidth().tap { Haptics.play(Haptic.Tap); Auth.select(account.accountId, one.profileId) }.padding(horizontal = 16.dp, vertical = 9.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        Avatar(one.avatar, one.name, 36.dp)
                        Column(Modifier.weight(1f)) { Text(one.name, Type.body, lines = 1); if (one.handle.isNotEmpty()) Text(one.handle, Type.caption, colors.secondary, lines = 1) }
                        if (Auth.listeningAs?.accountId == account.accountId && Auth.listeningAs?.activeProfile?.profileId == one.profileId) SymbolIcon("checkmark", 14.dp, tint = colors.accent)
                    } }
                }
            } else Group { Column(Modifier.padding(16.dp), Arrangement.spacedBy(14.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(50.dp).background(colors.fill, CapsuleShape), contentAlignment = Alignment.Center) { SymbolIcon("person.fill", 22.dp, tint = colors.secondary) }
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) { Text(tr("Sign In to YouTube Music"), Type.headline); Text(tr("Access your playlists, library, and personalized mixes."), Type.footnote, colors.secondary) }
                }
                Auth.sessionUnavailableReason?.let { Text(it, Type.footnote, colors.orange) }
                CapsuleButton(tr("Sign In"), Modifier.fillMaxWidth(), height = 42.dp, style = Type.subheadline.semibold) { close(); Auth.loginPresented = true }
            } }
            Group { Line("gearshape", tr("Settings"), opens = true) { close(); Navigation.settings = true } }
            if (Auth.signedIn) Group {
                Line("person.badge.plus", tr("Add Account…")) { close(); Auth.loginPresented = true }
                Line("rectangle.portrait.and.arrow.right", tr("Sign Out"), colors.red) { Alerts.confirm(tr("Sign Out"), null, tr("Sign Out")) { Auth.signOut() } }
            }
        }
    }
}

// ---- Signing in ------------------------------------------------------------

private const val MUSIC = "https://music.youtube.com"
private const val LOGIN = "https://accounts.google.com/ServiceLogin?ltmpl=music&service=youtube&prompt=select_account&continue=https%3A%2F%2Fmusic.youtube.com%2F"
private const val AGENT = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.6 Safari/605.1.15"
private const val PROBE = "(function(){try{if(!window.ytcfg||!window.ytcfg.get)return null;var get=function(k){var v=window.ytcfg.get(k);return(v===undefined||v===null||v==='')?null:String(v)};return{loggedIn:String(!!window.ytcfg.get('LOGGED_IN')),pageId:get('DELEGATED_SESSION_ID'),dataSyncId:get('DATASYNC_ID'),authUser:get('SESSION_INDEX'),visitorData:get('VISITOR_DATA'),clientVersion:get('INNERTUBE_CLIENT_VERSION')}}catch(e){return null}})()"

/** Google's own sign-in page, and what it leaves behind on YouTube Music. */
private class SignIn(val done: () -> Unit) {
    class Preview(val name: String, val subtitle: String?, val photo: String?)
    var here by mutableStateOf(false); var checking by mutableStateOf(false); var available by mutableStateOf(false); var choosing by mutableStateOf(false)
    var taking by mutableStateOf(false); var loadingProfile by mutableStateOf(false); var profile by mutableStateOf<Preview?>(null)
    var problem by mutableStateOf<String?>(null); var strange by mutableStateOf<String?>(null)
    var view: WebView? = null
    private var visit = 0
    private var probing: Job? = null
    val ready get() = here && !checking && !loadingProfile && !taking
    val completing get() = taking || here && !choosing && (checking || available)
    private var shownFor: List<String?>? = null

    fun isMusic(url: String?) = url != null && (url == MUSIC || url.startsWith("$MUSIC/") || url.startsWith("$MUSIC?"))
    private fun isGoogle(url: String?): Boolean { val host = runCatching { android.net.Uri.parse(url).host?.lowercase() }.getOrNull() ?: return false; return listOf("google.com", "googleapis.com", "gstatic.com", "youtube.com", "ytimg.com").any { host == it || host.endsWith(".$it") } || Regex("(^|\\.)google\\.[a-z.]{2,6}$").containsMatchIn(host) }

    fun moving(url: String?) {
        visit++; probing?.cancel(); here = isMusic(url); available = false; checking = here; problem = null; profile = null; shownFor = null; loadingProfile = false
        strange = if (isGoogle(url)) null else runCatching { android.net.Uri.parse(url).host }.getOrNull()
    }
    private suspend fun probe(): JSONObject? = suspendCancellableCoroutine { wait -> val page = view; if (page == null) wait.resume(null) else page.evaluateJavascript(PROBE) { text -> if (wait.isActive) wait.resume(text?.takeIf { it.startsWith("{") }?.let { runCatching { JSONObject(it) }.getOrNull() }) } }
    private fun JSONObject.text(key: String): String? = if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() }
    private fun scope(it: JSONObject) = listOf(it.text("pageId"), it.text("pageId") ?: sync(it.text("dataSyncId")), it.text("authUser"))
    private fun sync(raw: String?): String? { val text = raw?.trim()?.ifEmpty { null } ?: return null; if ("||" !in text) return text; return text.substringAfter("||").trim().ifEmpty { text.substringBefore("||").trim() }.ifEmpty { null } }
    private fun cookies(): String = CookieManager.getInstance().getCookie("$MUSIC/").orEmpty()

    fun arrived(url: String?) {
        if (!isMusic(url)) return
        val now = visit
        probing = Player.scope.launch {
            for (attempt in 0 until 3) {
                val fields = probe(); if (visit != now) return@launch
                if (fields?.text("loggedIn") == "true") { checking = false; available = true; loadingProfile = true; val found = runCatching { preview(fields) }.getOrNull(); if (visit != now) return@launch; loadingProfile = false; profile = found; shownFor = if (found != null) scope(fields) else null; return@launch }
                delay(200)
            }
            checking = false
        }
    }
    fun failed() { if (!here || checking) { checking = false; problem = tr("The sign-in page could not load. Check your connection and try again.") } }

    private suspend fun preview(fields: JSONObject): Preview? {
        val cookie = cookies(); val secret = Innertube.sapisidFrom(cookie) ?: return null; val version = fields.text("clientVersion") ?: return null
        val client = JSONObject().put("clientName", "WEB_REMIX").put("clientVersion", version).put("hl", "en").put("gl", "US"); fields.text("visitorData")?.let { client.put("visitorData", it) }
        val user = JSONObject().put("lockedSafetyMode", false); scope(fields)[1]?.let { user.put("onBehalfOfUser", it) }
        val headers = linkedMapOf("Origin" to MUSIC, "X-Origin" to MUSIC, "Referer" to "$MUSIC/", "User-Agent" to AGENT, "X-YouTube-Client-Name" to "67", "X-YouTube-Client-Version" to version, "Cookie" to cookie, "Authorization" to Innertube.sapisidHash(secret, MUSIC))
        fields.text("authUser")?.let { headers["X-Goog-AuthUser"] = it }; fields.text("pageId")?.let { headers["X-Goog-PageId"] = it }; fields.text("visitorData")?.let { headers["X-Goog-Visitor-Id"] = it }
        val answer = JSONObject(Http.postJson("$MUSIC/youtubei/v1/account/account_menu?prettyPrint=false", JSONObject().put("context", JSONObject().put("client", client).put("user", user).put("request", JSONObject().put("useSsl", true))).toString(), headers))
        val header = find(answer) ?: return null
        fun words(key: String) = header.optJSONObject(key)?.let { o -> o.optJSONArray("runs")?.let { r -> (0 until r.length()).joinToString("") { r.getJSONObject(it).optString("text") } } ?: o.optString("simpleText") }?.trim()?.ifEmpty { null }
        val photo = header.optJSONObject("accountPhoto")?.optJSONArray("thumbnails")?.let { all -> (0 until all.length()).map(all::getJSONObject).maxByOrNull { it.optInt("width") }?.optString("url") }?.let { if (it.startsWith("//")) "https:$it" else it }?.takeIf { url -> val host = android.net.Uri.parse(url).host.orEmpty(); url.startsWith("https://") && listOf("googleusercontent.com", "ggpht.com", "ytimg.com").any { host == it || host.endsWith(".$it") } }
        return Preview(words("accountName") ?: return null, words("email") ?: words("channelHandle"), photo)
    }
    private fun find(node: Any?): JSONObject? = when (node) { is JSONObject -> node.optJSONObject("activeAccountHeaderRenderer") ?: node.keys().asSequence().firstNotNullOfOrNull { find(node.opt(it)) }; is JSONArray -> (0 until node.length()).firstNotNullOfOrNull { find(node.opt(it)) }; else -> null }

    fun take() {
        if (taking) return
        if (!ready) { problem = tr("Finish signing in and selecting your profile on the Google page first."); return }
        taking = true; problem = null; val now = visit
        Player.scope.launch {
            val cookie = cookies(); val fields = probe()
            problem = when {
                visit != now -> tr("The profile changed. Finish selecting it, then try again.")
                !AuthBridge.hasApiSid(cookie) -> tr("Google has not issued a session yet. Try again in a moment.")
                fields?.text("loggedIn") != "true" -> tr("No signed-in profile is available on this page yet. Finish selecting your profile, then try again.")
                shownFor != null && shownFor != scope(fields) -> { choose(); tr("The selected profile changed. Review it on Google before confirming.") }
                else -> { val page = fields.text("pageId"); if (Auth.accept(SignInCapture(cookie, page, scope(fields)[1], fields.text("authUser"), fields.text("visitorData"), fields.text("clientVersion"), true))) { done(); null } else tr("Your profile could not be verified or saved. Try again, or choose a different profile.") }
            }
            taking = false
        }
    }
    fun choose() { choosing = true; profile = null; shownFor = null; problem = null }
    val prompt: String? get() = problem ?: if (here) tr(if (available) "Choose your profile using the avatar, then tap Use This Profile to finish signing in to BitChord Enhanced." else "Finish signing in and selecting your profile, then tap Use This Profile.") else strange?.let { tr("%@ is not part of Google's sign-in. Go back to keep signing in.", it) }
}

/** Shows the sign-in sheet for as long as it is asked for. */
@Composable
fun SignInHost() {
    LaunchedEffect(Auth.loginPresented) { if (Auth.loginPresented) Sheets.show(Detent.Large, onClose = { Auth.loginPresented = false }) { SignInSheet() } }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun SignInSheet() {
    val close = LocalCloseSheet.current; val flow = remember { SignIn(close) }
    DisposableEffect(Unit) { onDispose { flow.view?.run { stopLoading(); destroy() }; flow.view = null; CookieManager.getInstance().removeAllCookies(null); WebStorage.getInstance().deleteAllData() } }
    Column(Modifier.fillMaxSize()) {
        SheetBar(tr(if (flow.completing) "Finish signing in" else "Sign in to YouTube Music"), leading = { RoundButton("xmark", tr("Close"), close, enabled = !flow.taking) }, trailing = { if (flow.ready && !flow.completing) RoundButton("checkmark", tr("Use This Profile"), flow::take, tint = Color.White, fill = colors.accent) })
        flow.prompt?.takeIf { !flow.completing }?.let { Text(it, Type.footnote, if (flow.problem == null) colors.secondary else colors.orange, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), TextAlign.Center) }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView({ context -> WebView(context).apply {
                flow.view = this
                settings.javaScriptEnabled = true; settings.domStorageEnabled = true; settings.userAgentString = AGENT; settings.useWideViewPort = true; settings.loadWithOverviewMode = true; settings.setSupportZoom(true); settings.builtInZoomControls = true; settings.displayZoomControls = false
                settings.allowFileAccess = false; settings.allowContentAccess = false
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean { val scheme = request.url.scheme?.lowercase(); val refused = scheme != "https" && scheme != "http"; if (refused) flow.problem = tr("That link opens another app. It is blocked, so your sign-in keeps its place here."); return refused }
                    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) = flow.moving(url)
                    override fun onPageFinished(view: WebView, url: String?) = flow.arrived(url)
                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) { if (request.isForMainFrame) flow.failed() }
                }
                CookieManager.getInstance().removeAllCookies { post { loadUrl(LOGIN) } }
            } }, Modifier.fillMaxSize().graphicsLayer { alpha = if (flow.completing) 0f else 1f })
            if (flow.completing) Completion(flow)
        }
    }
}

@Composable
private fun Completion(flow: SignIn) = Column(Modifier.fillMaxSize().background(colors.groupedBackground).tap { }.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 32.dp), Arrangement.spacedBy(24.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) { Text(tr(if (flow.taking) "Signing you in" else "Confirm your profile"), Type.title2.semibold, align = TextAlign.Center); Text(tr("Connect your YouTube Music profile to BitChord Enhanced."), Type.callout, colors.secondary, align = TextAlign.Center) }
    val profile = flow.profile
    if (profile != null) Column(Modifier.fillMaxWidth().background(colors.label.copy(alpha = 0.045f), rounded(24.dp)).padding(28.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) { Avatar(profile.photo, profile.name, 88.dp); Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) { Text(profile.name, Type.title3.semibold, align = TextAlign.Center); profile.subtitle?.let { Text(it, Type.callout, colors.secondary, align = TextAlign.Center) } } }
    else if (flow.checking || flow.loadingProfile) Column(Modifier.padding(vertical = 50.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) { Spinner(28.dp); Text(tr("Loading your profile…"), Type.body, colors.secondary) }
    else { SymbolIcon("person.crop.circle", 56.dp, tint = colors.secondary); if (!flow.taking) { Text(tr("Review your profile on Google"), Type.headline); Text(tr("Your profile details couldn’t be loaded. You can still review and confirm them on the Google page."), Type.callout, colors.secondary, align = TextAlign.Center) } }
    flow.problem?.let { Text(it, Type.footnote, colors.orange, align = TextAlign.Center) }
    if (flow.taking) { Spinner(24.dp); Text(tr("Verifying your profile…"), Type.body, colors.secondary) }
    else if (profile != null || flow.checking || flow.loadingProfile) Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        CapsuleButton(tr("Use This Profile"), Modifier.fillMaxWidth(), enabled = flow.ready) { flow.take() }
        CapsuleButton(tr("Choose another profile"), Modifier.fillMaxWidth(), look = ButtonLook.Gray, enabled = !flow.loadingProfile && !flow.checking) { flow.choose() }
        Text(tr("Your library and recommendations will use this profile."), Type.footnote, colors.secondary, align = TextAlign.Center)
    } else CapsuleButton(tr("Review Profile on Google")) { flow.choose() }
}
