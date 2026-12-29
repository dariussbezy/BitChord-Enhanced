package com.bitchord.app.ui.player

import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.bitchord.app.App
import com.bitchord.app.data.Haptic
import com.bitchord.app.data.Haptics
import com.bitchord.app.data.Prefs
import com.bitchord.app.player.AiKeys
import com.bitchord.app.player.Cast
import com.bitchord.app.player.LyricWriting
import com.bitchord.app.player.Lyrics
import com.bitchord.app.player.LyricsTiming
import com.bitchord.app.player.Models
import com.bitchord.app.player.MovingCovers
import com.bitchord.app.player.Player
import com.bitchord.app.player.QueueEntry
import com.bitchord.app.player.Route
import com.bitchord.app.player.Translator
import com.bitchord.app.player.WrittenLyrics
import com.bitchord.app.player.about
import com.bitchord.app.player.keyPage
import com.bitchord.app.player.title
import com.bitchord.app.ui.kit.CapsuleButton
import com.bitchord.app.ui.kit.CapsuleShape
import com.bitchord.app.ui.kit.Cover
import com.bitchord.app.ui.kit.Detent
import com.bitchord.app.ui.kit.EmptyState
import com.bitchord.app.ui.kit.Field
import com.bitchord.app.ui.kit.LocalCloseSheet
import com.bitchord.app.ui.kit.Motion
import com.bitchord.app.ui.kit.Pressable
import com.bitchord.app.ui.kit.RoundButton
import com.bitchord.app.ui.kit.SheetBar
import com.bitchord.app.ui.kit.Sheets
import com.bitchord.app.ui.kit.Slide
import com.bitchord.app.ui.kit.Spinner
import com.bitchord.app.ui.kit.SymbolIcon
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Toast
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.bold
import com.bitchord.app.ui.kit.colors
import com.bitchord.app.ui.kit.digits
import com.bitchord.app.ui.kit.medium
import com.bitchord.app.ui.kit.rounded
import com.bitchord.app.ui.kit.semibold
import com.bitchord.app.ui.kit.tap
import com.bitchord.app.ui.kit.tr
import com.bitchord.app.ui.pages.SearchBox
import com.bitchord.app.ui.root.Actions
import com.bitchord.app.ui.settings.ButtonRow
import com.bitchord.app.ui.settings.FieldRow
import com.bitchord.app.ui.settings.FormSheet
import com.bitchord.app.ui.settings.LinkRow
import com.bitchord.app.ui.settings.ModelRow
import com.bitchord.app.ui.settings.PickRow
import com.bitchord.app.ui.settings.RowBase
import com.bitchord.app.ui.settings.Section
import com.bitchord.app.ui.settings.SliderRow
import com.bitchord.app.ui.settings.ToggleRow
import com.bitchord.app.ui.settings.sizeOf
import com.bitchord.nativecore.AiKind
import com.bitchord.nativecore.KaraokeStatus
import com.bitchord.nativecore.NerdStatsRec
import com.music.bitchord.data.lyrics.LyricsBridge.LyricsProviderState
import com.music.bitchord.data.lyrics.LyricsSource
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the player's buttons and its menu bring up. */
object PlayerSheets {
    fun lyricsSource() = Sheets.show(Detent.Medium, Detent.Large) { SourceSheet() }
    fun lyricWriting() = Sheets.show(Detent.Large) { FormSheet(tr("Write Missing Lyrics")) { WritingRows() } }
    fun lyricsTiming() = Sheets.show(Detent.Fits) { TimingSheet() }
    fun language() = Sheets.show(Detent.Large) { LanguageSheet() }
    fun speedPitch() = Sheets.show(Detent.Fits) { SpeedSheet() }
    fun karaoke() = Sheets.show(Detent.Medium, Detent.Large) { KaraokeSheet() }
    fun output() = Sheets.show(Detent.Medium, Detent.Large) { OutputSheet() }
    fun pipeline() = Sheets.show(Detent.Large, dark = true) { PipelineSheet() }
    fun mix() = Sheets.show(Detent.Fits, dark = true) { MixSheet() }
    fun shareLyrics(rows: List<LyricRow>) { if (rows.isNotEmpty()) Sheets.show(Detent.Large, dark = true) { ShareSheet(rows) } }
}

// ---- Lyrics ----------------------------------------------------------------

/** The services that are switched on, in the listener's order. */
fun lyricSources(): List<LyricsSource> {
    val on = Prefs.string("lyrics_sources", "").split(',').filter { it.isNotEmpty() }.toSet(); val order = Prefs.string("lyrics_source_order", "").split(',')
    return LyricsSource.entries.filter { on.isEmpty() || it.name in on }.sortedBy { order.indexOf(it.name).let { at -> if (at < 0) 99 else at } }
}

