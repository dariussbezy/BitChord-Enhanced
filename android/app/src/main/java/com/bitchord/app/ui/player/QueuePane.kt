package com.bitchord.app.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.bitchord.app.data.Haptic
import com.bitchord.app.data.Haptics
import com.bitchord.app.data.Prefs
import com.bitchord.app.player.Player
import com.bitchord.app.player.QueueEntry
import com.bitchord.app.player.QueuePolicy
import com.bitchord.app.player.RepeatMode
import com.bitchord.app.ui.kit.AutomixGlyph
import com.bitchord.app.ui.kit.CapsuleShape
import com.bitchord.app.ui.kit.ExplicitMark
import com.bitchord.app.ui.kit.Cover
import com.bitchord.app.ui.kit.Field
import com.bitchord.app.ui.kit.MenuBlock
import com.bitchord.app.ui.kit.MenuRow
import com.bitchord.app.ui.kit.Motion
import com.bitchord.app.ui.kit.Pressable
import com.bitchord.app.ui.kit.SwipeAction
import com.bitchord.app.ui.kit.SwipeRow
import com.bitchord.app.ui.kit.SymbolIcon
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.artworkGlass
import com.bitchord.app.ui.kit.bold
import com.bitchord.app.ui.kit.colors
import com.bitchord.app.ui.kit.held
import com.bitchord.app.ui.kit.medium
import com.bitchord.app.ui.kit.rounded
import com.bitchord.app.ui.kit.semibold
import com.bitchord.app.ui.kit.tap
import com.bitchord.app.ui.kit.tr
import com.bitchord.app.ui.root.Navigation
import com.bitchord.app.ui.root.PlaylistSheets
import com.bitchord.app.ui.root.Tab
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What comes next: what the listener put there, the rest of the list, and what AutoPlay adds. */
@Composable
fun QueuePane(header: @Composable () -> Unit, onScrollUp: () -> Unit, onScrollDown: () -> Unit) {
    val queue = Player.queue; val at = Player.playingIndex
    var search by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<Set<Int>?>(null) }
    var folded by remember { mutableStateOf(setOf("history")) }
    LaunchedEffect(Player.queueRevision, at) { picked = picked?.let { emptySet() } }
    fun shown(rows: List<Int>) = if (search.isBlank()) rows else rows.filter { (queue[it].title + " " + queue[it].artist).contains(search.trim(), true) }
    val own = shown(QueuePolicy.upcoming(queue, at, QueuePolicy.Tier.User))
    val rest = shown(QueuePolicy.upcoming(queue, at, QueuePolicy.Tier.Context))
    val auto = shown(QueuePolicy.upcoming(queue, at, QueuePolicy.Tier.Autoplay))
    val before = if (Prefs.bool("show_queue_history")) shown((0 until at.coerceAtMost(queue.size)).toList()) else emptyList()
    val all = before + own + rest + auto

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            header()
            Modes(Modifier.padding(top = 12.dp, bottom = 12.dp))
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 8.dp).height(34.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                val chosen = picked
                if (!searching) Text(if (chosen != null) tr("Selected %lld", chosen.size) else tr("Queue"), Type.title2.bold, Color.White)
                if (chosen != null) {
                    Spacer(Modifier.weight(1f)); word(tr("Select All")) { picked = all.toSet() }; word(tr("Done")) { picked = null }
                } else if (all.isNotEmpty() || searching) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { SearchPill(search, searching, { search = it }) { searching = it; if (!it) search = "" } }
                    word(tr("Select")) { picked = emptySet() }
                    word(tr("Add")) { PlaylistSheets.pick(all.mapNotNull { queue.getOrNull(it)?.videoId }, "") }
                }
            }
            if (Player.current == null && all.isEmpty()) Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp)) {
                Text(tr("Nothing playing."), Type.callout, Color.White.copy(alpha = 0.55f))
                word(tr("Find Music")) { Navigation.player = false; Navigation.choose(Tab.Search); Navigation.focusSearch++ }
            } else Rows(before, own, rest, auto, search.isNotBlank(), folded, { folded = if (it in folded) folded - it else folded + it }, picked, { row -> picked = picked?.let { if (row in it) it - row else it + row } }, onScrollUp, onScrollDown)
        }
        Column(Modifier.align(Alignment.BottomCenter).padding(horizontal = 24.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            val undo = Player.undo
            var last by remember { mutableStateOf(undo) }; if (undo != null) last = undo
            LaunchedEffect(undo) { if (undo != null) { delay(6_000); if (Player.undo === undo) Player.forgetUndo() } }
            AnimatedVisibility(undo != null, enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
                Row(Modifier.fillMaxWidth().artworkGlass(backdrop = false).padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(last?.message.orEmpty(), Type.callout, Color.White, Modifier.weight(1f), lines = 1); word(tr("Undo")) { Player.undoEdit() }
                }
            }
            AnimatedVisibility(picked != null, enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
                val rows = picked.orEmpty()
                Row(Modifier.fillMaxWidth().artworkGlass(rounded(22.dp), backdrop = false).padding(horizontal = 12.dp, vertical = 10.dp), Arrangement.spacedBy(12.dp)) {
                    bar(tr("Playlist"), "plus", rows.isNotEmpty()) { PlaylistSheets.pick(rows.sorted().mapNotNull { queue.getOrNull(it)?.videoId }, ""); picked = null }
                    bar(tr("Remove"), "trash", rows.isNotEmpty(), colors.red) { Player.removeAt(rows); picked = null }
                    bar(tr("Cancel"), null, true) { picked = null }
                }
            }
        }
    }
}

