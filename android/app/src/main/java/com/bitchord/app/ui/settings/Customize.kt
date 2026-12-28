package com.bitchord.app.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.bitchord.app.data.ButtonStyle
import com.bitchord.app.data.FeatureGroup
import com.bitchord.app.data.FeaturePlace
import com.bitchord.app.data.Haptic
import com.bitchord.app.data.Haptics
import com.bitchord.app.data.Likes
import com.bitchord.app.data.Look
import com.bitchord.app.data.PlayerFeature
import com.bitchord.app.data.PlayerSwitch
import com.bitchord.app.player.Player
import com.bitchord.app.ui.kit.AutomixGlyph
import com.bitchord.app.ui.kit.CapsuleShape
import com.bitchord.app.ui.kit.CoverFill
import com.bitchord.app.ui.kit.Glyph
import com.bitchord.app.ui.kit.Motion
import com.bitchord.app.ui.kit.Segments
import com.bitchord.app.ui.kit.SymbolIcon
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.bold
import com.bitchord.app.ui.kit.colors
import com.bitchord.app.ui.kit.digits
import com.bitchord.app.ui.kit.rounded
import com.bitchord.app.ui.kit.semibold
import com.bitchord.app.ui.kit.tap
import com.bitchord.app.ui.kit.tr
import com.bitchord.app.ui.player.Backdrops
import com.bitchord.app.ui.player.PlayerTool
import com.bitchord.app.ui.player.QualityBadge
import com.bitchord.app.ui.player.QualityMark
import com.bitchord.app.ui.player.ToolBar
import com.bitchord.app.ui.player.toolBarWidth
import com.bitchord.app.ui.root.Navigation
import kotlin.math.roundToInt

private val FeaturePlace.symbol get() = when (this) { FeaturePlace.Player -> "iphone"; FeaturePlace.Menu -> "ellipsis"; FeaturePlace.Off -> "eye.slash" }
private val dusk = Brush.linearGradient(listOf(Color(0xFF6B3380), Color(0xFF24336B)))

/** Every button of the player: where it stands, how it looks, and a small player that shows it. */
@Composable
fun CustomizePage() = SettingsForm(tr("Customize")) {
    Preview()
    Section(tr("Start From"), tr("Sets everything on this page at once.")) { Presets() }
    Section(tr("Button Style")) { Styles() }
    for (group in listOf(FeatureGroup.Lyrics, FeatureGroup.Sound, FeatureGroup.More, FeatureGroup.Song)) Section(group.title) { for (feature in PlayerFeature.entries.filter { it.group == group && it !in absent }) PlaceRow(feature) }
    Section(footer = tr("Drag the player’s buttons and the menu’s rows into the order you like.")) { LinkRow(tr("Change the Order")) { Navigation.settingsStack.push { OrderPage() } } }
    @Composable fun switch(item: PlayerSwitch, title: String, detail: String? = null) = ToggleRow(tr(title), Look.on(item), detail?.let { tr(it) }) { Look.set(item, it) }
    Section(tr("Tabs")) { switch(PlayerSwitch.ExploreTab, "Explore"); switch(PlayerSwitch.RadioTab, "Radio") }
    Section(tr("Behavior")) {
        switch(PlayerSwitch.ControlsStay, "Keep the Controls beside the Lyrics", "Off, the lyrics take the whole screen after a few seconds")
        switch(PlayerSwitch.PhoneVolume, "Slider Moves the Phone’s Volume", "Off, BitChord keeps a volume of its own")
        switch(PlayerSwitch.DragAnywhere, "Drag Anywhere on the Song Bar", "Off, the song jumps to where you touch")
        switch(PlayerSwitch.ReturnsToPlayer, "Come Back to the Player", "When a song plays and you return to BitChord")
        switch(PlayerSwitch.SongsFirst, "Songs above Suggestions", "While you type a search")
        switch(PlayerSwitch.Cascade, "Lines Follow One by One", "How the lyrics move to the next line")
        switch(PlayerSwitch.DotsAhead, "Show Breaks Ahead", "Three dots among the coming lines")
        switch(PlayerSwitch.FreeJoins, "Mix Wherever It Fits Best", "Off, always the end of one song into the start of the next")
    }
    if (Look.place(PlayerFeature.ListenTogether) != FeaturePlace.Off) Section { LinkRow(tr("Listen Together")) { PartyScreen.open() } }
    Section(tr("From the Original")) {
        switch(PlayerSwitch.SpeedsUp, "Speed Songs Up to Match", "Automix may play the next song slightly faster")
        switch(PlayerSwitch.QueueModes, "Shuffle and Repeat below the Queue")
        switch(PlayerSwitch.QueueMarks, "All Marks on Up Next", "Also for AutoPlay and Automix")
        switch(PlayerSwitch.OutputName, "Name of the Speaker", "Under the player’s buttons")
        switch(PlayerSwitch.LyricsCredit, "Lyrics Credit and Timing", "Whose lyrics they are and how they were timed")
        switch(PlayerSwitch.MiniProgress, "Progress on the Mini Player")
        switch(PlayerSwitch.OriginalKeys, "Original Playback Keys")
    }
}
/** What Android's version does not have. */
private val absent = setOf(PlayerFeature.MusicVideo)