@Composable
private fun SourceSheet() {
    val close = LocalCloseSheet.current; val song = Player.current; val scope = Lyrics
    var misses by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { Lyrics.loadSources() }
    val all = lyricSources()
    fun now(it: LyricsSource) = Lyrics.lines.isNotEmpty() && (scope.source == it.label || scope.source == it.name)
    val found = all.filter { Lyrics.states[it.name] == LyricsProviderState.FOUND || now(it) }
    val none = all.filter { Lyrics.states[it.name].let { s -> s == LyricsProviderState.NOT_FOUND || s == LyricsProviderState.BLOCKED } && !now(it) }
    val busy = Lyrics.loading || Lyrics.states.values.any { it == LyricsProviderState.FETCHING }
    FormSheet(tr("Lyrics Source"), leading = { RoundButton("arrow.clockwise", tr("Search Again"), { misses = false; Lyrics.searchAgain() }, enabled = !busy) }) {
        if (song != null) Row(Modifier.padding(horizontal = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Cover(song.thumbnailUrl, 48.dp, radius = 8.dp); Column { Text(song.title, Type.headline, lines = 1); Text(song.artist, Type.subheadline, colors.secondary, lines = 1) } }
        if (found.isEmpty() && !busy) EmptyState("quote.bubble", tr("No lyrics for this track"), tr("None of your sources has the words to this song yet."))
        else Section(modifier = Modifier.animateContentSize(Motion.smooth(0.3))) {
            for (one in found) PickRow(one.label, now(one), Lyrics.results[one.name]?.takeIf { it.isNotEmpty() }?.let { lines -> tr(if (lines.any { it.words.isNotEmpty() }) "Word by word" else if (lines.any { it.timeMs > 0 }) "Line by line" else "Not timed") }) { if (!now(one)) Lyrics.choose(one.name); close() }
            if (busy) Row(Modifier.padding(16.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) { Spinner(18.dp); Text(tr("Looking for lyrics…"), Type.body, colors.secondary) }
        }
        if (none.isNotEmpty() && found.isNotEmpty()) Section(modifier = Modifier.animateContentSize(Motion.smooth(0.3))) {
            RowBase(tr("No Lyrics"), onTap = { misses = !misses }) { Text("${none.size}", Type.body.digits, colors.secondary); SymbolIcon("chevron.forward", 12.dp, Modifier.graphicsLayer { rotationZ = if (misses) 90f else 0f }, colors.tertiary) }
            if (misses) for (one in none) RowBase(one.label) { if (Lyrics.states[one.name] == LyricsProviderState.BLOCKED) Text(tr("Unavailable"), Type.subheadline, colors.tertiary) }
        }
        if (song != null) {
            val written = WrittenLyrics.song(song.id); val state = LyricWriting.state(song.id)
            val by = LyricWriting.writer
            Section(footer = if (by != null) tr("Written by %@, with a mistake here and there. The song is sent to it.", by.title) else tr("Gemini, Groq or ChatGPT can write them, with a key of your own.")) {
                if (written != null && Lyrics.source != WrittenLyrics.LABEL) ButtonRow(tr("Use the One Written Here")) { Lyrics.choose(WrittenLyrics.LABEL); close() }
                if (written != null) ButtonRow(tr("Correct the Words…")) { Sheets.show(Detent.Large) { Corrections(written) } }
                if (state is LyricWriting.State.Failed) RowBase(state.reason, symbol = "exclamationmark.triangle", tint = colors.orange)
                if (state is LyricWriting.State.Writing) { RowBase(tr(if (state.reading) "Checking the words…" else "Listening to the song…")) { Text("${(state.progress * 100).toInt()}%", Type.body.digits, colors.secondary) }; ButtonRow(tr("Stop"), colors.red) { LyricWriting.stop() } }
                else if (by != null) ButtonRow(tr(if (written == null) "Write Lyrics from the Song" else "Write Them Again")) { WrittenLyrics.remove(song.id); LyricWriting.write(song) }
                if (by == null || state is LyricWriting.State.Failed) LinkRow(tr("Write Missing Lyrics")) { PlayerSheets.lyricWriting() }
            }
        }
    }
}

/** Who writes, whether they are asked every time, and what they have written. */
@Composable
fun WritingRows() {
    val writer = LyricWriting.writer; val reader = LyricWriting.reader
    Section(tr("AI Services"), tr("Songs nobody has the lyrics of can have them written by an AI, a second voice under the line it answers. It takes a key of your own from one of these; Gemini and Groq have a free tier. The song is sent to the service you choose, and what it costs is between you and them. Keys stay on this phone, encrypted.")) {
        for (kind in AiKeys.everyone) LinkRow(kind.title, tr(if (AiKeys.has(kind)) "Key Added" else "Add Key")) { Sheets.show(Detent.Large) { FormSheet(kind.title) { KeyRows(kind) } } }
    }
    if (writer != null) {
        Section(tr("Written By")) { for (kind in LyricWriting.writers) PickRow(kind.title, kind == writer) { LyricWriting.writer = kind } }
        Section(tr("Words Checked By"), tr("A second look puts misheard words right. Gemini listens to the song again for it, the others go by the text alone. What is still wrong you can correct under Lyrics Source.")) {
            for (kind in LyricWriting.readers) PickRow(kind.title, kind == reader) { LyricWriting.reader = kind }
            PickRow(tr("Nobody"), reader == null) { LyricWriting.reader = null }
        }
        Section(footer = tr("Off, there is a button where the lyrics would be. On, every song you play that nobody has lyrics for is sent, once.")) { ToggleRow(tr("Write Them without Asking"), LyricWriting.automatic) { LyricWriting.automatic = it } }
    }
    val songs = WrittenLyrics.all()
    if (songs.isNotEmpty()) Section(tr("Written Here")) { for (song in songs) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Cover(song.art, 40.dp, radius = 6.dp)
        Column(Modifier.weight(1f)) { Text(song.title, Type.body, lines = 1); Text(song.artist, Type.caption, colors.secondary, lines = 1) }
        Pressable({ WrittenLyrics.remove(song.id) }, Modifier.size(36.dp), label = tr("Delete")) { SymbolIcon("trash", 17.dp, tint = colors.red) }
    } }
}

/** The key for one service. */
@Composable
private fun KeyRows(kind: AiKind) {
    val scope = rememberCoroutineScope(); val focus = LocalFocusManager.current
    var key by remember { mutableStateOf(AiKeys.key(kind)) }
    var checking by remember { mutableStateOf(false) }
    // What the service said of the key: whether it is fine, and what is wrong with it.
    var answer by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Section {
            FieldRow(tr("API Key"), key, tr("Required"), true) { key = it; AiKeys.set(kind, it); answer = null }
            RowBase(tr("Check Key"), tint = colors.accent, enabled = AiKeys.has(kind) && !checking, onTap = {
                focus.clearFocus()
                val service = AiKeys.service(kind)
                if (service != null) { checking = true; scope.launch { val wrong = AiKeys.check(service); checking = false; if (AiKeys.key(kind) == service.key) answer = (wrong == null) to (wrong ?: tr("The key works.")) } }
            }) { if (checking) Spinner(18.dp) }
            ButtonRow(tr("Get a Key")) { Actions.open(kind.keyPage) }
        }
        answer?.let { (fine, text) -> Text(text, Type.footnote, if (fine) colors.green else colors.red, Modifier.padding(horizontal = 16.dp)) }
        Text(kind.about, Type.footnote, colors.secondary, Modifier.padding(horizontal = 16.dp))
    }
    if (AiKeys.has(kind)) Section { ButtonRow(tr("Remove Key"), colors.red) { key = ""; AiKeys.set(kind, ""); answer = null } }
}

