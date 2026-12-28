package com.bitchord.app.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.bitchord.app.App
import com.bitchord.app.data.AppIcon
import com.bitchord.app.data.Auth
import com.bitchord.app.data.Files
import com.bitchord.app.data.Haptic
import com.bitchord.app.data.Haptics
import com.bitchord.app.data.LikedSongs
import com.bitchord.app.data.MusicLanguages
import com.bitchord.app.data.Prefs
import com.bitchord.app.data.Secrets
import com.bitchord.app.data.activeProfile
import com.bitchord.app.data.displayName
import com.bitchord.app.player.Equalizer
import com.bitchord.app.player.Log
import com.bitchord.app.player.LyricWriting
import com.bitchord.app.player.Lyrics
import com.bitchord.app.player.LyricTimes
import com.bitchord.app.player.Models
import com.bitchord.app.player.MovingCovers
import com.bitchord.app.player.WordTiming
import com.bitchord.app.player.Player
import com.bitchord.app.player.QueueEntry
import com.bitchord.app.player.Sound
import com.bitchord.app.player.StreamCache
import com.bitchord.app.ui.kit.Alerts
import com.bitchord.app.ui.kit.CapsuleShape
import com.bitchord.app.ui.kit.Cover
import com.bitchord.app.ui.kit.EmptyState
import com.bitchord.app.ui.kit.Pressable
import com.bitchord.app.ui.kit.RoundButton
import com.bitchord.app.ui.kit.Segments
import com.bitchord.app.ui.kit.Slide
import com.bitchord.app.ui.kit.Spinner
import com.bitchord.app.ui.kit.SymbolIcon
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Toast
import com.bitchord.app.ui.kit.Toggle
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.colors
import com.bitchord.app.ui.kit.digits
import com.bitchord.app.ui.kit.rounded
import com.bitchord.app.ui.kit.semibold
import com.bitchord.app.ui.kit.tap
import com.bitchord.app.ui.kit.tr
import com.bitchord.app.ui.pages.Avatar
import com.bitchord.app.ui.pages.Chip
import com.bitchord.app.ui.pages.SearchBox
import com.bitchord.app.ui.pages.songCount
import com.bitchord.app.ui.root.Actions
import com.bitchord.app.ui.root.ListPage
import com.bitchord.app.ui.root.Navigation
import com.music.bitchord.data.lyrics.LyricsSource
import com.music.bitchord.data.scrobbling.ScrobbleBridge
import com.music.bitchord.data.settings.AppSettings
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun open(page: @Composable () -> Unit) = Navigation.settingsStack.push(page)

// ---- Feel and language -----------------------------------------------------

@Composable
fun HapticsPage() = SettingsForm(tr("Haptic Feedback")) {
    Prefs.epoch
    Section(footer = tr("Only while you touch BitChord. The lock screen and your headphones never vibrate.")) { ToggleRow(tr("Haptic Feedback"), Haptics.enabled) { Haptics.enabled = it } }
    if (Haptics.enabled) {
        Section(tr("Strength")) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) { SymbolIcon("iphone", 17.dp, tint = colors.secondary); Slide(Haptics.strength, 0.2f..1f, Modifier.weight(1f), step = 0.1f) { Haptics.strength = it; Haptics.play(Haptic.Resume) }; SymbolIcon("iphone.radiowaves.left.and.right", 19.dp, tint = colors.secondary) }
            ButtonRow(tr("Try It")) { Haptics.play(Haptic.Resume) }
        }
        Section(tr("Vibrate For")) { for (kind in Haptics.Kind.entries) ToggleRow(kind.title, Haptics.plays(kind), kind.detail) { Haptics.set(kind, it); if (it) Haptics.play(kind.example) } }
    }
}

@Composable
fun MusicLanguagesPage() {
    var words by remember { mutableStateOf("") }; Prefs.epoch; val chosen = MusicLanguages.chosen
    SettingsForm(tr("Music Languages")) {
        SearchBox(words, tr("Search")) { words = it }
        @Composable fun part(codes: List<String>, title: String, foot: String?) { val shown = codes.filter { words.isBlank() || MusicLanguages.name(it).contains(words, true) || MusicLanguages.name(it, false).contains(words, true) }; if (shown.isNotEmpty()) Section(title, foot) { for (code in shown) { val here = MusicLanguages.name(code, false)
            PickRow(MusicLanguages.name(code), code in chosen, here.takeIf { !it.equals(MusicLanguages.name(code), true) }) { Haptics.play(Haptic.Select); MusicLanguages.picked = if (code in chosen) chosen - code else chosen + code } } } }
        part(MusicLanguages.native, tr("Yours"), tr("Songs in the languages you pick come up a little higher when you search. Pick none to leave the order as it is."))
        part(MusicLanguages.known.filter { it !in MusicLanguages.native }.sortedBy { MusicLanguages.name(it).lowercase() }, tr("More Languages"), null)
    }
}

