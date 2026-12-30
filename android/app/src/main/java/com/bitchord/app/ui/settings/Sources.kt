package com.bitchord.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.bitchord.app.data.Files
import com.bitchord.app.data.Prefs
import com.bitchord.app.data.Shares
import com.bitchord.app.data.WebDav
import com.bitchord.app.player.Player
import com.bitchord.app.ui.kit.Alerts
import com.bitchord.app.ui.kit.LocalCloseSheet
import com.bitchord.app.ui.kit.MenuBlock
import com.bitchord.app.ui.kit.MenuButton
import com.bitchord.app.ui.kit.MenuRow
import com.bitchord.app.ui.kit.RoundButton
import com.bitchord.app.ui.kit.Sheets
import com.bitchord.app.ui.kit.Spinner
import com.bitchord.app.ui.kit.SymbolIcon
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Toast
import com.bitchord.app.ui.kit.Toggle
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.colors
import com.bitchord.app.ui.kit.tap
import com.bitchord.app.ui.kit.tr
import com.bitchord.app.ui.pages.ShareSignIn
import com.bitchord.app.ui.pages.SharesPage
import com.bitchord.app.ui.pages.WebDavSheet
import com.bitchord.app.ui.root.Actions
import com.bitchord.app.ui.root.Navigation
import com.bitchord.nativecore.setHttpProxy
import com.music.bitchord.data.proxy.ProxyConfig
import com.music.bitchord.data.proxy.ProxyProtocol
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.sources.ConfigDocument
import com.music.bitchord.data.sources.ConfigListing
import com.music.bitchord.data.sources.SourceRegistry
import com.music.bitchord.data.sources.SourceResolverBridge
import java.util.UUID
import kotlin.coroutines.resume
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine

/** Where better copies of songs come from: the listener's addons, then what BitChord knows. */
private object SourceList {
    var all by mutableStateOf<List<ConfigDocument>?>(null)
    val health = mutableStateMapOf<String, Pair<String, String>>()
    var error by mutableStateOf(false)
    /** What each did for the last song it was asked for. */
    val tales = mutableStateMapOf<String, List<Tale>>()
    var trying by mutableStateOf<String?>(null)

    /** Has an addon find and open the song playing, or one that every catalogue has: that it answers says nothing yet about whether it helps. */
    fun tryOut(id: String) {
        if (trying != null) return
        trying = id; tales -= id
        val song = Player.current
        SourceResolverBridge.tryOut(id, song?.title.orEmpty(), song?.artist.orEmpty(), song?.durationSeconds?.toInt() ?: 0) { outcome, title, detail, second, other, more ->
            Player.scope.launch { tales[id] = listOfNotNull(Tale(outcome, title, detail), if (second.isEmpty()) null else Tale(second, other, more)); trying = null }
        }
    }
    /** The song playing is asked for meanwhile, and this says what came of it. */
    fun refresh() {
        for (one in all.orEmpty()) if (one.kind == "ADDON" && trying != one.id) {
            val tale = SourceResolverBridge.lastActivity(one.id).takeIf { it.size == 3 }?.let { Tale(it[0], it[1], it[2]) } ?: continue
            if (tales[one.id]?.contains(tale) != true) tales[one.id] = listOf(tale)
        }
    }