@Composable
private fun Corrections(song: WrittenLyrics.Song) {
    val close = LocalCloseSheet.current; val lines = remember { mutableStateListOf<WrittenLyrics.Line>().apply { addAll(song.lines) } }
    Column(Modifier.fillMaxSize()) {
        SheetBar(tr("Correct the Words"), trailing = { RoundButton("checkmark", tr("Save"), { WrittenLyrics.keep(song.copy(lines = lines.filter { it.text.isNotBlank() }, at = System.currentTimeMillis())); close() }, enabled = lines.toList() != song.lines) })
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp)) {
            itemsIndexed(lines) { i, line ->
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Text("%d:%02d".format(line.start / 60_000, line.start / 1000 % 60), Type.caption.digits, colors.accent, Modifier.width(38.dp).tap { Player.seek(line.start / 1000.0) })
                    Field(line.text, { lines[i] = line.copy(text = it) }, tr("Words"), Modifier.weight(1f).background(colors.fill, rounded(10.dp)).padding(horizontal = 12.dp, vertical = 9.dp), lines = 4)
                    if (i > 0) Pressable({ val before = lines[i - 1]; lines[i - 1] = before.copy(text = before.text + " (" + line.text.trim(' ', '(', ')') + ")", end = maxOf(before.end, line.end)); lines.removeAt(i) }, Modifier.size(32.dp), label = tr("Second Voice")) { SymbolIcon("person.2", 17.dp, tint = colors.indigo) }
                    Pressable({ lines.removeAt(i) }, Modifier.size(30.dp), label = tr("Delete")) { SymbolIcon("minus.circle", 17.dp, tint = colors.red) }
                }
            }
            item { Text(tr("What stands in brackets is drawn as the second voice, under its line. A tap on the time plays the line."), Type.footnote, colors.secondary, Modifier.padding(top = 10.dp)) }
        }
    }
}

@Composable
private fun Step(symbol: String, label: String, enabled: Boolean, onTap: () -> Unit) = Pressable({ Haptics.play(Haptic.Tap); onTap() }, Modifier.size(44.dp).graphicsLayer { alpha = if (enabled) 1f else 0.35f }.background(colors.fill, CapsuleShape), enabled = enabled, label = label) { SymbolIcon(symbol, 17.dp) }

@Composable
private fun Big(text: String) = Text(text, Type.largeTitle.bold.digits.copy(fontSize = 44.sp, lineHeight = 52.sp), align = TextAlign.Center, lines = 1)