// ---- Sound -----------------------------------------------------------------

@Composable
fun SoundModePage() = SettingsForm(tr("Sound Mode")) {
    Prefs.epoch; val mode = Prefs.string("sound_mode", "TRANSPARENT")
    Section { for ((key, detail) in listOf("TRANSPARENT" to "The recording as it was made", "ENHANCED" to "Adds clarity, and allows the equalizer and spatial effect", "DYNAMIC" to "Louder and fuller, with evened-out peaks")) PickRow(tr(modeName(key)), mode == key, tr(detail)) { Haptics.play(Haptic.Select); Prefs.put("sound_mode", key); Sound.applyMode(); Equalizer.apply() } }
    if (mode == "ENHANCED") Section(tr("Clarity")) {
        ChoiceRow(tr("Tuned For"), listOf("REFERENCE" to "Reference", "SPEAKER" to "Speakers", "HEADPHONE" to "Headphones", "DAC" to "External DAC").map { it.first to tr(it.second) }, Prefs.string("clarity_preset", "REFERENCE")) { Prefs.put("clarity_preset", it); Sound.applyMode() }
        val wet = Prefs.float("clarity_wet", 1f); SliderRow(tr("Amount"), wet, 0f..1f, if (wet == 0f) tr("Off") else "${Math.round(wet * 100)}%", 0.05f) { Prefs.put("clarity_wet", it); Sound.applyMode() }
    }
}

private val presets = listOf(
    "Flat" to listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f), "Acoustic" to listOf(3f, 1.5f, 0f, 1.5f, 2.5f, 2f, 1f), "Bass Boost" to listOf(6f, 4f, 1.5f, 0f, 0f, 0f, 0f), "Bass Cut" to listOf(-6f, -4f, -1.5f, 0f, 0f, 0f, 0f),
    "Vocal" to listOf(-3f, -1.5f, 1f, 3.5f, 3f, 1f, -1f), "Treble Boost" to listOf(0f, 0f, 0f, 0f, 1.5f, 3.5f, 5f), "Treble Cut" to listOf(0f, 0f, 0f, 0f, -1.5f, -3.5f, -5f), "Loudness" to listOf(6f, 3.5f, 0f, -1.5f, -1f, 2f, 5f),
    "Spoken Word" to listOf(-5f, -2.5f, 1.5f, 4f, 3.5f, 1.5f, -2f), "Electronic" to listOf(5f, 3f, -1f, 0f, 1f, 3f, 4f), "Rock" to listOf(4f, 2.5f, -1f, -1.5f, 1f, 3f, 3.5f), "Hip Hop" to listOf(6f, 4f, 0.5f, -1f, 0.5f, 2f, 2.5f),
    "Jazz" to listOf(3f, 1.5f, 0f, 1f, 1.5f, 2f, 2.5f), "Classical" to listOf(3f, 2f, 0f, 0f, 1f, 2.5f, 3f), "Small Speakers" to listOf(5f, 4f, 2f, 0.5f, 0f, -1f, -2f), "Late Night" to listOf(3f, 1f, 0f, 1.5f, 1f, -1f, -3f),
)

@Composable
fun EqualizerPage() = SettingsForm(tr("Equalizer")) {
    Prefs.epoch; val on = Equalizer.enabled
    Section(footer = if (Prefs.string("sound_mode", "TRANSPARENT") == "ENHANCED") null else tr("Choose the Enhanced sound mode to hear the equalizer.")) { ToggleRow(tr("Equalizer"), on) { Equalizer.enabled = it; Equalizer.apply() } }
    Column(Modifier.graphicsLayer { alpha = if (on) 1f else 0.4f }, Arrangement.spacedBy(18.dp)) {
        Segments(listOf(false to tr("Dynamic"), true to tr("Manual")), Equalizer.byHand) { if (on) { Equalizer.byHand = it; Equalizer.apply() } }
        if (Equalizer.byHand) {
            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { for ((name, bands) in presets) Chip(tr(name), Equalizer.bands == bands) { if (on) { Equalizer.bands = bands; Equalizer.apply() } } }
            Row(Modifier.fillMaxWidth().background(colors.secondaryGrouped, rounded(24.dp)).padding(horizontal = 8.dp, vertical = 16.dp)) {
                Equalizer.bandsHz.forEachIndexed { i, hz -> Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { BandSlider(Equalizer.bands[i], if (hz >= 1000) "${if (hz % 1000 == 0) "${hz / 1000}" else "${hz / 1000f}"}k" else "$hz", on) { Equalizer.bands = Equalizer.bands.toMutableList().apply { set(i, it) }; Equalizer.apply() } } }
            }
        } else TonePad(on)
        Section(tr("Balance")) { Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Text("L", Type.caption, colors.secondary); Slide(Equalizer.balance, -1f..1f, Modifier.weight(1f), step = 0.02f, enabled = on) { Equalizer.balance = it; Equalizer.apply() }; Text("R", Type.caption, colors.secondary) } }
    }
}