    suspend fun load() {
        read()
        for (one in all.orEmpty().filter { it.enabled && it.needsServer && it.isComplete }) Player.scope.launch { health[one.id] = suspendCancellableCoroutine { wait -> SourceResolverBridge.health(one.id) { _, name, detail -> if (wait.isActive) wait.resume(name to detail) } } }
    }
    suspend fun read() {
        val text = suspendCancellableCoroutine<String?> { wait -> SourceResolverBridge.configs { if (wait.isActive) wait.resume(it) } }
        val found = text?.let { runCatching { Files.json.decodeFromString(ConfigListing.serializer(), it) }.getOrNull() }
        error = found == null
        all = found?.sources?.sortedWith(compareBy({ it.kind != "ADDON" }, { if (it.kind == "ADDON") 0 else SourceResolverBridge.rankOf(it.kind) })) ?: all
    }
    fun change(ask: (SourceResolverBridge.ActionCallback) -> Unit) = Player.scope.launch {
        val (ok, why) = suspendCancellableCoroutine { wait -> ask { ok, message -> if (wait.isActive) wait.resume(ok to message) } }
        if (!ok) Toast.failure(why ?: tr("Could not save this source change. Try again."))
        proxied(); load()
    }
    fun proxied() { runCatching { setHttpProxy(SourceResolverBridge.globalProxyUrl()) } }
}

/** What a source did for one song. */
private data class Tale(val outcome: String, val title: String, val detail: String) {
    val works get() = outcome == "FOUND"
    val text: String get() {
        val end = if (detail.isEmpty()) "" else " · " + tr(detail)
        return when (outcome) {
            "FOUND" -> tr("Works: “%@”", title) + end
            "COMPRESSED" -> tr("Has “%@” only compressed", title) + end
            "NOT_THERE" -> tr("Doesn’t have “%@”", title)
            "OTHER_LENGTH" -> tr("Has “%@” only in another length", title) + end
            "NO_AUDIO" -> if (detail == "HTTP 404") tr("Lists “%@”, but its server has no file for it", title) else tr("Has “%@”, but gave no audio", title) + end
            "UNREADABLE" -> tr("Its file for “%@” could not be read", title)
            else -> tr("Gave no answer for “%@”", title) + end
        }
    }
}