@Composable
private fun PlaceRow(feature: PlayerFeature) {
    val place = Look.place(feature)
    val ink by animateColorAsState(if (place == FeaturePlace.Off) colors.tertiary else colors.accent, Motion.easeOut(0.2), label = "ink")
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 9.dp, bottom = 9.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Box(Modifier.width(26.dp), contentAlignment = Alignment.Center) { if (feature == PlayerFeature.Automix) AutomixGlyph(18.dp, ink) else SymbolIcon(feature.symbol, 17.dp, tint = ink) }
        Column(Modifier.weight(1f)) { Text(feature.title, Type.body, lines = 2); feature.detail?.let { Text(it, Type.footnote, colors.secondary) } }
        Places(feature.places, place) { Look.put(feature, it) }
    }
}

/** Player, menu or off, as three small pictures with a pill behind the chosen one. */
@Composable
private fun Places(all: List<FeaturePlace>, chosen: FeaturePlace, onChoose: (FeaturePlace) -> Unit) = Box(Modifier.size(40.dp * all.size + 4.dp, 34.dp).background(colors.fill, CapsuleShape).padding(2.dp)) {
    val at by animateDpAsState(40.dp * all.indexOf(chosen).coerceAtLeast(0), Motion.spring(0.32, 0.82), label = "place")
    Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(at.roundToPx(), 0) }.size(40.dp, 30.dp).shadow(2.dp, CapsuleShape).background(if (colors.dark) Color(0xFF636366) else Color.White, CapsuleShape))
    Row { for (place in all) Box(Modifier.size(40.dp, 30.dp).tap(label = place.title) { if (place != chosen) { Haptics.play(Haptic.Select); onChoose(place) } }, contentAlignment = Alignment.Center) { SymbolIcon(place.symbol, 15.dp, tint = if (place == chosen) colors.label else colors.secondary) } }
}

private fun previewTools() = Look.barFeatures.filter { it !in absent }.map { PlayerTool(it.key, it.symbol, it.title, null, false, true, null, null) {} }

@Composable
private fun Foot(modifier: Modifier = Modifier) {
    val tools = previewTools()
    Row(modifier.fillMaxWidth().padding(horizontal = if (tools.isEmpty()) 56.dp else 16.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Glyph("bch-lyrics", 23.dp, tint = Color.White) }
        if (tools.isNotEmpty()) { val room = 393.dp - 32.dp - 104.dp; val wide = toolBarWidth(tools.size, Look.style); val scale = (room / wide).coerceAtMost(1f); Box(Modifier.width(wide * scale), contentAlignment = Alignment.Center) { Box(Modifier.requiredWidth(wide).graphicsLayer { scaleX = scale; scaleY = scale }) { ToolBar(tools, Look.style) } } }
        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Glyph("bch-queue", 23.dp, tint = Color.White) }
    }
}

@Composable
private fun Styles() = Column(Modifier.padding(12.dp), Arrangement.spacedBy(12.dp)) {
    val styled = previewTools().isNotEmpty() || Look.place(PlayerFeature.Quality) == FeaturePlace.Player || Look.place(PlayerFeature.PlayingFrom) == FeaturePlace.Player
    Column(Modifier.fillMaxWidth().clip(rounded(16.dp)).background(dusk).padding(vertical = 22.dp).animateContentSize(Motion.smooth(0.3)), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) { if (Look.place(PlayerFeature.Quality) == FeaturePlace.Player) QualityMark(QualityBadge(tr("Lossless"), "waveform", true), Look.style); Foot() }
    if (styled) Segments(ButtonStyle.entries.map { it to it.title }, Look.style) { Look.use(it) } else Text(tr("Your player has only Lyrics and Up Next. Put a button on it below, and choose here how it looks."), Type.footnote, colors.secondary, Modifier.padding(horizontal = 4.dp))
}