@Composable
private fun BandSlider(value: Float, label: String, enabled: Boolean, onChange: (Float) -> Unit) {
    val now by rememberUpdatedState(value); val change by rememberUpdatedState(onChange); val track = colors.fill; val ink = colors.accent
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (kotlin.math.abs(value) < 0.05f) "0" else "%+.1f".format(value).removeSuffix(".0"), Type.caption2.digits, if (kotlin.math.abs(value) < 0.05f) colors.secondary else colors.accent, lines = 1)
        Canvas(Modifier.size(38.dp, 160.dp).pointerInput(enabled) { if (enabled) awaitEachGesture { val down = awaitFirstDown(); fun tell(y: Float) { val v = Math.round((1 - (y / size.height).coerceIn(0f, 1f)) * 48 - 24) / 2f; if (v != now) { change(v); if (v == 0f) Haptics.play(Haptic.Tick) } }; tell(down.position.y); drag(down.id) { it.consume(); tell(it.position.y) } } }) {
            val x = size.width / 2; val w = 5.dp.toPx(); val y = size.height * (1 - (value + 12) / 24); val r = 11.dp.toPx(); val cap = androidx.compose.ui.graphics.StrokeCap.Round
            drawLine(track, Offset(x, w / 2), Offset(x, size.height - w / 2), w, cap); drawLine(ink, Offset(x, size.height / 2), Offset(x, y.coerceIn(r, size.height - r)), w, cap)
            drawCircle(Color.Black.copy(alpha = 0.14f), r, Offset(x, y.coerceIn(r, size.height - r) + 1.5.dp.toPx())); drawCircle(Color.White, r, Offset(x, y.coerceIn(r, size.height - r)))
        }
        Text(label, Type.caption2, colors.secondary, lines = 1)
    }
}

@Composable
private fun TonePad(enabled: Boolean) = Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Text(tr("Drag left for warmer, right for brighter. Up brings voices forward."), Type.subheadline, colors.secondary, Modifier.fillMaxWidth())
    val dots = colors.secondary; val ink = colors.accent; val steps = Equalizer.STEPS; val x = Equalizer.toneX; val y = Equalizer.toneY
    Canvas(Modifier.fillMaxWidth().height(230.dp).background(colors.secondaryGrouped, rounded(24.dp)).padding(12.dp).pointerInput(enabled) { if (enabled) awaitEachGesture {
        val down = awaitFirstDown(); val inset = 19.dp.toPx()
        fun tell(at: Offset) { val nx = Math.round(((at.x - inset) / (size.width - 2 * inset)).coerceIn(0f, 1f) * steps * 2) - steps; val ny = steps - Math.round(((at.y - inset) / (size.height - 2 * inset)).coerceIn(0f, 1f) * steps * 2); if (nx != Equalizer.toneX || ny != Equalizer.toneY) { Equalizer.toneX = nx; Equalizer.toneY = ny; Haptics.play(Haptic.Tick); Equalizer.apply() } }
        tell(down.position); drag(down.id) { it.consume(); tell(it.position) }
    } }) {
        val inset = 19.dp.toPx(); val w = size.width - 2 * inset; val h = size.height - 2 * inset
        for (c in 0..steps * 2) for (r in 0..steps * 2) drawCircle(dots.copy(alpha = if (c == steps || r == steps) 0.4f else 0.2f), 2.5.dp.toPx(), Offset(inset + w * c / (steps * 2), inset + h * r / (steps * 2)))
        val puck = Offset(inset + w * (x + steps) / (steps * 2), inset + h * (steps - y) / (steps * 2)); drawCircle(Color.Black.copy(alpha = 0.16f), inset + 3.dp.toPx(), puck + Offset(0f, 2.dp.toPx())); drawCircle(ink, inset, puck)
    }
    fun signed(v: Int) = if (v > 0) "+$v" else "$v"
    Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) { Text(tr("Tilt %@", signed(x)), Type.body); Text(tr("Contour %@", signed(y)), Type.body) }
    Segments(listOf(false to tr("Broad"), true to tr("Focused")), Equalizer.focused) { if (enabled) { Equalizer.focused = it; Equalizer.apply() } }
}

// ---- Files -----------------------------------------------------------------