@Composable
fun SourcesPage() = SettingsForm(tr("Addons & Sources")) {
    LaunchedEffect(Unit) {
        SourceList.load()
        // What an addon calls itself and which copies it has are known once it has answered.
        runCatching { SourceRegistry.configs }.getOrNull()?.drop(1)?.collect { SourceList.read() }
    }
    LaunchedEffect(Unit) { while (true) { SourceList.refresh(); kotlinx.coroutines.delay(3_000) } }
    val all = SourceList.all; Prefs.epoch
    if (all == null && SourceList.error) Section { RowBase(tr("Sources could not be read."), symbol = "exclamationmark.triangle", tint = colors.orange); ButtonRow(tr("Try Again")) { Player.scope.launch { SourceList.load() } } }
    Section(footer = tr("Tried from top to bottom. An addon finds better copies of the songs you play and has its own place in Search. A song starts from YouTube Music and changes to the better copy once that has been checked.")) {
        if (all == null && !SourceList.error) Row(Modifier.padding(16.dp), Arrangement.spacedBy(10.dp)) { Spinner(18.dp); Text(tr("Loading sources…"), Type.body, colors.secondary) }
        val addons = all.orEmpty().filter { it.kind == "ADDON" }
        for (one in all.orEmpty()) {
            val seen = SourceList.health[one.id]
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 9.dp, bottom = 9.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                SymbolIcon(when (seen?.first) { "ok" -> "checkmark.circle.fill"; "rejected" -> "exclamationmark.triangle.fill"; null -> "square.stack.3d.up"; else -> "wifi.slash" }, 18.dp, tint = when (seen?.first) { "ok" -> colors.green; "rejected" -> colors.red; else -> colors.secondary })
                androidx.compose.foundation.layout.Column(Modifier.weight(1f)) { Text(one.displayName, Type.body, lines = 1); (seen?.second?.ifEmpty { null } ?: one.labels.joinToString(" · ").ifEmpty { null })?.let { Text(tr(it), Type.footnote, colors.secondary, lines = 2) }
                    if (one.kind == "ADDON" && one.enabled && one.isComplete && (seen == null || seen.first == "ok")) {
                        for (tale in SourceList.tales[one.id].orEmpty()) Text(tale.text, Type.footnote, if (tale.works) colors.green else colors.secondary, lines = 3)
                        if (SourceList.trying == one.id) Text(tr("Looking for a song…"), Type.footnote, colors.secondary)
                        else Text(tr("Test with a Song"), Type.footnote, colors.accent.copy(alpha = if (SourceList.trying == null) 1f else 0.4f), Modifier.tap { SourceList.tryOut(one.id) }.padding(vertical = 4.dp))
                    }
                }
                if (one.kind == "ADDON") MenuButton({ listOf(MenuBlock(listOfNotNull(
                    MenuRow(tr("Edit"), "pencil") { edit(one) },
                    if (addons.indexOf(one) > 0) MenuRow(tr("Move Up"), "arrow.up") { val order = addons.map { it.id }.toMutableList().apply { val at = indexOf(one.id); add(at - 1, removeAt(at)) }; SourceList.change { SourceResolverBridge.reorderAddons(order, it) } } else null,
                    MenuRow(tr("Share"), "square.and.arrow.up") { SourceResolverBridge.shareBlob(one.id) { text -> if (text != null) Player.scope.launch { Actions.share(text) } } },
                    MenuRow(tr("Remove"), "trash", destructive = true) { Alerts.confirm(tr("Remove Source?"), tr("BitChord will stop looking for music on %@.", one.displayName), tr("Remove")) { SourceList.change { SourceResolverBridge.remove(one.id, it) } } },
                ))) }, label = tr("More")) { SymbolIcon("ellipsis", 17.dp, Modifier.padding(8.dp), colors.secondary) }
                if (one.kind != "YOUTUBE") Toggle(one.enabled) { on ->
                    fun set() = SourceList.change { SourceResolverBridge.setEnabled(one.id, on, it) }
                    if (on && one.kind == "JIOSAAVN") Alerts.confirm(tr("Enable JioSaavn?"), tr("JioSaavn sometimes plays a different version of a song, such as a remix or a live take."), tr("Enable"), destructive = false) { set() } else set()
                }
            }
        }
        ButtonRow(tr("Add Addon…"), symbol = "plus") { edit(null) }
    }
    val slack = (Prefs.get("upgrade_length_slack_seconds") as? Int) ?: AppSettings.DEFAULT_UPGRADE_LENGTH_SLACK_SECONDS
    Section(tr("Matching"), tr("How far a source’s copy may differ in length and still be looked at. Its sound is compared with the song before it is used.")) { SliderRow(tr("Length Tolerance"), slack.toFloat(), AppSettings.MIN_UPGRADE_LENGTH_SLACK_SECONDS.toFloat()..AppSettings.MAX_UPGRADE_LENGTH_SLACK_SECONDS.toFloat(), "$slack s", 1f) { AppSettings.setUpgradeLengthSlackSeconds(it.toInt()) } }
    val proxy = AppSettings.proxyConfig
    Section(tr("Network")) {
        LinkRow(tr("WebDAV Library"), if (WebDav.configured) WebDav.subtitle else tr("Not Set Up")) { Sheets.show { WebDavSheet() } }
        LinkRow(tr("SMB Shares"), Shares.all.size.takeIf { it > 0 }?.toString() ?: tr("Not Set Up")) { if (Shares.all.isEmpty()) ShareSignIn.show() else Navigation.settingsStack.push { SharesPage() } }
        LinkRow(tr("Proxy"), if (!proxy.enabled) tr("Off") else if (proxy.isUsable) "${proxy.host}:${proxy.port}" else tr("Needs Attention")) { Sheets.show { ProxySheet() } } }
}

private fun edit(one: ConfigDocument?) = Sheets.show { Editor(one) }
private val address = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false)