@Composable
private fun TimingSheet() {
    val close = LocalCloseSheet.current; val ms = LyricsTiming.ms
    Column(Modifier.fillMaxWidth().padding(bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        SheetBar(tr("Lyrics Timing"), leading = {}, trailing = { RoundButton("checkmark", tr("Done"), close) })
        Box(Modifier.height(10.dp)); Big("%+.2f s".format(ms / 1000f).replace("+0.00", "0.00"))
        Text(tr("Positive values show lyrics later"), Type.callout, colors.secondary, Modifier.padding(top = 4.dp, bottom = 24.dp))
        Row(Modifier.padding(horizontal = 28.dp), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
            Step("minus", tr("Earlier"), ms > LyricsTiming.MIN) { LyricsTiming.set(ms - LyricsTiming.STEP) }
            Slide(ms.toFloat(), LyricsTiming.MIN.toFloat()..LyricsTiming.MAX.toFloat(), Modifier.weight(1f), step = LyricsTiming.STEP.toFloat()) { LyricsTiming.set(it.toInt()) }
            Step("plus", tr("Later"), ms < LyricsTiming.MAX) { LyricsTiming.set(ms + LyricsTiming.STEP) }
        }
        if (ms != 0) Text(tr("Reset"), Type.body, colors.accent, Modifier.padding(top = 20.dp).tap { LyricsTiming.reset() })
        if (MovingCovers.clip != null && Build.VERSION.SDK_INT >= 31) Column(Modifier.padding(top = 20.dp).padding(horizontal = 12.dp)) {
            Prefs.epoch; val moves = Prefs.bool("canvas_backdrop_enabled", true); val blur = (Prefs.get("canvas_backdrop_blur") as? Number)?.toFloat() ?: 30f
            ToggleRow(tr("Animated Backdrop"), moves) { Prefs.put("canvas_backdrop_enabled", it) }
            if (moves) Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) { Text(tr("Blur"), Type.body); Slide(blur, 0f..60f, Modifier.weight(1f), step = 5f) { Prefs.put("canvas_backdrop_blur", it) } }
        }
        Text(if (Route.bluetooth) tr("Kept for %@ only.", Route.name) else tr("Set once for every song. Bluetooth headphones keep a correction of their own."), Type.caption, colors.tertiary, Modifier.padding(horizontal = 32.dp).padding(top = 24.dp), TextAlign.Center)
    }
}

@Composable
private fun LanguageSheet() {
    val close = LocalCloseSheet.current; var words by remember { mutableStateOf("") }; val now = Prefs.string("translation_language")
    fun choose(code: String) { Prefs.put("translation_language", code); close(); Translator.reset(); Translator.toggle(Translator.Mode.Translate) }
    val all = Translator.languages.filter { words.isBlank() || it.name.contains(words.trim(), true) || it.code.contains(words.trim(), true) || java.util.Locale.forLanguageTag(it.code).getDisplayName(java.util.Locale.ENGLISH).contains(words.trim(), true) }
    Column(Modifier.fillMaxSize()) {
        SheetBar(tr("Translate To"))
        SearchBox(words, tr("Search"), Modifier.padding(horizontal = 16.dp).padding(bottom = 10.dp)) { words = it }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)) {
            if (words.isBlank()) item { Section { PickRow(tr("Follow App Default"), now.isEmpty()) { choose("") } }; Box(Modifier.height(20.dp)) }
            items(all, key = { it.code }) { PickRow(it.name, it.code == now) { choose(it.code) } }
        }
    }
}

// ---- Sound -----------------------------------------------------------------