@Composable
fun ModelsPage() = SettingsForm(tr("Models")) {
    Section(tr("Automix"), tr("BitChord finds beats and keys by itself. This one hears where somebody sings, so two voices never meet in a mix.")) { ModelRow(Models.Model.Vocals.title, Models.Model.Vocals.detail, listOf(Models.Model.Vocals)) }
    Section(tr("Karaoke")) { ModelRow(Models.Model.Stems.title, Models.Model.Stems.detail, listOf(Models.Model.Stems)) }
    Section(tr("Lyrics")) { ModelRow(Models.Model.Lyrics.title, Models.Model.Lyrics.detail, listOf(Models.Model.Lyrics)); for (size in LyricWriting.Size.entries) ModelRow("${tr("Lyrics Writer")} · ${size.title}", null, size.models) }
}

@Composable
fun wordTimingState(): String { Prefs.epoch; return tr(if (!WordTiming.wanted) "Off" else when (Models.status(Models.Model.Lyrics)) { Models.Status.Installed -> "On"; is Models.Status.Downloading -> "Downloading"; else -> "Not Installed" }) }

@Composable
fun WordTimingPage() = SettingsForm(tr("Word Timing")) {
    Prefs.epoch
    Section(footer = tr("Lights each word as it is sung. Works the device harder.") + "\n" + tr("Works in most languages.")) {
        ToggleRow(tr("Word Timing"), WordTiming.wanted) { on -> WordTiming.wanted = on; if (on) Models.download(Models.Model.Lyrics) else Models.cancel(Models.Model.Lyrics) }
    }
    Section { ModelRow(Models.Model.Lyrics.title, null, listOf(Models.Model.Lyrics)) }
}

