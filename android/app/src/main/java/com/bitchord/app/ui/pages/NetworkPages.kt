package com.bitchord.app.ui.pages

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.bitchord.app.App
import com.bitchord.app.data.Downloads
import com.bitchord.app.data.ShareAddress
import com.bitchord.app.data.ShareClient
import com.bitchord.app.data.ShareError
import com.bitchord.app.data.Shares
import com.bitchord.app.data.WebDav
import com.bitchord.app.player.Player
import com.bitchord.app.player.QueueEntry
import com.bitchord.app.ui.kit.Alerts
import com.bitchord.app.ui.kit.Cover
import com.bitchord.app.ui.kit.EmptyState
import com.bitchord.app.ui.kit.LocalCloseSheet
import com.bitchord.app.ui.kit.Motion
import com.bitchord.app.ui.kit.Pressable
import com.bitchord.app.ui.kit.RoundButton
import com.bitchord.app.ui.kit.Sheets
import com.bitchord.app.ui.kit.Spinner
import com.bitchord.app.ui.kit.SymbolIcon
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Toast
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.colors
import com.bitchord.app.ui.kit.semibold
import com.bitchord.app.ui.kit.tr
import com.bitchord.app.ui.root.ListPage
import com.bitchord.app.ui.settings.ButtonRow
import com.bitchord.app.ui.settings.FieldRow
import com.bitchord.app.ui.settings.Form
import com.bitchord.app.ui.settings.FormSheet
import com.bitchord.app.ui.settings.RowBase
import com.bitchord.app.ui.settings.Section
import com.bitchord.app.ui.settings.ToggleRow
import com.music.bitchord.data.webdav.WebDavBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The name of an album over its songs. */
@Composable
private fun AlbumLine(name: String, cover: String?, detail: String) = Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 18.dp, bottom = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
    Cover(cover, 34.dp, radius = 5.dp)
    Column { Text(name, Type.subheadline.semibold, lines = 1); Text(detail, Type.caption, colors.secondary, lines = 1) }
}
private fun tracks(count: Int) = if (count == 1) tr("1 track") else tr("%lld tracks", count)

// ---- SMB --------------------------------------------------------------------

/** The folders of other computers, and what is in them. */
@Composable
fun SharesPage() {
    LaunchedEffect(Unit) { Shares.load() }
    ListPage("SMB", trailing = { RoundButton("plus", tr("Add Share"), ShareSignIn::show) }) {
        if (Shares.all.isEmpty()) { item { EmptyState("server.rack", tr("No network shares yet"), tr("Connect to a computer or a NAS on your network. BitChord plays the music in its shared folder from there, seeking and gapless playback included."), button = tr("Add Share"), onTap = ShareSignIn::show) }; return@ListPage }
        item("shares") {
            Section(tr("Shares"), modifier = Modifier.padding(horizontal = 16.dp)) {
                for (share in Shares.all) RowBase(share.name, share.kept.address.shown, "server.rack", colors.secondary) {
                    Text(share.label, Type.caption, colors.tertiary)
                    Pressable({ Alerts.confirm(tr("Remove Share?"), tr("“%@” leaves your library. Nothing is deleted on the server.", share.name), tr("Remove")) { Shares.remove(share) } }, Modifier.padding(4.dp), label = tr("Remove")) { SymbolIcon("trash", 16.dp, tint = colors.red) }
                }
            }
        }
        for (share in Shares.all) {
            if (share.state == Shares.State.Loading && share.albums.isEmpty()) item("wait:${share.id}") { Row(Modifier.padding(20.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Spinner(18.dp); Text(tr("Scanning %@…", share.name), Type.body, colors.secondary) } }
            if (share.state == Shares.State.Empty) item("none:${share.id}") { Text(tr("No audio files found on this share. If you expected a folder here, it may be somewhere else on the share."), Type.callout, colors.secondary, Modifier.padding(20.dp)) }
            if (share.state == Shares.State.Failed) item("bad:${share.id}") { Column(Modifier.padding(16.dp)) { Section(share.name) { RowBase(share.problem ?: tr("Not reachable"), symbol = "exclamationmark.triangle", tint = colors.orange); ButtonRow(tr("Rescan")) { Shares.scan(share) } } } }
            val all = share.albums.flatMap { it.songs }
            if (all.isNotEmpty()) item("play:${share.id}") { Column(Modifier.padding(top = 20.dp)) { PlayButtons(all, share.name, "smb:${share.id}") } }
            var at = 0
            for (album in share.albums) {
                val first = at; at += album.songs.size
                item("album:${share.id}:$first", "album") { AlbumLine(album.name, album.cover, if (Shares.all.size > 1) share.name + " · " + tracks(album.songs.size) else tracks(album.songs.size)) }
                items(album.songs.size, { "song:${share.id}:${first + it}" }, { "song" }) { SongRow(album.songs[it], Modifier.padding(horizontal = 16.dp)) { Player.play(all, first + it, share.name, "smb:${share.id}") } }
            }
        }
    }
}

object ShareSignIn { fun show() = Sheets.show { SignIn() } }

private sealed interface Step { data object Form : Step; class Shares(val names: List<String>) : Step; class Folder(val path: String) : Step }
private val link = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false)

