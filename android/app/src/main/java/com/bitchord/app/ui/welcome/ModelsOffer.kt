package com.bitchord.app.ui.welcome

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.bitchord.app.data.Prefs
import com.bitchord.app.player.LyricWriting
import com.bitchord.app.player.Models
import com.bitchord.app.player.WordTiming
import com.bitchord.app.ui.kit.AutomixGlyph
import com.bitchord.app.ui.kit.CapsuleButton
import com.bitchord.app.ui.kit.Detent
import com.bitchord.app.ui.kit.LocalCloseSheet
import com.bitchord.app.ui.kit.Motion
import com.bitchord.app.ui.kit.Pressable
import com.bitchord.app.ui.kit.Sheets
import com.bitchord.app.ui.kit.SymbolIcon
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Toggle
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.colors
import com.bitchord.app.ui.kit.rounded
import com.bitchord.app.ui.kit.semibold
import com.bitchord.app.ui.kit.systemBottom
import com.bitchord.app.ui.kit.tr
import com.bitchord.app.ui.player.PlayerSheets
import com.bitchord.app.ui.settings.sizeOf

/**
 * The offer to download what Automix listens with, once the welcome is over: one decision and one
 * download. What can be had without a download, a key for the missing lyrics, is said there too.
 */
object ModelsOffer {
    private const val DECLINED = "automix_models_prompt_dismissed_v2"
    private var asked = false

    fun ifNeeded() {
        if (asked || Models.installed(Models.Model.Vocals) || Prefs.bool(DECLINED)) return
        asked = true
        show()
    }
    fun show() = Sheets.show(Detent.Large) { Offer { Prefs.put(DECLINED, true) } }
}

@Composable
private fun Offer(onDecline: () -> Unit) {
    val close = LocalCloseSheet.current
    var words by remember { mutableStateOf(false) }
    val models = listOf(Models.Model.Vocals) + if (WordTiming.wanted || words) listOf(Models.Model.Lyrics) else emptyList()
    val states = models.associateWith(Models::status)
    val ready = states.values.all { it == Models.Status.Installed }
    val coming = states.values.any { it is Models.Status.Downloading }
    val failed = states.values.firstNotNullOfOrNull { it as? Models.Status.Failed }
    val bytes = models.sumOf { it.bytes }
    val done = states.entries.sumOf { (model, state) -> when (state) { Models.Status.Installed -> model.bytes.toDouble(); is Models.Status.Downloading -> model.bytes * state.fraction.toDouble(); else -> 0.0 } }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 28.dp).padding(top = 40.dp, bottom = 24.dp).animateContentSize(Motion.smooth(0.3)), Arrangement.spacedBy(20.dp), Alignment.CenterHorizontally) {
            Box(Modifier.height(60.dp), contentAlignment = Alignment.Center) { if (ready) SymbolIcon("checkmark.circle.fill", 50.dp, tint = colors.accent) else AutomixGlyph(54.dp, colors.accent) }
            Text(tr(if (ready) "Automix Is Ready" else "Automix Transitions"), Type.title, align = TextAlign.Center, modifier = Modifier.padding(bottom = 8.dp))
            Point("music.mic", tr("Vocal Detection"), tr("Keeps two singers from overlapping."))
            if (Models.Model.Lyrics in models && !words) Point("quote.bubble", tr("Word Timing"), tr("Lights each word as it is sung."))
            Point("lock", tr("Private"), tr("Your music is analyzed on this device and never leaves it."))
            if (words || !WordTiming.wanted && !Models.installed(Models.Model.Lyrics) && !coming && !ready) Card {
                Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                    Text(tr("Word Timing") + "  " + sizeOf(Models.Model.Lyrics.bytes), Type.headline)
                    Text(tr("Lights each word as it is sung. Works the device harder."), Type.subheadline, colors.secondary)
                }
                Toggle(words, !coming) { words = it }
            }
            // Nothing to download: a key does it, now or later in Settings.
            Pressable({ PlayerSheets.lyricWriting() }, Modifier.fillMaxWidth()) {
                Card {
                    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                        Text(tr("Missing Lyrics"), Type.headline)
                        Text(tr("Songs nobody has the lyrics of can have them written by Gemini, Groq or ChatGPT, with a key of your own. Only those songs are sent, and only when you ask. Also in Settings, under Lyrics."), Type.subheadline, colors.secondary)
                        Text(tr(if (LyricWriting.ready) "Key Added" else "Add Key"), Type.subheadline.semibold, colors.accent, Modifier.padding(top = 4.dp))
                    }
                    SymbolIcon("chevron.forward", 13.dp, tint = colors.tertiary)
                }
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 28.dp).padding(top = 12.dp, bottom = 12.dp + systemBottom()), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
            if (coming) Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(colors.fill)) { Box(Modifier.fillMaxWidth((done / bytes).toFloat().coerceIn(0f, 1f)).height(4.dp).background(colors.accent)) }
            if (!ready) Text(failed?.reason ?: if (coming) tr("%@ of %@", sizeOf(done.toLong()), sizeOf(bytes)) else tr("One download of %@", sizeOf(bytes)), Type.footnote, if (failed != null) colors.red else colors.secondary, align = TextAlign.Center)
            CapsuleButton(tr(when { ready -> "Done"; coming -> "Continue in Background"; failed != null -> "Try Again"; else -> "Download" }), Modifier.fillMaxWidth()) {
                if (ready || coming) close() else { if (words) WordTiming.wanted = true; Models.download(*models.toTypedArray()) }
            }
            if (!ready) Pressable({ if (coming) Models.cancel(*models.toTypedArray()) else { onDecline(); close() } }, Modifier.height(44.dp)) {
                Box(Modifier.height(44.dp).padding(horizontal = 20.dp), contentAlignment = Alignment.Center) { Text(tr(if (coming) "Cancel" else "Not Now"), Type.body, colors.accent) }
            }
        }
    }
}

@Composable
private fun Card(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth().background(colors.fill, rounded(14.dp)).padding(14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically, content)

@Composable
private fun Point(symbol: String, title: String, detail: String) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
    Box(Modifier.width(34.dp), contentAlignment = Alignment.TopCenter) { SymbolIcon(symbol, 22.dp, tint = colors.accent) }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { Text(title, Type.headline); Text(detail, Type.body, colors.secondary) }
}