@Composable
private fun SpeedSheet() {
    val close = LocalCloseSheet.current; val speed = Player.speed; val pitch = Player.pitch
    fun speed(to: Double) = Player.changeSpeed(Math.round(to.coerceIn(0.5, 2.0) * 20) / 20.0)
    fun pitch(to: Float) = Player.changePitch(Math.round(to.coerceIn(-12f, 12f)).toFloat())
    Column(Modifier.fillMaxWidth().padding(bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        SheetBar(tr("Speed & Pitch"), leading = {}, trailing = { RoundButton("checkmark", tr("Done"), close) })
        Big("%.2fx".format(speed)); Text(tr("Speed"), Type.callout, colors.secondary, Modifier.padding(top = 4.dp, bottom = 14.dp))
        Row(Modifier.padding(horizontal = 28.dp), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) { Step("minus", tr("Slower"), speed > 0.5) { speed(speed - 0.05) }; Slide(speed.toFloat(), 0.5f..2f, Modifier.weight(1f), step = 0.05f) { speed(it.toDouble()) }; Step("plus", tr("Faster"), speed < 2) { speed(speed + 0.05) } }
        Box(Modifier.padding(horizontal = 28.dp, vertical = 22.dp).fillMaxWidth().height(0.5.dp).background(colors.separator))
        Big(if (pitch == 0f) "0 st" else "%+.0f st".format(pitch)); Text(tr("Pitch"), Type.callout, colors.secondary, Modifier.padding(top = 4.dp, bottom = 14.dp))
        Row(Modifier.padding(horizontal = 28.dp), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) { Step("minus", tr("Down one semitone"), pitch > -12) { pitch(pitch - 1) }; Slide(pitch, -12f..12f, Modifier.weight(1f), step = 1f) { pitch(it) }; Step("plus", tr("Up one semitone"), pitch < 12) { pitch(pitch + 1) } }
        if (speed != 1.0 || pitch != 0f) Text(tr("Reset"), Type.body, colors.accent, Modifier.padding(top = 18.dp).tap { speed(1.0); pitch(0f) })
        Text(tr("Speed changes tempo without pitch. Pitch transposes without tempo. Both apply immediately and persist across tracks."), Type.caption, colors.tertiary, Modifier.padding(horizontal = 32.dp).padding(top = 20.dp), TextAlign.Center)
    }
}

private enum class Stem(val word: String, val symbol: String) { Vocals("Vocals", "music.mic"), Drums("Drums", "metronome.fill"), Bass("Bass", "guitars.fill"), Other("Other", "pianokeys") }

@Composable
private fun KaraokeSheet() {
    val levels = remember { mutableStateListOf(*Stem.entries.map { Prefs.float("karaoke_level_${it.name.lowercase()}", if (it == Stem.Vocals) 0.2f else 1f) }.toTypedArray()) }
    val on = Player.karaoke; val installed = Models.status(Models.Model.Stems) == Models.Status.Installed
    fun apply(turned: Boolean = true) { Stem.entries.forEachIndexed { i, stem -> Prefs.put("karaoke_level_${stem.name.lowercase()}", levels[i]) }; Player.changeKaraoke(turned, levels[0], levels[1], levels[2], levels[3]) }
    LaunchedEffect(on) { while (on) { Player.pollKaraoke(); delay(700) } }
    val status = if (!on) tr("Takes the song apart as it plays") else when (Player.karaokeStatus?.status) { KaraokeStatus.PREPARING -> tr("Preparing…"); KaraokeStatus.SINGING -> tr("On"); KaraokeStatus.NOT_ON_THIS_OUTPUT -> tr("Not on this output"); KaraokeStatus.FAILED -> tr("Failed on this track"); else -> tr("Off") }
    FormSheet(tr("Karaoke")) {
        Section(footer = tr(if (installed) "Automix waits while Karaoke is on." else "Karaoke needs the file below first.")) { ToggleRow(tr("Karaoke"), on, status, enabled = installed || on) { apply(it) } }
        if (on) {
            Section { Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 18.dp)) { Stem.entries.forEachIndexed { i, stem -> Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Fader(tr(stem.word), stem.symbol, levels[i]) { levels[i] = it; apply() } } } } }
            Section { Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
                for ((name, mix) in listOf("Sing Along" to listOf(0.2f, 1f, 1f, 1f), "Instrumental" to listOf(0f, 1f, 1f, 1f), "Voice Only" to listOf(1f, 0f, 0f, 0f), "No Drums" to listOf(1f, 0f, 1f, 1f), "Everything" to listOf(1f, 1f, 1f, 1f)))
                    com.bitchord.app.ui.pages.Chip(tr(name), levels.toList() == mix) { mix.forEachIndexed { i, it -> levels[i] = it }; apply() }
            } }
        } else Section(tr("Sing"), tr("Lighter on the phone: lowers what is in the middle of the mix, which is mostly the voice.")) {
            var sing by remember { mutableFloatStateOf(Prefs.float("sing_level", 0f)) }
            SliderRow(tr("Turn the Voice Down"), sing, 0f..1f, if (sing < 0.001f) tr("Off") else "${(sing * 100).toInt()}%", 0.05f, onDone = { Prefs.put("sing_level", sing) }) { sing = it; Player.engine?.setSingLevel(it) }
        }
        if (!installed || !on) Section { ModelRow(Models.Model.Stems.title, Models.Model.Stems.detail, listOf(Models.Model.Stems)) }
    }
}

/** One voice of the song, as a column to pull up and down. */
@Composable
private fun Fader(title: String, symbol: String, level: Float, onChange: (Float) -> Unit) {
    var held by remember { mutableStateOf(false) }; var before by remember { mutableFloatStateOf(1f) }
    val change by androidx.compose.runtime.rememberUpdatedState(onChange); val now by androidx.compose.runtime.rememberUpdatedState(level)
    val shown by animateFloatAsState(level, if (held) Motion.easeOut(0.02) else Motion.spring(0.36, 0.8), label = "level"); val grown by animateFloatAsState(if (held) 1.04f else 1f, Motion.spring(0.3, 0.7), label = "held")
    val ink = colors.accent
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(58.dp, 150.dp).graphicsLayer { scaleX = grown; scaleY = grown }.clip(rounded(18.dp)).background(colors.fill).pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(); held = true; var at = now; var far = 0f
                drag(down.id) { far += it.positionChange().y; at = (at - it.positionChange().y / size.height).coerceIn(0f, 1f); it.consume(); if (kotlin.math.abs(far) > 6) change(at) }
                held = false
                if (kotlin.math.abs(far) <= 6 && down.position.y > size.height * 0.68f) { Haptics.play(Haptic.Tap); if (now > 0.005f) { before = now; change(0f) } else change(before) }
            }
        }, contentAlignment = Alignment.BottomCenter) {
            Canvas(Modifier.matchParentSize()) { drawRect(ink.copy(alpha = if (held) 1f else 0.85f), Offset(0f, size.height * (1 - shown)), Size(size.width, size.height * shown)) }
            Box(Modifier.height(46.dp), contentAlignment = Alignment.Center) { SymbolIcon(if (level < 0.005f) "speaker.slash.fill" else symbol, 19.dp, tint = if (level > 0.17f) Color.White else colors.secondary) }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) { Text(title, Type.footnote.semibold, lines = 1); Text("${Math.round(level * 100)}%", Type.caption2.digits, colors.secondary) }
    }
}