/** A server, a share on it, a folder in that: each a step of the same sheet. */
@Composable
private fun SignIn() {
    val close = LocalCloseSheet.current; val scope = rememberCoroutineScope(); val focus = LocalFocusManager.current
    var servers by remember { mutableStateOf<List<Shares.Server>>(emptyList()) }
    DisposableEffect(Unit) { val looking = Shares.servers(App.instance) { servers = it }.also { it.start() }; onDispose { looking.stop() } }
    var address by remember { mutableStateOf("") }; var user by remember { mutableStateOf("") }; var password by remember { mutableStateOf("") }; var domain by remember { mutableStateOf("") }
    var guest by remember { mutableStateOf(false) }; var more by remember { mutableStateOf(false) }; var service by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }
    var steps by remember { mutableStateOf<List<Step>>(listOf(Step.Form)) }
    var client by remember { mutableStateOf<ShareClient?>(null) }; var folders by remember { mutableStateOf<Map<String, List<String>>>(emptyMap()) }
    DisposableEffect(Unit) { onDispose { client?.close() } }
    fun login(to: ShareAddress) = ShareClient(to, if (guest) "" else user.trim(), if (guest) "" else password, domain.trim().ifEmpty { null })
    fun go(body: suspend () -> Unit) { if (busy) return; busy = true; problem = null; scope.launch { try { body() } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = ShareError.of(e).message } finally { busy = false } } }
    fun enter(path: String) = go { val one = client ?: return@go; if (path !in folders) { val found = withContext(Dispatchers.IO) { one.list(path) }; folders = folders + (path to found.filter { it.folder }.map { it.path }.sortedWith(com.bitchord.app.data.Natural)) }; steps = steps + Step.Folder(path) }
    fun use(to: ShareAddress) { client?.close(); client = login(to); folders = emptyMap() }
    fun connect() {
        // The answer stands under the button, where the keyboard is.
        focus.clearFocus()
        val to = ShareAddress.parse(address) ?: run { problem = tr("Enter a server address."); return }
        use(to)
        if (to.share.isNotEmpty()) return enter(to.folder)
        go { val names = withContext(Dispatchers.IO) { client!!.shares() }; if (names.isEmpty()) problem = tr("No shares found on this server.") else steps = steps + Step.Shares(names) }
    }
    fun save(path: String) = go { val to = client!!.address.copy(folder = path); val wrong = Shares.add(to, if (guest) "" else user.trim(), if (guest) "" else password, domain.trim().ifEmpty { null }, service); if (wrong != null) problem = wrong else { Toast.show(tr("Share added to your library")); close() } }
    BackHandler(steps.size > 1) { steps = steps.dropLast(1); problem = null }

    val now = steps.last()
    FormSheet(
        when (now) { Step.Form -> tr("Add SMB Share"); is Step.Shares -> tr("Shares on this server"); is Step.Folder -> now.path.substringAfterLast('/').ifEmpty { client?.address?.share.orEmpty() } },
        leading = { if (steps.size > 1) RoundButton("chevron.backward", tr("Back"), { steps = steps.dropLast(1); problem = null }) else RoundButton("xmark", tr("Close"), close) },
        trailing = { if (busy) Box(Modifier.padding(12.dp)) { Spinner(20.dp) } else if (now is Step.Folder) RoundButton("checkmark", tr("Use This Folder"), { save(now.path) }) },
    ) {
        AnimatedContent(steps.size to now, transitionSpec = { val on = if (targetState.first > initialState.first) 1 else -1; (slideInHorizontally(Motion.smooth(0.34)) { it / 3 * on } + fadeIn()) togetherWith (slideOutHorizontally(Motion.smooth(0.34)) { -it / 3 * on } + fadeOut()) }, label = "step") { (_, step) ->
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(24.dp)) {
                val wrong: @Composable () -> Unit = { problem?.let { Text(it, Type.footnote, colors.red, Modifier.padding(horizontal = 16.dp)) } }
                when (step) {
                    Step.Form -> {
                        if (servers.isNotEmpty()) Section(tr("Servers on your network")) { for (one in servers) RowBase(one.name, symbol = "server.rack", onTap = { service = one.name; address = if (one.port == 445) one.host else "${one.host}:${one.port}"; problem = null }) { if (service == one.name) SymbolIcon("checkmark", 15.dp, tint = colors.accent) } }
                        Section {
                            FieldRow(tr("Address"), address, "smb://server/share", options = link) { address = it; service = null; problem = null }
                            if (!guest) { FieldRow(tr("User Name"), user, tr("Optional")) { user = it; problem = null }; FieldRow(tr("Password"), password, tr("Optional"), true) { password = it; problem = null } }
                            ToggleRow(tr("Connect as Guest"), guest) { guest = it; problem = null }
                        }
                        Section { RowBase(tr("Advanced"), onTap = { more = !more }) { SymbolIcon(if (more) "chevron.up" else "chevron.down", 12.dp, tint = colors.tertiary) }; if (more) FieldRow(tr("Domain"), domain, tr("Optional")) { domain = it } }
                        Section { ButtonRow(tr("Connect"), enabled = !busy && address.isNotBlank(), onTap = ::connect) }
                        wrong()
                    }
                    is Step.Shares -> { Section { for (name in step.names) RowBase(name, symbol = "externaldrive.connected.to.line.below", enabled = !busy, onTap = { use(client!!.address.copy(share = name, folder = "")); enter("") }) { SymbolIcon("chevron.forward", 12.dp, tint = colors.tertiary) } }; wrong() }
                    is Step.Folder -> {
                        val inside = folders[step.path].orEmpty()
                        if (inside.isEmpty()) EmptyState("folder", tr("No Folders"), tr("No subfolders here."))
                        else Section { for (path in inside) RowBase(path.substringAfterLast('/'), symbol = "folder", enabled = !busy, onTap = { enter(path) }) { SymbolIcon("chevron.forward", 12.dp, tint = colors.tertiary) } }
                        ButtonRow(tr("Use This Folder"), enabled = !busy) { save(step.path) }
                        wrong()
                    }
                }
            }
        }
    }
}