@Composable
private fun word(title: String, onTap: () -> Unit) = Pressable(onTap) { Text(title, Type.callout.semibold, colors.accent, lines = 1) }

@Composable
private fun RowScope.bar(title: String, symbol: String?, enabled: Boolean, tint: Color = Color.White, onTap: () -> Unit) =
    Pressable(onTap, Modifier.weight(1f).height(36.dp).background(Color.White.copy(alpha = 0.14f), CapsuleShape), enabled) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { symbol?.let { SymbolIcon(it, 14.dp, tint = tint) }; Text(title, Type.callout.semibold, tint, lines = 1, shrink = 0.7f) }
    }

@Composable
private fun Modes(modifier: Modifier) = Row(modifier.fillMaxWidth().padding(horizontal = 24.dp), Arrangement.spacedBy(8.dp)) {
    @Composable fun pill(on: Boolean, label: String, haptic: Haptic, act: () -> Unit, glyph: @Composable (Color) -> Unit) {
        val lit by animateFloatAsState(if (on) 1f else 0f, Motion.smooth(0.25), label = "mode")
        Pressable({ Haptics.play(haptic); act() }, Modifier.weight(1f).height(36.dp).background(Color.White.copy(alpha = 0.14f + 0.1f * lit), CapsuleShape), scale = 0.92f, fade = 1f, label = label) { glyph(if (on) colors.accent else Color.White.copy(alpha = 0.75f)) }
    }
    fun turn(on: Boolean) = if (on) Haptic.ToggleOff else Haptic.ToggleOn
    pill(Player.shuffle, tr("Shuffle"), turn(Player.shuffle), Player::toggleShuffle) { SymbolIcon("shuffle", 16.dp, tint = it) }
    pill(Player.repeat != RepeatMode.Off, tr("Repeat"), Haptic.Select, Player::cycleRepeat) { SymbolIcon(if (Player.repeat == RepeatMode.One) "repeat.1" else "repeat", 16.dp, tint = it) }
    pill(Player.autoplay, tr("AutoPlay"), turn(Player.autoplay), { Player.changeAutoplay(!Player.autoplay) }) { SymbolIcon("infinity", 16.dp, tint = it) }
    pill(Player.automix, tr("Automix"), turn(Player.automix), { Player.changeAutomix(!Player.automix) }) { AutomixGlyph(18.dp, it) }
}

@Composable
private fun SearchPill(text: String, open: Boolean, onText: (String) -> Unit, onOpen: (Boolean) -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(open) { if (open) { delay(300); runCatching { focus.requestFocus() } } }
    Row(
        Modifier.animateContentSize(Motion.smooth(0.3)).then(if (open) Modifier.fillMaxWidth() else Modifier.width(32.dp)).height(32.dp).background(Color.White.copy(alpha = if (open) 0.12f else 0f), CapsuleShape).tap(!open) { onOpen(true) }.padding(horizontal = if (open) 12.dp else 0.dp),
        Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
    ) {
        SymbolIcon("magnifyingglass", 16.dp, tint = if (open) Color.White.copy(alpha = 0.55f) else colors.accent)
        if (open) {
            Field(text, onText, tr("Find in queue"), Modifier.weight(1f).focusRequester(focus), Type.callout, options = KeyboardOptions(autoCorrectEnabled = false))
            SymbolIcon("xmark", 14.dp, Modifier.tap { onOpen(false) }, Color.White.copy(alpha = 0.65f))
        }
    }
}