/** The player as it is now, at half its size. */
@Composable
private fun Preview() = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
    val song = Player.current; var back by remember { mutableStateOf(Backdrops.ready(song)) }; LaunchedEffect(song?.id) { song?.let { back = Backdrops.of(it) } }
    Box(Modifier.size(196.5.dp, 400.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.requiredSize(393.dp, 800.dp).graphicsLayer { scaleX = 0.5f; scaleY = 0.5f }.shadow(30.dp, rounded(54.dp)).clip(rounded(54.dp)).background(Brush.verticalGradient(back?.blobs?.take(3)?.takeIf { it.size > 1 } ?: listOf(Color(0xFF6B3380), Color(0xFF1A1A3D)))).border(3.dp, Color.White.copy(alpha = 0.16f), rounded(54.dp))) {
            Box(Modifier.size(393.dp).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent { drawContent(); drawRect(Brush.verticalGradient(0.58f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn) }) {
                if (song != null) CoverFill(song.thumbnailUrl, 393.dp, Modifier.fillMaxSize())
                else { Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFFFF9E6B), Color(0xFFDB4280), Color(0xFF6B3380))))); Box(Modifier.align(Alignment.Center).size(170.dp).background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.75f), Color.White.copy(alpha = 0.05f))), CapsuleShape)); SymbolIcon("music.note", 64.dp, Modifier.align(Alignment.Center), Color.White.copy(alpha = 0.85f)) }
            }
            Box(Modifier.align(Alignment.TopCenter).padding(top = 14.dp).size(42.dp, 5.dp).background(Color.White.copy(alpha = 0.45f), CapsuleShape))
            @Composable fun shown(feature: PlayerFeature, modifier: Modifier, content: @Composable () -> Unit) = androidx.compose.animation.AnimatedVisibility(Look.place(feature) == FeaturePlace.Player, modifier, fadeIn(), fadeOut()) { content() }
            shown(PlayerFeature.PlayingFrom, Modifier.align(Alignment.TopCenter).padding(top = 40.dp)) { Text(tr("Playing from %@", Player.context ?: "YouTube"), Type.subheadline.semibold, Color.White.copy(alpha = 0.85f), lines = 1) }
            shown(PlayerFeature.BestPart, Modifier.align(Alignment.TopCenter).padding(top = 340.dp)) { Box(Modifier.background(Color.White.copy(alpha = 0.22f), CapsuleShape).padding(horizontal = 14.dp, vertical = 7.dp)) { Text(tr("Best Part"), Type.subheadline.semibold, Color.White) } }
            Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 26.dp), Arrangement.spacedBy(20.dp), Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(song?.title ?: tr("Song"), Type.title3.bold, Color.White, lines = 1); Text(song?.artist ?: tr("Artist"), Type.body, Color.White.copy(alpha = 0.6f), lines = 1) }
                    for (symbol in listOf(if (song != null && Likes.liked(song)) "star.fill" else "star", "ellipsis")) Box(Modifier.size(34.dp).background(Color.White.copy(alpha = 0.16f), CapsuleShape), contentAlignment = Alignment.Center) { SymbolIcon(symbol, 15.dp, tint = Color.White) }
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp), Arrangement.spacedBy(8.dp)) {
                    Bar(0.36f)
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { Text("1:17", Type.caption.semibold.digits, Color.White.copy(alpha = 0.55f)); Text("-2:37", Type.caption.semibold.digits, Color.White.copy(alpha = 0.55f)) }; shown(PlayerFeature.Quality, Modifier) { QualityMark(QualityBadge(tr("Lossless"), "waveform", true), Look.style) } }
                }
                Row(Modifier.padding(vertical = 4.dp), Arrangement.spacedBy(58.dp), Alignment.CenterVertically) { SymbolIcon("backward.fill", 32.dp, tint = Color.White); SymbolIcon("pause.fill", 46.dp, tint = Color.White); SymbolIcon("forward.fill", 32.dp, tint = Color.White) }
                Row(Modifier.fillMaxWidth().padding(horizontal = 32.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) { SymbolIcon("speaker.fill", 12.dp, tint = Color.White.copy(alpha = 0.7f)); Box(Modifier.weight(1f)) { Bar(0.62f) }; SymbolIcon("speaker.wave.3.fill", 13.dp, tint = Color.White.copy(alpha = 0.7f)) }
                Foot()
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for ((place, name) in listOf(FeaturePlace.Player to "On the player", FeaturePlace.Menu to "In the ⋯ Menu", FeaturePlace.Off to "Off")) Column(Modifier.weight(1f).background(colors.label.copy(alpha = 0.05f), rounded(12.dp)).padding(vertical = 8.dp), Arrangement.spacedBy(3.dp), Alignment.CenterHorizontally) {
        val ink = if (place == FeaturePlace.Off) colors.secondary else colors.accent
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) { SymbolIcon(place.symbol, 13.dp, tint = ink); Text("${PlayerFeature.entries.count { it !in absent && Look.place(it) == place }}", Type.footnote.semibold.digits, ink) }
        Text(tr(name), Type.caption2, colors.secondary, lines = 1)
    } }
}