// ---- WebDAV -----------------------------------------------------------------

@Composable
fun WebDavPage() {
    LaunchedEffect(WebDav.configured) { WebDav.load() }
    val all = WebDav.albums.flatMap { it.songs }
    val twice = remember(all, Downloads.saved) { WebDav.twice(Downloads.entries, all) }
    ListPage("WebDAV", trailing = { RoundButton("arrow.clockwise", tr("Refresh"), { WebDav.load(true) }) }) {
        when (WebDav.state) {
            WebDav.State.NotSet -> item { EmptyState("bch-library", tr("No remote library yet"), tr("Point BitChord at a WebDAV share in Sources and it will appear here."), button = tr("Set Up")) { Sheets.show { WebDavSheet() } } }
            WebDav.State.Loading -> item { Box(Modifier.fillMaxWidth().padding(top = 120.dp), contentAlignment = Alignment.Center) { Spinner(28.dp) } }
            WebDav.State.Empty -> item { EmptyState("bch-library", tr("Nothing on that share"), tr("The server answered and there is no audio in it. If you expected a folder here, it may be somewhere else on the share.")) }
            WebDav.State.Failed -> item { EmptyState("bch-library", tr("Can’t read that share"), WebDav.problem.orEmpty(), button = tr("Try Again")) { WebDav.load(true) } }
            WebDav.State.Loaded -> {
                item("head") { Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 14.dp)) { Text(WebDav.subtitle, Type.subheadline, colors.secondary, lines = 1); Text((if (WebDav.albums.size == 1) tr("1 album") else tr("%@ albums", WebDav.albums.size)) + " · " + tracks(WebDav.count), Type.caption, colors.tertiary) } }
                if (twice.isNotEmpty()) item("twice") {
                    Section(tr("Sync Conflicts"), modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)) { RowBase(if (twice.size == 1) tr("1 track in two places") else tr("%lld tracks in two places", twice.size), tr("Same song in Downloads and on this share. Choose which copy wins."), "exclamationmark.triangle", colors.orange, onTap = { Sheets.show { TwiceSheet(twice) } }) { SymbolIcon("chevron.forward", 12.dp, tint = colors.tertiary) } }
                }
                item("play") { PlayButtons(all, "WebDAV", "webdav") }
                var at = 0
                for (album in WebDav.albums) {
                    val first = at; at += album.songs.size
                    item("album:$first", "album") { AlbumLine(album.name ?: tr("Unknown album"), album.cover, tracks(album.songs.size)) }
                    items(album.songs.size, { "song:${first + it}" }, { "song" }) { SongRow(album.songs[it], Modifier.padding(horizontal = 16.dp)) { Player.play(all, first + it, "WebDAV", "webdav") } }
                }
            }
        }
    }
}

