package com.bitchord.app.ui.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bitchord.app.data.YouTube
import com.bitchord.app.player.Player
import com.bitchord.app.ui.kit.SkeletonRow
import com.bitchord.app.ui.kit.tr
import com.bitchord.app.ui.root.Actions
import com.bitchord.app.ui.root.ListPage
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.ShelfItem

/** Rows of cards, [columns] across. */
fun <T> LazyListScope.grid(all: List<T>, columns: Int, gap: Dp, inset: Dp = 20.dp, card: @Composable (T, Dp) -> Unit) = items(all.chunked(columns), contentType = { "grid" }) { row ->
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = inset)) {
        val side = (maxWidth - gap * (columns - 1)) / columns
        Row(horizontalArrangement = Arrangement.spacedBy(gap)) { for (one in row) card(one, side) }
    }
}

/** Everything on one shelf. */
@Composable
fun GridPage(title: String, all: List<ShelfItem>, round: Boolean = false) = ListPage(title, spacing = 20.dp) { cards(all, round) }

fun LazyListScope.cards(all: List<ShelfItem>, round: Boolean = false, context: String? = null) = grid(all, 2, 16.dp) { item, side -> if (item.isVideo) VideoCard(item, side, context) else if (round) Card(item, side, context = context, round = true) else Card(item, side, context = context) }

fun LazyListScope.songList(all: List<ShelfItem>, title: String) {
    val entries = all.filter { !it.videoId.isNullOrEmpty() }.map(Actions::entry)
    itemsIndexed(entries, key = { i, it -> "$i:${it.id}" }) { i, entry -> SongRow(entry, Modifier.padding(horizontal = 16.dp)) { Player.play(entries, i, title) } }
}

/** A shelf's own page: what was on it, and the rest from YouTube when there is more. */
@Composable
fun ShelfPage(shelf: HomeShelf, title: String) {
    var all by remember { mutableStateOf(shelf.items) }
    var next by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        val id = shelf.moreBrowseId ?: return@LaunchedEffect
        runCatching { YouTube.collection(id, shelf.moreParams) }.getOrNull()?.let { found -> val whole = found.shelves.flatMap { it.items }; if (whole.size >= all.size) { all = whole.distinctBy { it.videoId ?: it.browseId }; next = found.continuation } }
    }
    val songs = shelf.layout.equals("LIST", true) || all.all { !it.videoId.isNullOrEmpty() && !it.isVideo }
    ListPage(title, spacing = if (songs) 0.dp else 20.dp) {
        if (songs) songList(all, title) else cards(all, context = title)
        val token = next
        if (token != null && shelf.moreBrowseId != null) item("more:${all.size}") { LaunchedEffect(token) { next = null; runCatching { YouTube.collection(shelf.moreBrowseId!!, shelf.moreParams, token) }.getOrNull()?.let { found -> val added = found.shelves.flatMap { it.items }.filter { new -> all.none { it.browseId == new.browseId && it.videoId == new.videoId } }; all = all + added; next = found.continuation?.takeIf { it != token && added.isNotEmpty() } } }; SkeletonRow() }
    }
}