@Composable
private fun Bar(filled: Float) = Box(Modifier.fillMaxWidth().height(7.dp).background(Color.White.copy(alpha = 0.26f), CapsuleShape)) { Box(Modifier.fillMaxWidth(filled).height(7.dp).background(Color.White.copy(alpha = 0.85f), CapsuleShape)) }

@Composable
private fun Presets() = Column(Modifier.padding(horizontal = 10.dp, vertical = 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
    val now = Look.preset
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (preset in Look.Preset.entries) {
        val on = preset == now
        Column(Modifier.weight(1f).tap { Haptics.play(Haptic.Select); Look.apply(preset) }, Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            Box(Modifier.border(if (on) 2.5.dp else 1.dp, if (on) colors.accent else colors.label.copy(alpha = 0.1f), rounded(19.dp)).padding(5.dp)) { Small(preset) }
            Text(preset.title, Type.footnote.semibold, align = TextAlign.Center, lines = 2, modifier = Modifier.heightIn(min = 40.dp))
            SymbolIcon(if (on) "checkmark.circle.fill" else "circle", 20.dp, tint = if (on) colors.accent else colors.tertiary)
        }
    } }
    Text(tr(when (now) { Look.Preset.Clean -> "Nothing on the player but what you need"; Look.Preset.EverythingInMenu -> "The player stays clean and nothing is missing"; Look.Preset.Original -> "Buttons and behavior as they were"; null -> "Your own arrangement" }), Type.footnote, colors.secondary, align = TextAlign.Center)
}

@Composable
private fun Small(preset: Look.Preset) = Box(Modifier.width(80.dp).clip(rounded(14.dp)).background(Brush.verticalGradient(listOf(Color(0xFF5C2966), Color(0xFF1A1A3D))))) {
    @Composable fun dot() = Box(Modifier.size(5.dp).background(Color.White.copy(alpha = 0.85f), CapsuleShape))
    Column(Modifier.padding(8.dp), Arrangement.spacedBy(5.dp), Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(46.dp).background(Brush.linearGradient(listOf(Color(0xFFFF9E6B), Color(0xFFDB4280))), rounded(7.dp)), contentAlignment = Alignment.TopCenter) { if (preset == Look.Preset.Original) Box(Modifier.padding(top = 4.dp).size(26.dp, 4.dp).background(Color.White.copy(alpha = 0.6f), CapsuleShape)) }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { Box(Modifier.size(28.dp, 4.dp).background(Color.White.copy(alpha = 0.85f), CapsuleShape)); Box(Modifier.size(12.dp).background(if (preset == Look.Preset.EverythingInMenu) colors.accent else Color.White.copy(alpha = 0.2f), CapsuleShape), contentAlignment = Alignment.Center) { SymbolIcon("ellipsis", 6.dp, tint = Color.White) } }
        Box(Modifier.fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = 0.4f), CapsuleShape))
        Row(Modifier.padding(vertical = 1.dp), Arrangement.spacedBy(9.dp)) { for (symbol in listOf("backward.fill", "pause.fill", "forward.fill")) SymbolIcon(symbol, 8.dp, tint = Color.White) }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { dot(); if (preset == Look.Preset.Original) Row(Modifier.background(Color.White.copy(alpha = 0.2f), CapsuleShape).padding(horizontal = 4.dp, vertical = 2.dp), Arrangement.spacedBy(3.dp)) { dot(); dot(); dot() }; dot() }
    }
    if (preset == Look.Preset.EverythingInMenu) Column(Modifier.align(Alignment.TopEnd).padding(top = 14.dp, end = 6.dp).background(Color(0xFF383838), rounded(7.dp)).padding(6.dp), Arrangement.spacedBy(3.dp)) { repeat(5) { Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(4.dp).background(colors.accent, CapsuleShape)); Box(Modifier.size(if (it % 2 == 0) 20.dp else 15.dp, 3.dp).background(Color.White.copy(alpha = 0.75f), CapsuleShape)) } } }
}

