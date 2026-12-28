package com.bitchord.app.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bitchord.app.data.Files
import com.bitchord.app.data.Haptic
import com.bitchord.app.data.Haptics
import com.bitchord.app.data.Prefs
import com.bitchord.app.ui.kit.Alerts
import com.bitchord.app.ui.kit.CapsuleShape
import com.bitchord.app.ui.kit.Cover
import com.bitchord.app.ui.kit.Metrics
import com.bitchord.app.ui.kit.PlayingBars
import com.bitchord.app.ui.kit.RoundButton
import com.bitchord.app.ui.kit.Sheets
import com.bitchord.app.ui.kit.SymbolIcon
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Toggle
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.colors
import com.bitchord.app.ui.kit.held
import com.bitchord.app.ui.kit.rounded
import com.bitchord.app.ui.kit.semibold
import com.bitchord.app.ui.kit.tr
import com.bitchord.app.ui.root.Actions
import com.bitchord.app.ui.settings.FormSheet
import com.bitchord.app.ui.settings.Movable
import com.bitchord.app.ui.settings.Section
import com.bitchord.app.ui.settings.ToggleRow
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.ShelfItem
import kotlinx.serialization.Serializable

/** Which parts Home has, and in what order; the listener may change both. */
object HomeOrder {
    @Serializable data class Part(val key: String, val title: String, val visible: Boolean = true)
    @Serializable private data class Layout(val sections: List<Part> = emptyList())
    const val PICKS = "top_picks"; const val MOODS = "find_your_mood"
    private val place get() = "home_layout:" + Prefs.string("app_language").ifEmpty { java.util.Locale.getDefault().toLanguageTag() }
    private var saved by mutableStateOf(runCatching { Files.json.decodeFromString(Layout.serializer(), Prefs.string(place)) }.getOrDefault(Layout()))
    val isDefault get() = saved.sections.isEmpty()
    var speedDial: Boolean 
        get() { Prefs.epoch; return Prefs.bool("home_speed_dial") }
        set(value) = Prefs.put("home_speed_dial", value)

    fun key(title: String): String = title.trim().lowercase().let { if (it == "recents" || it == "recently played") "recents" else "shelf:$it" }
    fun keep(parts: List<Part>) { saved = Layout(parts); Prefs.put(place, Files.json.encodeToString(Layout.serializer(), saved)) }
    fun reset() { saved = Layout(); Prefs.remove(place) }

    /** Everything there could be, in the order Home gives it by itself. */
    fun natural(shelves: List<HomeShelf>, picks: Boolean, local: List<HomeShelf>): List<Part> {
        val out = ArrayList<Part>(); if (picks) out += Part(PICKS, "Top Picks for You")
        fun mine(at: Int) = local.getOrNull(at)?.let { out += Part("local:$at", it.title) }
        val repeat = local.indexOfFirst { it.title == tr("On Repeat") }; val back = local.indexOfFirst { it.title == tr("Jump Back In") }; val more = local.indices.firstOrNull { it != repeat && it != back } ?: -1
        mine(repeat)
        shelves.forEachIndexed { i, shelf -> if (i == 1) mine(back); if (i == 3) mine(more); out += Part(key(shelf.title), shelf.title); if (i == 0) out += Part(MOODS, "Find Your Mood") }
        if (shelves.size < 2) mine(back); if (shelves.size < 4) mine(more)
        return out.distinctBy { it.key }
    }
    fun editable(natural: List<Part>): List<Part> { if (isDefault) return natural; val known = natural.associateBy { it.key }; val first = saved.sections.map { kept -> known[kept.key]?.copy(visible = kept.visible) ?: kept }.distinctBy { it.key }; return first + natural.filter { new -> first.none { it.key == new.key } } }
    fun shown(natural: List<Part>): List<Part> { val there = natural.mapTo(HashSet()) { it.key }; return editable(natural).filter { it.visible && it.key in there } }

    private val dials = setOf("speed dial", "listen again", "panggilan cepat", "quay số nhanh", "スピードダイヤル", "스피드 다이얼", "nghe lại", "もう一度聴く", "dengarkan lagi", "putar ulang", "다시 듣기")
    fun isDial(shelf: HomeShelf) = shelf.title.trim().lowercase() in dials

    fun edit(natural: () -> List<Part>) = Sheets.show {
        val parts = editable(natural())
        FormSheet(tr("Customize Home"), leading = { RoundButton("arrow.uturn.backward", tr("Reset"), { Alerts.confirm(tr("Reset to Default"), tr("Every section comes back, in its original order."), tr("Reset")) { reset() } }, enabled = !isDefault) }) {
            Section(footer = tr("Choose what appears on Home, and drag to change the order.")) {
                Movable(parts, { it.key }, { when (it.key) { PICKS -> "sparkles"; MOODS -> "face.smiling"; "recents" -> "clock"; else -> "square.stack" } }, { tr(it.title) }, end = { part -> Toggle(part.visible) { on -> keep(parts.map { if (it.key == part.key) it.copy(visible = on) else it }) } }) { keep(it) }
            }
            Section(footer = tr("Show YouTube's Listen again shelf as a grid on Home.")) { ToggleRow(tr("Speed Dial"), speedDial) { speedDial = it } }
        }
    }
}

/** Small covers in three rows, for what is played over and over. */
@Composable
fun SpeedDial(shelf: HomeShelf) = Column(verticalArrangement = Arrangement.spacedBy(Metrics.headingSpacing)) {
    Heading("Speed Dial", Modifier.padding(horizontal = 24.dp))
    BoxWithConstraints { val side = minOf((maxWidth - 24.dp - 8.dp * 3.35f) / 3.35f, 132.dp); Sideways(spacing = 8.dp) { items(shelf.items.chunked(3)) { column -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { for (item in column) Dial(item, side) } } } }
}

@Composable
private fun Dial(item: ShelfItem, side: Dp) = Box(Modifier.size(side).clip(rounded(10.dp)).held({ Actions.card(item) }) { Haptics.play(Haptic.Tap); open(item, true, tr("Speed Dial")) }) {
    Cover(item.thumbnailUrl, side)
    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.45f).background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.6f)))))
    Text(item.title, Type.caption.semibold, Color.White, Modifier.align(Alignment.BottomStart).padding(horizontal = 7.dp, vertical = 5.dp), lines = 1)
    playingOf(item.videoId)?.let { Box(Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.52f), CapsuleShape).padding(6.dp)) { PlayingBars(Color.White, it) } }
}