@Composable
private fun OutputSheet() {
    val close = LocalCloseSheet.current; val context = LocalContext.current
    DisposableEffect(Unit) { Cast.look(context); onDispose { Cast.stopLooking() } }
    LaunchedEffect(Cast.casting) { val was = Cast.casting; snapshotFlow { Cast.casting }.collect { if (it && !was) close() } }
    FormSheet(tr("Play On")) {
        Section {
            for (device in Route.outputs.distinctBy { it.productName.toString() + it.type }) {
                val phone = device.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER; val name = if (phone) tr("Phone Speaker") else device.productName.toString()
                val here = Cast.device == null && if (phone) Route.speaker else name == Route.name
                PickRow(name, here) { if (Cast.device != null) Cast.disconnect(true) else if (!here) system(); close() }
            }
        }
        val listed = Cast.device?.takeIf { used -> Cast.devices.none { it.id == used.id } }.let { listOfNotNull(it) + Cast.devices }
        Section("Chromecast and Google Cast".let { tr(it) }, Cast.error ?: if (listed.isEmpty()) tr("Devices need to be on the same Wi‑Fi network.") else null) {
            for (device in listed) {
                val chosen = device.id == Cast.device?.id
                Row(Modifier.fillMaxWidth().tap { if (!chosen) Cast.connect(device) }.padding(horizontal = 16.dp, vertical = 9.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    val used = chosen && Cast.casting
                    Box(Modifier.size(34.dp).background(if (used) colors.accent else colors.label.copy(alpha = 0.1f), CapsuleShape), contentAlignment = Alignment.Center) { SymbolIcon("tv.and.hifispeaker.fill", 15.dp, tint = if (used) Color.White else colors.label) }
                    Column(Modifier.weight(1f)) { Text(device.name, Type.body, lines = 1); if (device.model.isNotEmpty()) Text(device.model, Type.caption, colors.secondary, lines = 1) }
                    if (chosen && Cast.connecting) Spinner(18.dp) else if (used) SymbolIcon("checkmark", 16.dp, tint = colors.accent)
                }
            }
            if (listed.isEmpty()) Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Spinner(18.dp); Text(tr("Looking for devices…"), Type.body, colors.secondary) }
        }
        Section(footer = tr("Android moves the sound between headphones, speakers and other devices for every app at once.")) { LinkRow(tr("Choose in Android")) { system() }; LinkRow(tr("Bluetooth Settings")) { runCatching { App.instance.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } } }
    }
}