/** A song that is here and there: one of the two may go. */
@Composable
private fun TwiceSheet(all: List<WebDav.Twice>) {
    val close = LocalCloseSheet.current; var at by remember { mutableStateOf(0) }; var every by remember { mutableStateOf(false) }
    val one = all.getOrNull(at) ?: return
    fun on(everywhere: Boolean) { if (everywhere || at == all.lastIndex) close() else at++ }
    FormSheet(tr("“%@” is in two places", one.here.title), leading = { RoundButton("xmark", tr("Close"), close) }, trailing = {}) {
        Section(footer = tr("This download and a track on your WebDAV share name the same song.")) {
            RowBase(tr("On this device")) { Text(Downloads.saved[one.here.id]?.path?.let { android.text.format.Formatter.formatShortFileSize(App.instance, java.io.File(it).length()) }.orEmpty(), Type.body, colors.secondary) }
            RowBase(tr("On the share")) { Text(one.there.albumName ?: one.there.artist, Type.body, colors.secondary, lines = 1) }
        }
        if (all.size - at > 1) Section { ToggleRow(tr("Apply to all %lld conflicts", all.size - at), every) { every = it } }
        Section { ButtonRow(tr("Keep Both")) { on(every) }; ButtonRow(tr("Keep Remote — Delete Local Copy"), colors.red) { Downloads.delete((if (every) all.drop(at) else listOf(one)).map { it.here.id }); on(every) } }
    }
}

@Composable
fun WebDavSheet() {
    val close = LocalCloseSheet.current; val scope = rememberCoroutineScope(); val focus = LocalFocusManager.current
    var url by remember { mutableStateOf(WebDavBridge.url()) }; var user by remember { mutableStateOf(WebDavBridge.username()) }; var password by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }; var said by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    FormSheet("WebDAV", leading = { RoundButton("xmark", tr("Close"), close) }, trailing = { RoundButton("checkmark", tr("Save"), { WebDav.save(url.trim(), user.trim(), password.ifEmpty { null }); Toast.show(tr("WebDAV is now in your library")); close() }, enabled = url.isNotBlank()) }) {
        Section {
            FieldRow(tr("Address"), url, "https://cloud.example.com/dav", options = link) { url = it; said = null }
            FieldRow(tr("Username"), user, tr("Optional")) { user = it; said = null }
            FieldRow(tr("Password"), password, tr(if (WebDavBridge.hasPassword()) "Saved" else "Optional"), true) { password = it; said = null }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Section { RowBase(tr("Test Connection"), tint = colors.accent, enabled = !testing && url.isNotBlank(), onTap = { focus.clearFocus(); testing = true; said = null; scope.launch { val wrong = WebDav.test(url.trim(), user.trim(), password.ifEmpty { null }); testing = false; said = (wrong == null) to (wrong ?: tr("Connected")) } }) { if (testing) Spinner(18.dp) } }
            said?.let { (fine, text) -> Text(text, Type.footnote, if (fine) colors.green else colors.red, Modifier.padding(horizontal = 16.dp)) }
        }
        if (WebDav.configured) Section { ButtonRow(tr("Disconnect"), colors.red) { WebDav.forget(); close() } }
    }
}