// ---- Order -----------------------------------------------------------------

@Composable
private fun OrderPage() = SettingsForm(tr("Change the Order"), trailing = { if (Look.hasOwnOrder) Text(tr("Reset"), Type.body.semibold, colors.accent, Modifier.tap { Look.resetOrder() }.padding(horizontal = 8.dp, vertical = 10.dp)) }) {
    val bar = Look.barFeatures.filter { it !in absent }
    if (bar.isEmpty()) Section(tr("On the Player")) { Text(tr("No button is on the player. Put one there on the Customize page and it can be moved here."), Type.footnote, colors.secondary, Modifier.padding(16.dp)) }
    else Section(tr("On the Player"), tr("From left to right, between Lyrics and Up Next.")) { Box(Modifier.fillMaxWidth().background(dusk).padding(vertical = 14.dp)) { Foot() }; Movable(bar, { it.key }, { it.symbol }, { it.title }) { Look.arrange(it) } }
    for (group in Look.groups) { val rows = Look.menuFeatures(group).filter { it != PlayerFeature.Rating && it != PlayerFeature.ChangeQuality }; if (rows.isNotEmpty()) key(group) { Section(tr("Menu: %@", group.title)) { Movable(rows, { it.key }, { it.symbol }, { it.title }) { Look.arrange(it) } } } }
    Section(tr("Parts of the Menu"), tr("Which part of the three-dot menu comes first.")) { Movable(Look.groups, { it.key }, { when (it) { FeatureGroup.Song -> "music.note"; FeatureGroup.Lyrics -> "quote.bubble"; FeatureGroup.Sound -> "waveform"; FeatureGroup.More -> "ellipsis" } }, { it.title }) { Look.arrangeGroups(it) } }
}

/** Rows that change places under the finger, by the handle at their end. */
@Composable
fun <T : Any> Movable(all: List<T>, id: (T) -> String, symbol: (T) -> String, name: (T) -> String, end: @Composable RowScope.(T) -> Unit = {}, onMoved: (List<T>) -> Unit) {
    val now = remember { mutableStateListOf<T>().apply { addAll(all) } }; var held by remember { mutableStateOf<String?>(null) }; var by by remember { mutableFloatStateOf(0f) }; val moved by rememberUpdatedState(onMoved)
    LaunchedEffect(all) { if (held == null && now.toList() != all) { now.clear(); now.addAll(all) } }
    Column { for ((index, item) in now.toList().withIndex()) key(id(item)) {
        val mine = held == id(item); val place by rememberUpdatedState(index)
        val settle = remember { androidx.compose.animation.core.Animatable(0f) }; var last by remember { mutableStateOf(index) }
        val tall = with(androidx.compose.ui.platform.LocalDensity.current) { 52.dp.toPx() }
        LaunchedEffect(index) { if (last != index) { val from = (last - index) * tall; last = index; if (!mine) { settle.snapTo(settle.value + from); settle.animateTo(0f, Motion.spring(0.3, 0.9)) } } }
        Row(Modifier.fillMaxWidth().height(52.dp).zIndex(if (mine) 1f else 0f).graphicsLayer { translationY = if (mine) by else settle.value; if (mine) { scaleX = 1.02f; scaleY = 1.02f; shadowElevation = 12.dp.toPx() } }.background(if (mine) colors.tertiaryGrouped else Color.Transparent).padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Box(Modifier.width(26.dp), contentAlignment = Alignment.Center) { if (item == PlayerFeature.Automix) AutomixGlyph(18.dp, colors.accent) else SymbolIcon(symbol(item), 17.dp, tint = colors.accent) }
            Text(name(item), Type.body, modifier = Modifier.weight(1f), lines = 1); end(item)
            Box(Modifier.size(40.dp).pointerInput(Unit) { detectVerticalDragGestures({ held = id(item); by = 0f; Haptics.play(Haptic.Tick) }, { held = null; by = 0f; moved(now.toList()) }, { held = null; by = 0f; moved(now.toList()) }) { change, amount ->
                change.consume(); by += amount; val step = (by / tall).roundToInt()
                if (step != 0) { val at = now.indexOfFirst { id(it) == id(item) }; val to = (at + step).coerceIn(0, now.size - 1); if (to != at) { now.add(to, now.removeAt(at)); by -= (to - at) * tall; Haptics.play(Haptic.Tick) } }
            } }, contentAlignment = Alignment.Center) { SymbolIcon("line.3.horizontal", 17.dp, tint = colors.tertiary) }
        }
    } }
}
