package com.bitchord.app.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bitchord.app.App
import com.bitchord.app.data.Auth
import com.bitchord.app.data.Prefs
import com.bitchord.app.player.Party
import com.bitchord.app.player.Player
import com.bitchord.app.ui.kit.Alerts
import com.bitchord.app.ui.kit.CapsuleButton
import com.bitchord.app.ui.kit.CapsuleShape
import com.bitchord.app.ui.kit.ButtonLook
import com.bitchord.app.ui.kit.Cover
import com.bitchord.app.ui.kit.Field
import com.bitchord.app.ui.kit.LocalCloseSheet
import com.bitchord.app.ui.kit.Pressable
import com.bitchord.app.ui.kit.Sheets
import com.bitchord.app.ui.kit.SymbolIcon
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Toast
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.colors
import com.bitchord.app.ui.kit.digits
import com.bitchord.app.ui.kit.semibold
import com.bitchord.app.ui.kit.tr
import com.bitchord.app.ui.pages.Avatar
import com.bitchord.app.ui.root.Actions
import com.music.bitchord.data.http.Http
import com.music.bitchord.data.listentogether.PartyConnection
import com.music.bitchord.data.listentogether.PartyCoordinator
import com.music.bitchord.data.listentogether.PartyPreview
import com.music.bitchord.data.listentogether.ServerUrl
import com.music.bitchord.data.listentogether.ServerUrlValidationResult
import kotlinx.coroutines.launch

private fun copy(text: String) { App.instance.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("BitChord", text)); Toast.show(tr("Copied %@", text)) }
private val Letters = Type.title2.semibold.copy(fontFamily = FontFamily.Monospace, letterSpacing = 6.sp, fontSize = 32.sp, lineHeight = 40.sp)

/** Listening together: begin a party, join one, and see who is there. */
object PartyScreen { fun open() = Sheets.show { FormSheet(tr("Listen Together")) { Content() } } }