/** The system's own picker of outputs; where there is none, its sound settings. */
private fun system() {
    val tries = listOf({ if (android.os.Build.VERSION.SDK_INT >= 34) check(android.media.MediaRouter2.getInstance(App.instance).showSystemOutputSwitcher()) else error("older") }, { App.instance.startActivity(Intent("com.android.settings.panel.action.MEDIA_OUTPUT").putExtra("com.android.settings.panel.extra.PACKAGE_NAME", App.instance.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }, { App.instance.startActivity(Intent(Settings.ACTION_SOUND_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) })
    tries.firstOrNull { runCatching(it).isSuccess }
}

@Composable
private fun PipelineSheet() {
    val stats by produceState<NerdStatsRec?>(null) { while (true) { value = runCatching { Player.engine?.nerdStats() }.getOrNull(); delay(1_000) } }
    val out by produceState<com.bitchord.nativecore.OutputDeviceRec?>(null) { while (true) { value = runCatching { Player.engine?.outputDevice() }.getOrNull(); delay(3_000) } }
    val song = Player.current; val origin = song?.let { Player.origins[it.id] }; val nothing = "—"
    @Composable fun line(name: String, value: String?) = Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), Arrangement.spacedBy(14.dp)) { Text(name, Type.subheadline, Color.White.copy(alpha = 0.55f)); Text(value?.ifEmpty { null } ?: nothing, Type.subheadline, Color.White.copy(alpha = 0.92f), Modifier.weight(1f), TextAlign.End) }
    @Composable fun stage(symbol: String, title: String, on: Boolean = true, last: Boolean = false, rows: @Composable () -> Unit) = Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min), Arrangement.spacedBy(12.dp)) {
        val ink = colors.accent
        Column(Modifier.width(40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(34.dp).background(if (on) ink.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.08f), CapsuleShape), contentAlignment = Alignment.Center) { SymbolIcon(symbol, 16.dp, tint = if (on) ink else Color.White.copy(alpha = 0.35f)) }
            if (!last) Box(Modifier.weight(1f).width(1.5.dp).background(if (on) ink.copy(alpha = 0.3f) else Color.White.copy(alpha = 0.1f)))
        }
        Column(Modifier.weight(1f).padding(bottom = 20.dp)) { Row(Modifier.fillMaxWidth().height(34.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { Text(title, Type.headline, Color.White.copy(alpha = if (on) 1f else 0.4f)); if (!on) Text(tr("Bypassed"), Type.caption2.semibold, Color.White.copy(alpha = 0.4f), Modifier.background(Color.White.copy(alpha = 0.08f), CapsuleShape).padding(horizontal = 8.dp, vertical = 3.dp)) }; rows() }
    }
    FormSheet(tr("Audio Pipeline")) {
        Text(tr("Live signal path, decoder to output"), Type.caption, Color.White.copy(alpha = 0.45f))
        Column {
            val now = stats
            stage("doc.text", tr("Source")) { line(tr("Source"), origin?.origin?.let { tr(when (it.name) { "Local" -> "On this phone"; "Cache" -> "Kept from before"; "YouTube" -> "YouTube Music"; "Substitute" -> "Another source"; else -> "Other" }) }); line(tr("Stated Quality"), origin?.let { if (it.lossless) tr("Lossless") else if (it.kbps > 0) "${it.kbps} kbps" else null }); line(tr("Measured Stream"), now?.kbps?.toInt()?.takeIf { it > 0 }?.let { "$it kbps" }) }
            stage("waveform", tr("Decoder")) { line(tr("Format"), now?.codec); line(tr("Sample Rate"), now?.sampleRate?.toInt()?.takeIf { it > 0 }?.let { "$it Hz" }); line(tr("Bit Depth"), now?.bitDepth?.toInt()?.takeIf { it > 0 }?.let { "$it bit" }); line(tr("Channels"), now?.channels?.toInt()?.takeIf { it > 0 }?.toString()) }
            val stages = now?.activeStages.orEmpty()
            stage("slider.horizontal.3", tr("DSP / Processing"), stages.isNotEmpty()) { if (stages.isEmpty()) line(tr("Status"), tr("Nothing changes the sound")) else for (one in stages) line(tr(one), tr("On")); now?.loudnessGainDb?.let { line(tr("Loudness"), "%+.1f dB".format(it)) } }
            stage(Route.symbol, tr("Output Route")) { line(tr("Device"), Route.name); line(tr("Sample Rate"), out?.sampleRate?.toInt()?.takeIf { it > 0 }?.let { "$it Hz" }) }
            stage("shuffle", tr("Automix"), Player.automix, last = true) { line(tr("Next Transition"), Player.plan?.let { tr(styleName(it.style.name)) }); line(tr("Why"), Player.planReason) }
        }
        Text(tr("Values are read from the engine as it runs. “—” is a figure the system does not report, not one this app chose to hide."), Type.caption, Color.White.copy(alpha = 0.4f))
    }
}
private fun styleName(name: String) = when (name) { "GAPLESS" -> "Gapless"; "EQUAL_POWER" -> "Crossfade"; else -> name.lowercase().split('_').joinToString(" ") { it.replaceFirstChar(Char::uppercase) } }

// ---- AutoMix ---------------------------------------------------------------