@Composable
fun TimedLyricsPage() {
    var all by remember { mutableStateOf<List<LyricTimes.Saved>?>(null) }; var again by remember { mutableStateOf(0) }
    LaunchedEffect(again) { all = LyricTimes.saved() }
    val songs = all.orEmpty()
    ListPage(tr("Timed Lyrics"), trailing = { if (songs.isNotEmpty()) RoundButton("trash", tr("Clear All"), { Alerts.confirm(tr("Delete all timed lyrics?"), tr("The songs are listened to again when they next play."), tr("Delete")) { Player.scope.launch { LyricTimes.deleteAll(); again++ } } }) }, ground = colors.groupedBackground) {
        if (all == null) item { Box(Modifier.fillMaxWidth().padding(60.dp), contentAlignment = Alignment.Center) { Spinner() } }
        else if (songs.isEmpty()) item { EmptyState("quote.bubble", tr("No Timed Lyrics"), tr("Songs show up here once Word Timing has listened to them.")) }
        else {
            item("sum") { Text("${songCount(songs.size)} · ${sizeOf(songs.sumOf { it.bytes })}", Type.footnote, colors.secondary, Modifier.padding(start = 24.dp, bottom = 8.dp)) }
            itemsIndexed(songs, key = { _, it -> it.file.path }) { _, saved -> val song = saved.song; Row(Modifier.fillMaxWidth().animateItem().padding(horizontal = 20.dp, vertical = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Cover(song.art, 44.dp, radius = 6.dp)
                Column(Modifier.weight(1f)) { Text(song.title.orEmpty(), Type.body, lines = 1); Text(listOfNotNull(song.artist, song.label, if (song.total > 0) tr("%@ of %@ lines", song.timed, song.total) else null).filter { it.isNotEmpty() }.joinToString(" · "), Type.footnote, colors.secondary, lines = 1) }
                Pressable({ Player.scope.launch { LyricTimes.delete(saved); again++ } }, Modifier.size(36.dp), label = tr("Delete")) { SymbolIcon("trash", 16.dp, tint = colors.red) }
            } }
        }
    }
}

@Composable
fun CachedSongsPage() {
    var all by remember { mutableStateOf<List<StreamCache.Saved>?>(null) }; var again by remember { mutableStateOf(0) }; val title = tr("Cached Songs")
    LaunchedEffect(again) { all = StreamCache.saved() }
    val songs = all.orEmpty().mapNotNull { saved -> saved.note.entry?.let { it to saved } }; val entries = songs.map { it.first }
    ListPage(title, trailing = { if (songs.isNotEmpty()) RoundButton("trash", tr("Clear All"), { Alerts.confirm(tr("Clear the song cache?"), tr("Every cached song is removed from this device. They will download again when played."), tr("Clear")) { Player.scope.launch { StreamCache.clear(); again++ } } }) }, ground = colors.groupedBackground) {
        if (all == null) item { Box(Modifier.fillMaxWidth().padding(60.dp), contentAlignment = Alignment.Center) { Spinner() } }
        else if (songs.isEmpty()) item { EmptyState("bch-music-note", tr("Nothing cached"), tr("Songs you play are kept on disk so they start instantly and play again offline.")) }
        else {
            item("sum") { Text("${songCount(songs.size)} · ${sizeOf(all.orEmpty().sumOf { java.io.File(it.path).length() })}", Type.footnote, colors.secondary, Modifier.padding(start = 24.dp, bottom = 8.dp)) }
            itemsIndexed(songs, key = { _, it -> it.second.path }) { i, (song, _) -> Row(Modifier.fillMaxWidth().animateItem().tap { Player.play(entries, i, title, "cached:songs") }.padding(horizontal = 20.dp, vertical = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Cover(song.thumbnailUrl, 44.dp, radius = 6.dp); Column(Modifier.weight(1f)) { Text(song.title, Type.body, lines = 1); Text(song.artist, Type.footnote, colors.secondary, lines = 1) }
                Pressable({ Player.scope.launch { StreamCache.forget(song.id); again++ } }, Modifier.size(36.dp), label = tr("Remove")) { SymbolIcon("trash", 16.dp, tint = colors.red) }
            } }
        }
    }
}

@Composable
fun LyricsSourcesPage() {
    Prefs.epoch; val order = Prefs.string("lyrics_source_order").split(','); val all = LyricsSource.entries.sortedBy { order.indexOf(it.name).let { at -> if (at < 0) 99 else at } }
    val on = Prefs.string("lyrics_sources").split(',').filter { it.isNotEmpty() }.toSet().ifEmpty { AppSettings.lyricsSources.value.split(',').toSet() }
    fun keep(new: Set<String>) { if (new.isNotEmpty()) { val text = all.filter { it.name in new }.joinToString(",") { it.name }; AppSettings.setLyricsSources(text); Prefs.put("lyrics_sources", text) } }
    SettingsForm(tr("Lyrics Sources")) {
        Section(footer = tr("Tried top to bottom.")) { all.forEachIndexed { i, one -> Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 9.dp, bottom = 9.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(one.label, Type.body); Text(tr(one.detail), Type.footnote, colors.secondary) }
            Pressable({ if (i > 0) { val moved = all.map { it.name }.toMutableList().apply { add(i - 1, removeAt(i)) }.joinToString(","); AppSettings.setLyricsSourceOrder(moved); Prefs.put("lyrics_source_order", moved) } }, Modifier.size(34.dp).graphicsLayer { alpha = if (i == 0) 0.25f else 1f }, label = tr("Move Up")) { SymbolIcon("arrow.up", 15.dp, tint = colors.secondary) }
            Toggle(one.name in on) { keep(if (it) on + one.name else on - one.name) }
        } } }
        if ("PAXSENIX_SPOTIFY" in on || "PAXSENIX_MUSIXMATCH" in on) Section(tr("PaxSeniX Key"), tr("Get a key at paxsenix.org.")) { SecretRow("paxsenix_api_key", tr("API Key")) { AppSettings.setPaxSenixApiKey(it) } }
        if ("SPICY_LYRICS" in on) Section(tr("SpicyLyrics Key"), tr("Get a server key at developers.spicylyrics.org.")) { SecretRow("spicylyrics_api_key", tr("API Key")) { AppSettings.setSpicyLyricsApiKey(it) } }
        Section(footer = tr("When on, a merely line-synced answer waits for a word-synced one further down the list.")) {
            ToggleRow(tr("Prefer Word-by-Word"), Prefs.bool("prioritize_syllable_sync", true)) { AppSettings.setPrioritizeSyllableSync(it); Prefs.put("prioritize_syllable_sync", it) }
            ButtonRow(tr("Reset to Default")) { AppSettings.resetLyricsSourceSettings(); Prefs.remove("lyrics_sources"); Prefs.remove("lyrics_source_order") }
        }
        if (Player.current != null) Section { ButtonRow(tr("Search Again for This Song")) { Lyrics.fetch(); Toast.show(tr("Looking for lyrics…"), Toast.Kind.Info) } }
    }
}

@Composable
private fun SecretRow(key: String, title: String, onChange: (String) -> Unit) { var value by remember { mutableStateOf(Secrets.get(key).orEmpty()) }; FieldRow(title, value, tr("Required"), secret = true) { value = it; onChange(it.trim()) } }

// ---- Accounts --------------------------------------------------------------