@Composable
private fun Content() {
    Prefs.epoch; val state = Party.state; val party = PartyCoordinator
    if (state.inParty) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) { Text(Party.code, Letters) }
        Section(tr("Party Code"), tr("Read it out or send it. O and I aren’t used, so an “oh” is always a zero.")) {
            ButtonRow(tr("Copy Code"), symbol = "doc.on.doc") { copy(Party.code) }
            ButtonRow(tr("Share"), symbol = "square.and.arrow.up") { Actions.share(listOfNotNull(Party.link, tr("Listen with me on BitChord Enhanced, party code %@", Party.code)).joinToString("\n\n")) }
        }
        val playback = state.playback; val song = playback.track
        Section(tr("Now Playing"), if (state.controlsLocked) tr("The host has taken control of the music. You can still pause on your own device.") else null) {
            Row(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Cover(song?.thumbnailUrl, 48.dp, radius = 8.dp); Column(Modifier.weight(1f)) { Text(song?.title?.ifEmpty { null } ?: tr("Nothing playing yet"), Type.headline, lines = 1); Text(listOfNotNull(song?.artist?.ifEmpty { null }, if (state.connection != PartyConnection.LIVE) tr("Reconnecting…") else if (state.clockSynced) tr("In sync · %@ ms round trip", state.roundTripMs) else tr("Measuring the clock…")).joinToString(" · "), Type.footnote, colors.secondary, lines = 2) } }
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                Pressable({ party.previous() }, Modifier.size(48.dp), state.canControl, label = tr("Previous")) { SymbolIcon("backward.end.fill", 22.dp, tint = if (state.canControl) colors.label else colors.tertiary) }
                Pressable({ if (playback.isPlaying) party.pause() else party.play() }, Modifier.size(54.dp).background(if (state.canControl) colors.accent else colors.fill, CapsuleShape), state.canControl, label = tr(if (playback.isPlaying) "Pause for everyone" else "Play for everyone")) { SymbolIcon(if (playback.isPlaying) "pause.fill" else "play.fill", 22.dp, tint = Color.White) }
                Pressable({ party.next() }, Modifier.size(48.dp), state.canControl, label = tr("Next")) { SymbolIcon("forward.end.fill", 22.dp, tint = if (state.canControl) colors.label else colors.tertiary) }
            }
        }
        val ahead = state.queue.items.size - maxOf(0, playback.queueIndex + 1)
        Section(if (ahead > 0) tr("Up next · %@", ahead) else tr("Up next")) {
            if (state.queue.items.isEmpty()) Text(tr("Nothing queued. Anything you play goes here for everyone."), Type.callout, colors.secondary, Modifier.padding(16.dp))
            state.queue.items.forEachIndexed { i, track -> RowBase(track.title, track.artist, onTap = { if (!state.canControl || !Party.play(Party.entry(track))) Toast.failure(tr("Only the host can change the music")) }) { if (song?.videoId == track.videoId) SymbolIcon("speaker.wave.2.fill", 15.dp, tint = colors.accent) else if (state.canControl && i > playback.queueIndex) Pressable({ party.queueRemove(track.videoId) }, Modifier.size(32.dp), label = tr("Remove")) { SymbolIcon("xmark", 12.dp, tint = colors.tertiary) } } }
        }
        Section(tr("Listening · %@ of %@", state.members.size, state.maxMembers), tr("A party holds %@ devices. Anyone in it can control the music.", state.maxMembers)) {
            if (state.isHost) { RowBase(tr("Party size"), tr("Only you can change capacity or remove listeners")) { Stepper(state.maxMembers, maxOf(2, state.members.size)..10) { party.setMaxMembers(it) } }; ToggleRow(tr("Only I control the music"), state.hostOnlyControl, tr("Everyone else listens along and can pause on their own device")) { party.setHostOnlyControl(it) } }
            for (member in state.members) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Avatar(member.avatarUrl, member.name, 36.dp); Column(Modifier.weight(1f)) { Text(member.name + if (state.isMe(member)) " · " + tr("You") else "", Type.body, lines = 1); if (!member.connected || member.isHost) Text(tr(if (!member.connected) "Away, their slot is held" else "Host"), Type.footnote, colors.secondary) }
                if (state.isHost && !member.isHost) Pressable({ party.kick(member.memberId); Toast.show(tr("Removed %@", member.name), Toast.Kind.Info) }, Modifier.size(34.dp), label = tr("Remove")) { SymbolIcon("person.crop.circle.badge.minus", 17.dp, tint = colors.red) }
            }
        }
        Section { RowBase(tr("Leave the party"), tr("The others carry on listening"), tint = colors.red, onTap = { Player.scope.launch { Party.leave(); Toast.show(tr("Left the party"), Toast.Kind.Info) } }) }
    } else {
        if (!Auth.signedIn) Section(footer = tr("Listening together needs an account, so everyone in the party can see who else is in it.")) { val close = LocalCloseSheet.current; ButtonRow(tr("Sign In…")) { close(); Auth.loginPresented = true } }
        Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
            Box(Modifier.size(84.dp).background(colors.accent.copy(alpha = 0.14f), CapsuleShape), contentAlignment = Alignment.Center) { SymbolIcon("person.2.fill", 38.dp, tint = colors.accent) }
            Text(tr("Listen to the same song at the same moment, each on their own phone."), Type.subheadline, colors.secondary, align = TextAlign.Center)
            val ready = Auth.signedIn && Party.hasServer && !Party.busy
            CapsuleButton(tr("Create Party"), Modifier.fillMaxWidth(), enabled = ready) { Sheets.show { CreateSheet() } }
            CapsuleButton(tr("Join with a Code"), Modifier.fillMaxWidth(), look = ButtonLook.Gray, enabled = ready) { Sheets.show { JoinSheet() } }
        }
    }
    (Party.failure ?: state.error?.message)?.let { Text(it, Type.footnote, colors.red, Modifier.padding(horizontal = 16.dp)) }
    Section(tr("Advanced"), tr(if (state.inParty) "Leave the party to change the server." else if (Party.hasServer) "Everyone in the party must use the same server." else "Listening together needs a server of your own. Its address goes here.")) { LinkRow(tr("Party Server"), Party.server.removePrefix("https://").ifEmpty { tr(if (Party.hasServer) "Default" else "Not Set Up") }, enabled = !state.inParty) { Sheets.show { ServerSheet() } } }
}

@Composable
private fun Stepper(value: Int, range: IntRange, onChange: (Int) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    @Composable fun step(symbol: String, to: Int) = Pressable({ onChange(to) }, Modifier.size(34.dp).background(colors.fill, CapsuleShape), to in range, label = symbol) { SymbolIcon(symbol, 14.dp, tint = if (to in range) colors.label else colors.tertiary) }
    step("minus", value - 1); Text("$value", Type.title3.digits, modifier = Modifier.widthIn(min = 28.dp), align = TextAlign.Center); step("plus", value + 1)
}