/** The next mix: who goes, who comes, and how loud each is on the way. */
@Composable
private fun MixSheet() {
    val close = LocalCloseSheet.current; val plan = Player.plan; val now = Player.current; val next = Player.queue.getOrNull(Player.playingIndex + 1)
    var progress by remember { mutableFloatStateOf(0f) }; var live by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { while (true) { val state = Player.mixState(); live = state != null; progress = state?.progress?.toFloat() ?: plan?.let { val length = it.transitionEndSeconds - it.fadeSeconds; ((Player.now() - length) / it.fadeSeconds.coerceAtLeast(0.1)).toFloat() }?.coerceIn(0f, 1f) ?: 0f; androidx.compose.runtime.withFrameMillis { }; delay(30) } }
    @Composable fun deck(song: QueueEntry?, end: String) = Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Cover(song?.thumbnailUrl, 52.dp, radius = 9.dp); Column(Modifier.weight(1f)) { Text(song?.title ?: "—", Type.headline, Color.White, lines = 1); Text(song?.artist.orEmpty(), Type.subheadline, Color.White.copy(alpha = 0.6f), lines = 1) }; Text(end, Type.subheadline.digits, Color.White.copy(alpha = 0.6f)) }
    fun clock(seconds: Double) = "%d:%02d".format(seconds.toInt() / 60, seconds.toInt() % 60)
    Column(Modifier.fillMaxWidth().padding(bottom = 26.dp), Arrangement.spacedBy(16.dp)) {
        SheetBar(tr("Automix"), leading = {}, trailing = { RoundButton("checkmark", tr("Done"), close) })
        if (plan == null || next == null) { EmptyState("shuffle", tr("No Automix transition coming up"), tr("The next mix is planned a little before the song ends.")); return@Column }
        deck(now, clock(plan.transitionEndSeconds - plan.fadeSeconds))
        val out = Color(0xFF7B8CFF); val come = colors.accent
        Canvas(Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(120.dp).clip(rounded(16.dp)).background(Color.White.copy(alpha = 0.06f))) {
            val from = size.width * 0.2f; val to = size.width * 0.8f; val top = size.height * 0.18f; val low = size.height * 0.88f
            val hold = (plan.outgoingHoldSeconds / plan.fadeSeconds.coerceAtLeast(0.1)).toFloat().coerceIn(0f, 0.9f); val up = (plan.incomingUpSeconds / plan.fadeSeconds.coerceAtLeast(0.1)).toFloat().let { if (it <= 0f) 1f else it.coerceIn(0.1f, 1f) }
            fun x(t: Float) = from + (to - from) * t
            fun curve(rising: Boolean) = Path().apply { moveTo(if (rising) x(0f) else 0f, if (rising) low else top); for (i in 0..40) { val t = i / 40f; val v = if (rising) kotlin.math.sin((t / up).coerceIn(0f, 1f) * Math.PI / 2) else kotlin.math.cos(((t - hold) / (1 - hold)).coerceIn(0f, 1f) * Math.PI / 2); lineTo(x(t), low + (top - low) * v.toFloat()) }; if (rising) lineTo(size.width, top) }
            for ((ink, rising) in listOf(out to false, come to true)) { val line = curve(rising); val area = Path().apply { addPath(line); if (rising) { lineTo(size.width, low); lineTo(x(0f), low) } else { lineTo(x(1f), low); lineTo(0f, low) }; close() }; drawPath(area, Brush.verticalGradient(listOf(ink.copy(alpha = 0.34f), ink.copy(alpha = 0.03f)))); drawPath(line, ink, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round)) }
            val at = x(progress); drawLine(Color.White.copy(alpha = if (live) 1f else 0.5f), Offset(at, 6.dp.toPx()), Offset(at, size.height - 6.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
        }
        deck(next, clock(plan.cueSeconds))
        Text(listOfNotNull(tr(styleName(plan.style.name)), tr("%@ s", plan.fadeSeconds.toInt()), Player.planReason).joinToString(" · "), Type.footnote, Color.White.copy(alpha = 0.55f), Modifier.fillMaxWidth().padding(horizontal = 24.dp), TextAlign.Center)
    }
}

// ---- Sharing lyrics --------------------------------------------------------

@Composable
private fun ShareSheet(rows: List<LyricRow>) {
    val song = Player.current ?: return; val layer = rememberGraphicsLayer(); val scope = rememberCoroutineScope(); val back = Backdrops.ready(song); val tint = Backdrops.tint(back, true)
    val size = rows.sumOf { it.lead.text.length }.let { if (it < 80) 24 else if (it < 160) 21 else 18 }
    val wash = tint?.wash ?: Color(0xFF202024); val accent = tint?.accent ?: colors.accent
    fun send() = scope.launch {
        val picture = layer.toImageBitmap().asAndroidBitmap().let { if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it }
        val file = File(App.instance.cacheDir, "shared").apply { mkdirs() }.resolve("lyrics.png"); file.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val uri = FileProvider.getUriForFile(App.instance, "${App.instance.packageName}.files", file)
        App.instance.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        SheetBar(tr("Share Lyrics"))
        Box(Modifier.weight(1f).padding(horizontal = 28.dp), contentAlignment = Alignment.Center) {
            Column(Modifier.clip(rounded(26.dp)).drawWithContent { layer.record { this@drawWithContent.drawContent() }; drawLayer(layer) }.background(wash).background(Brush.linearGradient(listOf(accent.copy(alpha = 0.38f), wash, Color.Black.copy(alpha = 0.86f)))).fillMaxWidth().padding(22.dp), Arrangement.spacedBy(18.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) { Cover(song.thumbnailUrl, 48.dp, radius = 9.dp); Column { Text(song.title, Type.headline, Color.White, lines = 1); Text(song.artist, Type.subheadline, Color.White.copy(alpha = 0.7f), lines = 1) } }
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) { rows.forEachIndexed { i, row ->
                    if (i > 0 && row.id - rows[i - 1].id > 1) Text("(…)", Type.title3.semibold, Color.White.copy(alpha = 0.4f))
                    Column { Text(row.lead.text, Type.title2.bold.copy(fontSize = size.sp, lineHeight = (size * 1.22f).sp), Color.White); row.backing?.let { Text(it.text, Type.body.medium.copy(fontSize = (size * 0.68f).sp), Color.White.copy(alpha = 0.72f)) } }
                } }
                Text("BitChord Enhanced", Type.caption.semibold, Color.White.copy(alpha = 0.55f))
            }
        }
        CapsuleButton(tr("Share"), Modifier.padding(24.dp).fillMaxWidth(), "square.and.arrow.up") { send() }
    }
}