@Composable
private fun Editor(one: ConfigDocument?) {
    val close = LocalCloseSheet.current
    var url by remember { mutableStateOf(one?.baseUrl.orEmpty()) }; var name by remember { mutableStateOf(one?.label.orEmpty()) }
    var renews by remember { mutableStateOf(one?.refreshEnabled ?: false) }; var renewal by remember { mutableStateOf(one?.refreshUrl.orEmpty()) }; var local by remember { mutableStateOf(SourceResolverBridge.localNetworkOptIn()) }
    var mode by remember { mutableStateOf(one?.proxyMode ?: "INHERIT") }; var kind by remember { mutableStateOf(one?.proxyProtocol ?: "HTTP") }; var host by remember { mutableStateOf(one?.proxyHost.orEmpty()) }; var port by remember { mutableStateOf(one?.proxyPort?.takeIf { it > 0 }?.toString().orEmpty()) }; var user by remember { mutableStateOf(one?.proxyUsername.orEmpty()) }; var password by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }; var verdict by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    val clean = url.trim().trim('/'); val number = port.trim().toIntOrNull() ?: 0; val plain = clean.startsWith("http://", true); val open = plain && SourceResolverBridge.isPublicPlainHttp(clean)
    var unsafe by remember { mutableStateOf(SourceResolverBridge.plainHttpOptIn()) }; var quality by remember { mutableStateOf(one?.pickedQuality.orEmpty()) }
    val fits = clean.isNotEmpty() && (!renews || renewal.isNotBlank() || one?.refreshUrlUnavailable == true) && (!plain || (if (open) unsafe else local) || SourceResolverBridge.sourceUrlVerdict(clean).isNullOrEmpty()) && (mode != "CUSTOM" || host.isNotBlank() && number in 1..65535)
    fun save() {
        if (SourceResolverBridge.isDuplicate(clean, one?.id)) return Toast.failure(tr("That address is already configured"))
        SourceResolverBridge.saveWithRefresh(one?.id ?: UUID.randomUUID().toString(), one?.kind ?: "ADDON", name.trim(), clean, one?.enabled ?: true, renews, renewal.trim(), one?.refreshUrlUnavailable == true && renewal.isBlank(), mode, kind, host.trim(), number, user.trim(), password) { ok, why ->
            Player.scope.launch { if (ok) { SourceList.proxied(); close(); SourceList.load() } else Toast.failure(why ?: tr("Could not save this source")) }
        }
    }
    FormSheet(tr(if (one == null) "Add Addon" else "Edit Addon"), leading = { RoundButton("xmark", tr("Cancel"), close) }, trailing = { RoundButton("checkmark", tr("Save"), ::save, enabled = fits) }) {
        Section(footer = tr("Paste an addon’s address or a share link.")) { FieldRow(tr("Address"), url, "https://", options = address) { url = it; verdict = null }; FieldRow(tr("Name"), name, tr("Optional")) { name = it } }
        if (open) Section(footer = tr("This address is not encrypted: others on the way can see what it is asked for. Allow it only for addons you trust.")) { ToggleRow(tr("Allow Unencrypted Addresses"), unsafe) { unsafe = it; SourceResolverBridge.setPlainHttpOptIn(it) { _, _ -> } } }
        else if (plain) Section(footer = tr("Addresses starting with http:// work only on your own network.")) { ToggleRow(tr("Allow Local Network Sources"), local) { local = it; SourceResolverBridge.setLocalNetworkOptIn(it) { _, _ -> } } }
        Section {
            RowBase(tr("Test Connection"), tint = colors.accent, enabled = fits && !testing, onTap = { testing = true; verdict = null; SourceResolverBridge.probeCandidateWithRefresh(one?.kind ?: "ADDON", clean, name, renews, renewal.trim(), mode, kind, host.trim(), number, user.trim(), password) { ok, message -> testing = false; verdict = ok to (message?.ifEmpty { null } ?: if (ok) "Reachable" else "This address isn’t a BitChord source") } }) { if (testing) Spinner(18.dp) }
            verdict?.let { (ok, text) -> RowBase(tr(text), symbol = if (ok) "checkmark.circle.fill" else "exclamationmark.triangle.fill", tint = if (ok) colors.green else colors.red) }
        }
        if (one != null && one.qualityOptions.isNotEmpty()) Section(footer = tr("What this addon is asked for when nothing limits the quality.")) {
            ChoiceRow(tr("Quality"), listOf("" to tr("Best Available")) + one.qualityOptions.map { it.value to it.label }, quality) { quality = it; SourceList.change { done -> SourceResolverBridge.pickQuality(one.id, quality, done) } }
        }
        Section(footer = tr("For addons whose address expires. The provider gives you the link.")) { ToggleRow(tr("Renew Address Automatically"), renews) { renews = it }; if (renews) FieldRow(tr("Renewal Link"), renewal, "https://", options = address) { renewal = it } }
        Section(footer = if (mode == "CUSTOM") tr("If the proxy can’t be reached, this source won’t play.") else null) {
            ChoiceRow(tr("Connection"), listOf("INHERIT" to tr("Same as BitChord"), "DIRECT" to tr("Direct"), "CUSTOM" to tr("Own Proxy")), mode) { mode = it }
            if (mode == "CUSTOM") ProxyFields(kind, { kind = it }, host, { host = it }, port, { port = it }, user, { user = it }, password, { password = it }, one?.proxyPasswordSet == true)
        }
    }
}