@Composable
private fun CreateSheet() {
    val close = LocalCloseSheet.current; var name by remember { mutableStateOf(Party.nickname) }; var size by remember { mutableIntStateOf(5) }
    FormSheet(tr("Create Party")) {
        Section(tr("Your name in the party")) { FieldRow("", name, tr("Name")) { name = it.take(48) } }
        Section { RowBase(tr("Party size"), tr("You can change it later")) { Stepper(size, 2..10) { size = it } } }
        Party.failure?.let { Text(it, Type.footnote, colors.red) }
        CapsuleButton(tr(if (Party.busy) "Creating…" else "Create Party"), Modifier.fillMaxWidth(), enabled = !Party.busy, busy = Party.busy) { Player.scope.launch { if (Party.create(name.trim(), size)) { close(); Toast.show(tr("Party %@ created", Party.code)) } } }
    }
}

@Composable
private fun JoinSheet() {
    val close = LocalCloseSheet.current; var code by remember { mutableStateOf("") }; var found by remember { mutableStateOf<PartyPreview?>(null) }; var name by remember { mutableStateOf(Party.nickname) }
    FormSheet(tr("Join Party")) {
        val party = found
        if (party == null) {
            Section(tr("Ask the host for the code")) { Field(code, { code = it.uppercase().filter(Char::isLetterOrDigit).take(8) }, "ABC123", Modifier.fillMaxWidth().padding(16.dp), Letters, options = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false), align = TextAlign.Center) }
            Party.failure?.let { Text(it, Type.footnote, colors.red) }
            CapsuleButton(tr(if (Party.busy) "Looking up…" else "Find party"), Modifier.fillMaxWidth(), enabled = code.length >= 6 && !Party.busy, busy = Party.busy) { Player.scope.launch { found = Party.look(code) } }
        } else {
            Section { RowBase(tr("Join %@’s party?", party.hostName), tr("Listening · %@ of %@", party.memberCount, party.maxMembers), "person.2.fill"); if (party.isFull) RowBase(tr("This party is full"), symbol = "person.2.slash", tint = colors.secondary) }
            Section(tr("Your name in the party")) { FieldRow("", name, tr("Name")) { name = it.take(48) } }
            Party.failure?.let { Text(it, Type.footnote, colors.red) }
            CapsuleButton(tr(if (Party.busy) "Joining…" else "Join Party"), Modifier.fillMaxWidth(), enabled = !party.isFull && !Party.busy, busy = Party.busy) { Player.scope.launch { if (Party.join(party.code, name.trim())) close() } }
        }
    }
}

@Composable
private fun ServerSheet() {
    val close = LocalCloseSheet.current; var address by remember { mutableStateOf(Party.server) }; var result by remember { mutableStateOf<Pair<Boolean, String>?>(null) }; var testing by remember { mutableStateOf(false) }
    val clean = address.trim(); val problem = if (clean.isEmpty()) null else PartyCoordinator.serverProblem(clean)
    FormSheet(tr("Party Server")) {
        Section(footer = problem ?: tr("Everyone in the party must use the same server.")) { FieldRow(tr("Address"), address, "https://", options = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false)) { address = it; result = null } }
        Section {
            ButtonRow(tr("Test Connection"), enabled = clean.isNotEmpty() && problem == null && !testing) { testing = true; Player.scope.launch {
                val base = (ServerUrl.parseAndNormalize(clean) as? ServerUrlValidationResult.Valid)?.normalizedUrl; val began = System.currentTimeMillis()
                val ok = base != null && runCatching { org.json.JSONObject(Http.getText("${base.trimEnd('/')}/healthz", timeoutMillis = 10_000)).optBoolean("ok") }.getOrDefault(false)
                result = ok to if (ok) tr("Answered in %@ ms.", System.currentTimeMillis() - began) else tr("Couldn’t verify this party server. Check the address and try again."); testing = false
            } }
            result?.let { (ok, text) -> RowBase(text, symbol = if (ok) "checkmark.circle.fill" else "xmark.circle.fill", tint = if (ok) colors.green else colors.red) }
        }
        CapsuleButton(tr("Save"), Modifier.fillMaxWidth(), enabled = problem == null) { Party.server = clean; close() }
        if (Party.server.isNotEmpty()) Section { ButtonRow(tr("Remove Server…"), colors.red) { Alerts.confirm(tr("Remove Server?"), tr("This removes the saved address from this device. You can add it again later."), tr("Remove Server")) { Party.server = ""; close() } } }
    }
}