@Composable
private fun Rows(
    before: List<Int>, own: List<Int>, rest: List<Int>, auto: List<Int>, filtered: Boolean, folded: Set<String>, onFold: (String) -> Unit, picked: Set<Int>?, onPick: (Int) -> Unit, onScrollUp: () -> Unit, onScrollDown: () -> Unit,
) {
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val queue = Player.queue
    // A row held by its handle: which it is, how far it has been carried.
    var carried by remember { mutableStateOf<String?>(null) }
    var by by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Player.playingIndex) { list.animateScrollToItem(0) }
    val watch = remember {
        object : NestedScrollConnection {
            var sum = 0f
            override fun onPreScroll(available: androidx.compose.ui.geometry.Offset, source: NestedScrollSource): androidx.compose.ui.geometry.Offset {
                if (source == NestedScrollSource.UserInput) { if (sum * available.y < 0) sum = 0f; sum += available.y; if (sum < -40) onScrollUp() else if (sum > 40) onScrollDown() }
                return androidx.compose.ui.geometry.Offset.Zero
            }
        }
    }
    fun carry(key: String, rows: List<Int>, amount: Float) {
        by += amount
        val items = list.layoutInfo.visibleItemsInfo
        val mine = items.firstOrNull { it.key == key } ?: return
        val middle = mine.offset + mine.size / 2 + by
        val over = items.firstOrNull { it.key != key && it.key is String && (it.key as String).startsWith("row") && middle.toInt() in it.offset..(it.offset + it.size) } ?: return
        val from = rows.firstOrNull { rowKey(it, queue) == key } ?: return
        val to = rows.firstOrNull { rowKey(it, queue) == over.key } ?: return
        by += (mine.offset - over.offset).toFloat()
        Haptics.play(Haptic.Tick)
        Player.move(from, to)
    }
    LaunchedEffect(carried) {
        // Near the edge, the list moves on under the row.
        while (carried != null) {
            val info = list.layoutInfo; val mine = info.visibleItemsInfo.firstOrNull { it.key == carried }
            if (mine != null) { val y = mine.offset + by; val step = if (y < 20) -12f else if (y + mine.size > info.viewportEndOffset - 20) 12f else 0f; if (step != 0f) by += list.scrollBy(step) }
            delay(16)
        }
    }
    LazyColumn(
        Modifier.fillMaxSize().nestedScroll(watch).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent { drawContent(); drawRect(Brush.verticalGradient(0.94f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn) },
        list, PaddingValues(bottom = 90.dp),
    ) {
        fun section(id: String, title: String, rows: List<Int>, moves: Boolean) {
            if (rows.isEmpty()) return
            val open = id !in folded
            item("head-$id") { Head(title, rows, open, id != "history" && picked == null, id == "history") { onFold(id) } }
            if (open) itemsIndexed(rows, key = { _, row -> rowKey(row, queue) }) { _, row ->
                val entry = queue.getOrNull(row) ?: return@itemsIndexed
                val key = rowKey(row, queue); val mine = carried == key
                val lift by animateFloatAsState(if (mine) 1f else 0f, Motion.spring(0.3, 0.8), label = "lift")
                Box((if (mine) Modifier else Modifier.animateItem(null, Motion.spring(0.36, 0.9), null)).zIndex(if (mine) 1f else 0f).graphicsLayer { translationY = if (mine) by else 0f; scaleX = 1 + 0.02f * lift; scaleY = scaleX }.background(Color.White.copy(alpha = 0.1f * lift), rounded(12.dp))) {
                    QueueRow(entry, row, id == "history", picked?.contains(row), { onPick(row) }, {
                        if (!filtered && moves && picked == null) Modifier.pointerInput(key) {
                            detectVerticalDragGestures({ carried = key; by = 0f; Haptics.play(Haptic.Select) }, { carried = null; by = 0f }, { carried = null; by = 0f }) { change, amount -> change.consume(); val rowsNow = QueuePolicy.upcoming(Player.queue, Player.playingIndex, tierOf(id)); carryNow(::carry, key, rowsNow, amount) }
                        } else Modifier
                    })
                }
            }
        }
        section("history", tr("Previously Played"), before, false)
        section("own", tr("Playing Next"), own, true)
        section("list", Player.context?.takeIf { it.isNotEmpty() }?.let { tr("Next From: %@", it) } ?: tr("Next in Queue"), rest, true)
        section("auto", tr("AutoPlay"), auto, true)
        if (before.isEmpty() && own.isEmpty() && rest.isEmpty() && auto.isEmpty()) item("none") { Text(tr(if (filtered) "No queue matches" else "Queue Is Empty"), Type.callout, Color.White.copy(alpha = 0.55f), Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) }
    }
}