@Composable
fun AccountsPage() = SettingsForm(tr("Accounts")) {
    Prefs.epoch
    Auth.sessionUnavailableReason?.let { Section { RowBase(it, symbol = "exclamationmark.triangle.fill", tint = colors.orange) } }
    Section("YouTube Music") {
        if (Auth.signedIn) {
            Row(Modifier.padding(16.dp, 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) { Avatar(Auth.accountPhotoUrl, Auth.accountName.orEmpty(), 44.dp); Column { Text(Auth.accountName ?: tr("Signed In"), Type.headline, lines = 1); Auth.accountEmail?.takeIf { it.isNotEmpty() }?.let { Text(it, Type.footnote, colors.secondary, lines = 1) } } }
            Auth.listeningAs?.takeIf { it.profiles.size > 1 }?.let { account -> ChoiceRow(tr("Channel"), account.profiles.map { it.profileId to it.name }, account.activeProfile?.profileId.orEmpty()) { Auth.select(account.accountId, it) } }
            for (account in Auth.accounts) if (account.accountId != Auth.listeningAs?.accountId) RowBase(account.displayName, account.email, onTap = { Auth.select(account.accountId, null) }) { Text(tr("Remove"), Type.body, colors.red, Modifier.tap { Alerts.confirm(tr("Remove Account?"), account.displayName, tr("Remove")) { Auth.removeAccount(account.accountId) } }) }
            ButtonRow(tr("Add Account…")) { Auth.loginPresented = true }
            ButtonRow(tr("Sign Out"), colors.red) { Alerts.confirm(tr("Sign Out of YouTube Music?"), null, tr("Sign Out")) { Auth.signOut() } }
        } else ButtonRow(tr("Sign In…")) { Auth.loginPresented = true }
    }
    val fm = !Secrets.get("lastfm_session").isNullOrEmpty(); val brainz = !Secrets.get("listenbrainz_token").isNullOrEmpty()
    Section(tr("Share What You Play")) {
        LinkRow("Discord", tr(if (Secrets.get("discord_token").isNullOrEmpty()) "Not Connected" else if (Prefs.bool("discord_rpc_enabled", true)) "On" else "Off")) { open { DiscordPage() } }
        LinkRow("Last.fm", tr(if (!fm) "Not Connected" else if (Prefs.bool("lastfm_enabled")) "On" else "Off")) { open { LastFmPage() } }
        LinkRow("ListenBrainz", tr(if (!brainz) "Not Connected" else if (Prefs.bool("listenbrainz_enabled")) "On" else "Off")) { open { BrainzPage() } }
        LinkRow("Resonance", tr(if (Secrets.get("resonance_api_key").isNullOrEmpty()) "Not Connected" else if (Prefs.bool("resonance_enabled")) "On" else "Off")) { open { ResonancePage() } }
        if (fm || brainz) LinkRow(tr("Scrobbling Rules")) { open { RulesPage() } }
    }
}

@Composable
private fun LastFmPage() = SettingsForm("Last.fm") {
    Prefs.epoch; var connected by remember { mutableStateOf(!Secrets.get("lastfm_session").isNullOrEmpty()) }; var waiting by remember { mutableStateOf(false) }
    var key by remember { mutableStateOf(Secrets.get("lastfm_api_key").orEmpty()) }; var secret by remember { mutableStateOf(Secrets.get("lastfm_secret").orEmpty()) }
    if (connected) {
        Section {
            Prefs.string("lastfm_username").takeIf { it.isNotEmpty() }?.let { ValueRow(tr("Account"), it) }
            ToggleRow("Last.fm", Prefs.bool("lastfm_enabled")) { AppSettings.setLastFmEnabled(it) }
            if (Prefs.bool("lastfm_enabled")) { ToggleRow(tr("Scrobble Songs"), Prefs.bool("lastfm_scrobble", true)) { AppSettings.setLastFmScrobble(it) }; ToggleRow(tr("Show Now Playing"), Prefs.bool("lastfm_nowplaying", true)) { AppSettings.setLastFmNowPlaying(it) } }
        }
        Section { ButtonRow(tr("Disconnect"), colors.red) { AppSettings.setLastFmSession(""); AppSettings.setLastFmUsername(""); AppSettings.setLastFmEnabled(false); connected = false } }
    } else {
        Section(footer = tr("Create both at last.fm/api. They stay on this phone, encrypted.")) { FieldRow(tr("API Key"), key, tr("Required"), true) { key = it; AppSettings.setLastFmApiKey(it.trim()) }; FieldRow(tr("Shared Secret"), secret, tr("Required"), true) { secret = it; AppSettings.setLastFmSecret(it.trim()) } }
        Section { if (waiting) Row(Modifier.padding(16.dp), Arrangement.spacedBy(10.dp)) { Spinner(18.dp); Text(tr("Allow BitChord in your browser"), Type.body, colors.secondary) } else ButtonRow(tr("Connect to Last.fm…"), enabled = key.isNotBlank() && secret.isNotBlank()) { waiting = true } }
        LaunchedEffect(waiting) {
            if (!waiting) return@LaunchedEffect
            val answer = kotlinx.coroutines.suspendCancellableCoroutine<Pair<Boolean, String?>> { wait -> ScrobbleBridge.lastFmAuthUrl { ok, message -> if (wait.isActive) wait.resumeWith(Result.success(ok to message)) } }
            val parts = answer.second?.split('\n', limit = 2)
            if (!answer.first || parts?.size != 2) { Toast.failure(answer.second ?: tr("Couldn't connect")); waiting = false; return@LaunchedEffect }
            Actions.open(parts[0])
            for (attempt in 0 until 24) { delay(5_000); val ok = kotlinx.coroutines.suspendCancellableCoroutine<Boolean> { wait -> ScrobbleBridge.lastFmComplete(parts[1]) { ok, _ -> if (wait.isActive) wait.resumeWith(Result.success(ok)) } }; if (ok) { connected = true; AppSettings.setLastFmEnabled(true); break } }
            waiting = false
        }
    }
}

/** The four icons, the chosen one in a frame. */
@Composable
fun IconRow() = Row(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
    Prefs.epoch; val now = AppIcon.chosen
    for (one in AppIcon.entries) Column(Modifier.weight(1f).tap { Haptics.play(Haptic.Select); AppIcon.chosen = one }, Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        Box(Modifier.then(if (one == now) Modifier.border(2.dp, colors.accent, rounded(17.5.dp)) else Modifier).padding(4.dp).size(60.dp).clip(rounded(13.5.dp)).border(0.5.dp, colors.label.copy(alpha = 0.12f), rounded(13.5.dp))) {
            // The outer sixth is what a home screen cuts away.
            for (layer in listOf(one.back, one.mark)) Image(painterResource(layer), null, Modifier.requiredSize(90.dp).align(Alignment.Center))
        }
        Text(tr(one.word), if (one == now) Type.footnote.semibold else Type.footnote, if (one == now) colors.label else colors.secondary, lines = 1)
    }
}

@Composable
fun SpotifyCanvasPage() = SettingsForm("Spotify Canvas") {
    Prefs.epoch; var cookie by remember { mutableStateOf(Secrets.get("spotify_spdc_token").orEmpty()) }
    Section(tr("Spotify Cookie"), tr("Paste the sp_dc cookie from an open Spotify web session. BitChord uses it only to look up looping motion art. Leave blank to skip.")) { FieldRow("sp_dc", cookie, tr("Required"), true) { cookie = it; AppSettings.setSpotifySpdc(it.trim()); MovingCovers.again() } }
    Section(footer = tr("Prefer Spotify asks Spotify's catalogue first when looking one up.")) { ToggleRow(tr("Prefer Spotify catalogue"), Prefs.bool("prioritize_spotify_canvas")) { AppSettings.setPrioritizeSpotifyCanvas(it); MovingCovers.again() } }
}

@Composable
private fun BrainzPage() = SettingsForm("ListenBrainz") {
    Prefs.epoch; var token by remember { mutableStateOf(Secrets.get("listenbrainz_token").orEmpty()) }
    Section(footer = tr("Find your token at listenbrainz.org/settings.")) { FieldRow(tr("User Token"), token, tr("Required"), true) { token = it.trim(); AppSettings.setListenBrainzToken(token); if (token.isEmpty()) AppSettings.setListenBrainzEnabled(false) }; ToggleRow(tr("Scrobble Songs"), Prefs.bool("listenbrainz_enabled"), enabled = token.isNotEmpty()) { AppSettings.setListenBrainzEnabled(it) } }
}

@Composable
private fun RulesPage() = SettingsForm(tr("Scrobbling Rules")) {
    Prefs.epoch; val share = Prefs.float("scrobble_delay_percent", 0.5f); val most = (Prefs.get("scrobble_delay_seconds") as? Int) ?: 180; val least = (Prefs.get("scrobble_min_duration") as? Int) ?: 30
    Section(footer = tr("A song is scrobbled at whichever comes first.")) { SliderRow(tr("After Playing"), share, 0.25f..0.9f, "${Math.round(share * 100)}%", 0.05f) { AppSettings.setScrobbleDelayPercent(it) }; SliderRow(tr("Or at Most"), most.toFloat(), 30f..480f, "$most s", 10f) { AppSettings.setScrobbleDelaySeconds(it.toInt()) } }
    Section { SliderRow(tr("Ignore Songs Under"), least.toFloat(), 10f..120f, "$least s", 5f) { AppSettings.setScrobbleMinDuration(it.toInt()) } }
    Section { ChoiceRow(tr("Artist"), listOf("track" to tr("All Artists"), "album" to tr("Main Artist Only")), Prefs.string("scrobble_primary_artist", "track")) { AppSettings.setScrobblePrimaryArtist(it) } }
}

// ---- Backup, reports, licences ---------------------------------------------

/** What must never be in a file that leaves the phone. */
private val privateKeys = Regex("cookie|token|secret|session|password|api_key|last_position|home_for|spdc", RegexOption.IGNORE_CASE)

@Composable
fun BackupRows() {
    fun write(uri: Uri) = Player.scope.launch(Dispatchers.IO) {
        val out = org.json.JSONObject().put("bitchord", 2).put("settings", org.json.JSONObject().apply { for ((key, value) in Prefs.all()) if (!privateKeys.containsMatchIn(key) && value != null) put(key, org.json.JSONObject().put("t", value.javaClass.simpleName).put("v", if (value is Float) value.toDouble() else value)) })
            .put("liked", org.json.JSONArray(Files.json.encodeToString(kotlinx.serialization.builtins.ListSerializer(QueueEntry.serializer()), LikedSongs.songs.filter { !it.isLocal })))
            .put("listening", org.json.JSONObject().apply { Files.file("listening").listFiles().orEmpty().filter { it.name.endsWith(".json") }.forEach { put(it.name, org.json.JSONObject(it.readText())) } })
        val ok = runCatching { App.instance.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(out.toString(1).toByteArray()) } }.isSuccess
        withContext(Dispatchers.Main) { if (ok) Toast.show(tr("Backup saved")) else Toast.failure(tr("The backup could not be saved.")) }
    }
    fun read(uri: Uri) = Player.scope.launch(Dispatchers.IO) {
        val ok = runCatching {
            val text = App.instance.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }; val all = org.json.JSONObject(text); val settings = all.getJSONObject("settings")
            for (key in settings.keys()) { if (privateKeys.containsMatchIn(key)) continue; val one = settings.getJSONObject(key); Prefs.put(key, when (one.getString("t")) { "Integer", "int" -> one.getInt("v"); "Long", "long" -> one.getLong("v"); "Boolean", "boolean" -> one.getBoolean("v"); "Float", "float" -> one.getDouble("v").toFloat(); else -> one.getString("v") }) }
            val liked = Files.json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(QueueEntry.serializer()), all.optJSONArray("liked")?.toString() ?: "[]")
            val months = all.optJSONObject("listening"); val folder = Files.file("listening").apply { mkdirs() }
            months?.keys()?.forEach { name -> if (name.matches(Regex("[0-9]{4}-[0-9]{2}\\.json")) && !java.io.File(folder, name).exists()) java.io.File(folder, name).writeText(months.getJSONObject(name).toString()) }
            withContext(Dispatchers.Main) { for (song in liked.reversed()) if (!LikedSongs.holds(song)) LikedSongs.set(song, true); com.bitchord.app.data.Look.load(); com.bitchord.app.ui.root.Appearance.epoch++; Player.engine?.let(Sound::applyAll) }
        }.isSuccess
        withContext(Dispatchers.Main) { if (ok) Toast.show(tr("Backup restored")) else Toast.failure(tr("This file is not a BitChord backup.")) }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { it?.let(::write) }
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(::read) }
    ButtonRow(tr("Back Up…")) { save.launch("BitChord Enhanced ${java.time.LocalDate.now()}.json") }
    ButtonRow(tr("Restore…")) { load.launch(arrayOf("application/json", "text/*", "application/octet-stream")) }
}

@Composable
fun ReportPage() {
    val text = remember { "BitChord Enhanced ${Updates.version} · Android ${android.os.Build.VERSION.RELEASE} · ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}\n\n" + Log.text() }
    SettingsForm(tr("Diagnostic Report"), trailing = { RoundButton("square.and.arrow.up", tr("Share"), { Actions.share(text) }) }) { SelectionContainer { Text(text, Type.caption, colors.secondary) } }
}

@Composable
fun LicencesPage() = SettingsForm(tr("Acknowledgements")) {
    val all = remember { runCatching { App.instance.assets.open("licences.txt").use { it.readBytes().decodeToString() } }.getOrDefault("") }
    for (part in all.split("\n=====\n")) if (part.isNotBlank()) { val name = part.trim().lineSequence().first(); var open by remember { mutableStateOf(false) }; Section { RowBase(name, onTap = { open = !open }) { SymbolIcon("chevron.forward", 12.dp, Modifier.graphicsLayer { rotationZ = if (open) 90f else 0f }, colors.tertiary) }; if (open) Text(part.trim().lineSequence().drop(1).joinToString("\n").trim(), Type.caption, colors.secondary, Modifier.padding(16.dp)) } }
}