@Composable
private fun ProxyFields(kind: String, onKind: (String) -> Unit, host: String, onHost: (String) -> Unit, port: String, onPort: (String) -> Unit, user: String, onUser: (String) -> Unit, password: String, onPassword: (String) -> Unit, kept: Boolean) {
    ChoiceRow(tr("Proxy Type"), listOf("HTTP", "HTTPS", "SOCKS5").map { it to it }, kind, onChoose = onKind)
    FieldRow(tr("Server"), host, "proxy.example.com", options = address, onChange = onHost); FieldRow(tr("Port"), port, "8080", options = KeyboardOptions(keyboardType = KeyboardType.Number), onChange = onPort)
    FieldRow(tr("Username"), user, tr("Optional"), onChange = onUser); FieldRow(tr("Password"), password, tr(if (kept) "Saved" else "Optional"), secret = true, onChange = onPassword)
}

@Composable
private fun ProxySheet() {
    val close = LocalCloseSheet.current; val now = AppSettings.proxyConfig
    var on by remember { mutableStateOf(now.enabled) }; var kind by remember { mutableStateOf(now.protocol.name) }; var host by remember { mutableStateOf(now.host) }; var port by remember { mutableStateOf(now.port.takeIf { it > 0 }?.toString().orEmpty()) }; var user by remember { mutableStateOf(now.username) }; var password by remember { mutableStateOf("") }
    val number = port.trim().toIntOrNull() ?: 0; val same = now.password.isNotEmpty() && now.protocol.name == kind && now.host.equals(host.trim(), true) && now.port == number && now.username == user.trim()
    FormSheet(tr("Proxy"), leading = { RoundButton("xmark", tr("Cancel"), close) }, trailing = { RoundButton("checkmark", tr("Save"), { AppSettings.setProxyConfig(ProxyConfig(on, ProxyProtocol.valueOf(kind), host.trim(), number, user.trim(), if (password.isEmpty() && same) now.password else password)); SourceList.proxied(); Prefs.put("proxy_changed", System.currentTimeMillis()); Toast.show(tr("Proxy saved")); close() }, enabled = !on || host.isNotBlank() && number in 1..65535) }) {
        Section(footer = tr("Sends BitChord’s traffic through an HTTP or SOCKS5 proxy.")) { ToggleRow(tr("Use a Proxy"), on) { on = it }; if (on) ProxyFields(kind, { kind = it }, host, { host = it }, port, { port = it }, user, { user = it }, password, { password = it }, same) }
    }
}