private fun carryNow(carry: (String, List<Int>, Float) -> Unit, key: String, rows: List<Int>, amount: Float) = carry(key, rows, amount)
private fun tierOf(section: String) = when (section) { "own" -> QueuePolicy.Tier.User; "list" -> QueuePolicy.Tier.Context; else -> QueuePolicy.Tier.Autoplay }

/** The same song twice in a queue is two rows: they are told apart by which of the two they are. */
private fun rowKey(row: Int, queue: List<QueueEntry>): String { val id = queue.getOrNull(row)?.id ?: return "row-$row"; var n = 0; for (i in 0 until row) if (queue[i].id == id) n++; return "row-$id-$n" }

@Composable
private fun Head(title: String, rows: List<Int>, open: Boolean, tools: Boolean, history: Boolean, onFold: () -> Unit) =
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 10.dp, bottom = 6.dp).height(28.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Row(Modifier.weight(1f).tap(onTap = onFold), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Text(title, Type.headline.medium, Color.White.copy(alpha = 0.78f), Modifier.weight(1f, false), lines = 1)
            Text("${rows.size}", Type.caption.medium, Color.White.copy(alpha = 0.55f))
            SymbolIcon(if (open) "chevron.down" else "chevron.forward", 11.dp, tint = Color.White.copy(alpha = 0.55f))
        }
        if (tools) Pressable({ PlaylistSheets.pick(rows.mapNotNull { Player.queue.getOrNull(it)?.videoId }, "") }, Modifier.size(28.dp), label = tr("Add all to playlist")) { SymbolIcon("music.note.list", 15.dp, tint = Color.White.copy(alpha = 0.55f)) }
    }

@Composable
private fun QueueRow(entry: QueueEntry, row: Int, history: Boolean, picked: Boolean?, onPick: () -> Unit, handle: @Composable () -> Modifier) =
    SwipeRow(listOf(SwipeAction(tr("Remove"), "trash", colors.red) { Player.removeAt(setOf(row)) }), enabled = picked == null && !history) {
        Row(
            Modifier.fillMaxWidth().held({ menu(entry, row, history) }, dark = true) { if (picked != null) onPick() else { Haptics.play(Haptic.Tap); Player.playAt(row) } }.padding(horizontal = 24.dp, vertical = 6.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            if (picked != null) SymbolIcon(if (picked) "checkmark.circle.fill" else "circle", 18.dp, tint = if (picked) colors.accent else Color.White.copy(alpha = 0.4f))
            Cover(entry.thumbnailUrl, 44.dp, radius = 6.dp)
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) { Text(entry.title, Type.body.medium, Color.White, Modifier.weight(1f, false), lines = 1); if (entry.isExplicit == true) ExplicitMark(Color.White.copy(alpha = 0.65f), 12.dp) }
                Text(entry.artist, Type.caption, Color.White.copy(alpha = 0.65f), lines = 1)
            }
            if (picked == null) Box(handle().size(28.dp, 44.dp), contentAlignment = Alignment.CenterEnd) { SymbolIcon(if (history) "arrow.counterclockwise" else "line.3.horizontal", if (history) 12.dp else 16.dp, tint = Color.White.copy(alpha = if (history) 0.55f else 0.4f)) }
        }
    }

private fun menu(entry: QueueEntry, row: Int, history: Boolean): List<MenuBlock> = listOf(MenuBlock(listOfNotNull(
    MenuRow(tr("Play"), "play.fill") { Player.playAt(row) },
    if (!history && row > Player.playingIndex + 1) MenuRow(tr("Play Next"), "text.line.first.and.arrowtriangle.forward") { Player.move(row, Player.playingIndex + 1) } else null,
    if (!history) MenuRow(tr("Remove"), "trash", destructive = true) { Player.removeAt(setOf(row)) } else null,
)), MenuBlock(listOf(MenuRow(tr("Clear Up Next"), "xmark.circle", destructive = true) { Player.clearUpcoming() })))
