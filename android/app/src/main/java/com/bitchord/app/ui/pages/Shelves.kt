package com.bitchord.app.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bitchord.app.data.Downloads
import com.bitchord.app.data.Haptic
import com.bitchord.app.data.Haptics
import com.bitchord.app.data.Likes
import com.bitchord.app.data.Prefs
import com.bitchord.app.player.MusicVideo
import com.bitchord.app.player.Player
import com.bitchord.app.player.QueueEntry
import com.bitchord.app.ui.kit.CapsuleShape
import com.bitchord.app.ui.kit.Cover
import com.bitchord.app.ui.kit.CoverFill
import com.bitchord.app.ui.kit.ExplicitMark
import com.bitchord.app.ui.kit.MenuBlock
import com.bitchord.app.ui.kit.MenuButton
import com.bitchord.app.ui.kit.Metrics
import com.bitchord.app.ui.kit.PlayingBars
import com.bitchord.app.ui.kit.Pressable
import com.bitchord.app.ui.kit.Skeleton
import com.bitchord.app.ui.kit.Spinner
import com.bitchord.app.ui.kit.SwipeAction
import com.bitchord.app.ui.kit.SwipeRow
import com.bitchord.app.ui.kit.SymbolIcon
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.bold
import com.bitchord.app.ui.kit.colors
import com.bitchord.app.ui.kit.digits
import com.bitchord.app.ui.kit.held
import com.bitchord.app.ui.kit.medium
import com.bitchord.app.ui.kit.rounded
import com.bitchord.app.ui.kit.semibold
import com.bitchord.app.ui.kit.tap
import com.bitchord.app.ui.kit.tr
import com.bitchord.app.ui.root.Actions
import com.bitchord.app.ui.root.LocalStack
import com.bitchord.app.ui.root.Pages
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.ShelfItem

/** Which song plays, for the row or the card that shows it. */
@Composable
fun playingOf(videoId: String?): Boolean? = if (videoId != null && Player.current?.videoId == videoId) Player.isPlaying else null

private fun inEnglish(title: String) = tr(title)

/** A shelf's name, and the way to all of it. */
@Composable
fun Heading(title: String, modifier: Modifier = Modifier, subtitle: String? = null, onAll: (() -> Unit)? = null) =
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(inEnglish(title), Type.sectionTitle, lines = 2)
            if (!subtitle.isNullOrEmpty()) Text(inEnglish(subtitle), Type.subheadline, colors.secondary, lines = 1)
        }
        if (onAll != null) Pressable(onAll) { Row(Modifier.padding(vertical = 6.dp), Arrangement.spacedBy(3.dp), Alignment.CenterVertically) { Text(tr("Show all"), Type.subheadline, colors.accent, lines = 1); SymbolIcon("chevron.forward", 11.dp, tint = colors.accent) } }
    }

/** A row that is pushed sideways and stops at the beginning of something. */
@Composable
fun Sideways(inset: Dp = 24.dp, spacing: Dp = 14.dp, content: LazyListScope.() -> Unit) {
    val list = rememberLazyListState()
    LazyRow(Modifier.fillMaxWidth(), list, PaddingValues(horizontal = inset, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(spacing), flingBehavior = rememberSnapFlingBehavior(list, SnapPosition.Start), content = content)
}

/** What a card does when tapped: a song plays on with its radio, a list opens. */
fun open(item: ShelfItem, preferSong: Boolean = false, context: String? = null) {
    val id = item.browseId
    if (preferSong && !item.videoId.isNullOrEmpty() || id.isNullOrEmpty() && !item.videoId.isNullOrEmpty()) { Haptics.play(Haptic.Tap); Player.playRadio(Actions.entry(item), context) }
    else if (!id.isNullOrEmpty()) Pages.browse(id, item.title)
}

/** The bars over the cover of what plays. */
@Composable
fun BoxScope.PlayingMark(videoId: String?) { val now = playingOf(videoId) ?: return; Box(Modifier.align(Alignment.BottomStart).padding(6.dp).background(Color.Black.copy(alpha = 0.52f), CapsuleShape).padding(horizontal = 7.dp, vertical = 5.dp)) { PlayingBars(Color.White, now) } }

@Composable
private fun Names(item: ShelfItem, center: Boolean = false) {
    val now = playingOf(item.videoId) != null
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(1.dp), if (center) Alignment.CenterHorizontally else Alignment.Start) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) { Text(item.title, Type.itemTitle, if (now) colors.accent else colors.label, Modifier.weight(1f, false), lines = 1); if (item.isExplicit == true) ExplicitMark(size = 11.dp) }
        if (item.subtitle.isNotEmpty()) Text(item.subtitle, Type.itemSubtitle, colors.secondary, lines = 1)
    }
}

@Composable
fun Card(item: ShelfItem, side: Dp = Metrics.shelfCard, preferSong: Boolean = false, context: String? = null, round: Boolean = item.browseId?.startsWith("UC") == true) =
    Column(Modifier.width(side).held({ Actions.card(item) }) { open(item, preferSong, context) }, Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(side)) {
            Cover(item.thumbnailUrl, side, Modifier.shadow(4.dp, if (round) CapsuleShape else rounded(10.dp), clip = false), 10.dp, circle = round)
            PlayingMark(item.videoId)
            if (item.browseId != null && Actions.pinned(item.browseId!!)) Box(Modifier.align(Alignment.TopEnd).padding(6.dp).background(Color.Black.copy(alpha = 0.5f), CapsuleShape).padding(6.dp)) { SymbolIcon("pin.fill", 10.dp, tint = Color.White) }
        }
        Names(item, round)
    }

@Composable
fun VideoCard(item: ShelfItem, width: Dp, context: String? = null) = Column(Modifier.width(width).held({ Actions.card(item) }) { if (item.isVideo && !item.videoId.isNullOrEmpty()) MusicVideo.open(Actions.entry(item)); open(item, true, context) }, Arrangement.spacedBy(8.dp)) {
    Box(Modifier.size(width, width * 9 / 16)) { CoverFill(item.thumbnailUrl, width, Modifier.fillMaxSize(), 10.dp); PlayingMark(item.videoId) }
    Names(item)
}

/** A wide card with its words on the picture: the first shelf of the front page. */
@Composable
private fun HeroCard(item: ShelfItem, side: Dp, context: String?) = Box(Modifier.size(side, side * 0.92f).clip(rounded(18.dp)).held({ Actions.card(item) }) { open(item, true, context) }) {
    CoverFill(item.thumbnailUrl, side, Modifier.fillMaxSize())
    Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.5f to Color.Transparent, 0.75f to Color.Black.copy(alpha = 0.45f), 1f to Color.Black.copy(alpha = 0.82f))))
    Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(14.dp), Arrangement.spacedBy(2.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) { Text(item.title, Type.headline, if (playingOf(item.videoId) != null) colors.accent else Color.White, Modifier.weight(1f, false), lines = 1); if (item.isExplicit == true) ExplicitMark(Color.White.copy(alpha = 0.78f), 11.dp) }
        if (item.subtitle.isNotEmpty()) Text(item.subtitle, Type.footnote, Color.White.copy(alpha = 0.78f), lines = 1)
    }
}

@Composable
fun ShelfSongRow(item: ShelfItem, context: String?, modifier: Modifier = Modifier) = Row(modifier.fillMaxWidth().height(56.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    Row(Modifier.weight(1f).held({ Actions.card(item) }) { open(item, true, context) }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Box { if (item.isVideo) CoverFill(item.thumbnailUrl, 85.dp, Modifier.size(85.dp, 48.dp), 7.dp) else Cover(item.thumbnailUrl, 48.dp, radius = 7.dp); PlayingMark(item.videoId) }
        Names(item)
    }
    MenuButton({ Actions.card(item) }, Modifier.size(36.dp), label = tr("More")) { SymbolIcon("ellipsis", 16.dp, tint = colors.secondary) }
}

/** One shelf of a page, in the shape YouTube says it has. */
@Composable
fun Shelf(shelf: HomeShelf, modifier: Modifier = Modifier, inset: Dp = 24.dp, preferSong: Boolean = false, hero: Boolean = false, title: String = shelf.title, onAll: (() -> Unit)? = null) {
    val stack = LocalStack.current
    val all: (() -> Unit)? = onAll ?: if (shelf.moreBrowseId != null || shelf.items.size > 5) ({ stack?.push { ShelfPage(shelf, title) } }) else null
    Column(modifier, Arrangement.spacedBy(Metrics.headingSpacing)) {
        Heading(title, Modifier.padding(horizontal = inset), shelf.subtitle, all)
        when {
            shelf.layout.equals("LIST", true) -> BoxWithConstraints {
                val wide = minOf(maxWidth * 0.88f, 400.dp)
                Sideways(inset, 12.dp) { items(shelf.items.chunked(4)) { column -> Column(Modifier.width(wide)) { for (item in column) ShelfSongRow(item, shelf.title) } } }
            }
            shelf.layout.equals("VIDEO", true) -> Sideways(inset) { items(shelf.items) { VideoCard(it, 264.dp, shelf.title) } }
            hero -> BoxWithConstraints { val side = minOf(maxWidth * 0.7f, 320.dp); Sideways(inset, 16.dp) { items(shelf.items) { HeroCard(it, side, shelf.title) } } }
            else -> Sideways(inset) { items(shelf.items) { if (it.isVideo) VideoCard(it, Metrics.shelfCard, shelf.title) else Card(it, preferSong = preferSong, context = shelf.title) } }
        }
    }
}

/** A song in a list: swiped, held or tapped. */
@Composable
fun SongRow(entry: QueueEntry, modifier: Modifier = Modifier, art: Boolean = true, number: Int? = null, playlist: String? = null, onRemoved: () -> Unit = {}, onPlay: () -> Unit) {
    val role = if (Player.current?.id == entry.id) if (Player.isBuffering) 2 else 1 else 0
    val liked = Likes.liked(entry)
    val next = Prefs.bool("swipe_to_play_next")
    SwipeRow(listOfNotNull(
        if (next) SwipeAction(tr("Play Next"), "text.line.first.and.arrowtriangle.forward", colors.orange) { Actions.next(entry) } else SwipeAction(tr("Queue"), "text.badge.plus", colors.accent) { Actions.queue(entry) },
        SwipeAction(tr(if (liked) "Unlike" else "Like"), if (liked) "star.fill" else "star", colors.pink) { Player.toggleLike(entry) },
        if (!entry.isLocal) SwipeAction(tr("Download"), "arrow.down.circle", colors.indigo) { Downloads.ask(entry) } else null,
    ), modifier) {
        Row(
            Modifier.fillMaxWidth().clip(rounded(Metrics.rowRadius)).background(if (role != 0) colors.label.copy(alpha = 0.08f) else Color.Transparent).held({ Actions.song(entry, playlist, onRemoved = onRemoved) }, onTap = onPlay).padding(horizontal = 8.dp, vertical = 5.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            if (art) Box(contentAlignment = Alignment.Center) { Cover(entry.thumbnailUrl, 44.dp, radius = 6.dp); if (role == 2) Spinner(18.dp, Color.White) }
            else Text(number?.toString().orEmpty(), Type.callout.digits, colors.secondary, Modifier.width(26.dp).padding(vertical = 10.dp), TextAlign.Center)
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(entry.title, if (role != 0) Type.body.semibold else Type.body, if (role != 0) colors.accent else colors.label, Modifier.weight(1f, false), lines = 1)
                    if (entry.isExplicit == true) ExplicitMark()
                    if (role != 0) PlayingBars(moving = Player.isPlaying)
                }
                if (entry.artist.isNotEmpty()) Text(entry.artist, Type.callout, colors.secondary, lines = 1)
            }
            DownloadMark(entry)
            entry.durationText?.takeIf { it.isNotEmpty() }?.let { Text(it, Type.callout.digits, colors.secondary) }
            if (liked) SymbolIcon("star.fill", 10.dp, tint = colors.secondary)
        }
    }
}

@Composable
fun DownloadMark(entry: QueueEntry) {
    when (val state = Downloads.state(entry)) {
        is Downloads.State.Running -> Ring(state.fraction)
        Downloads.State.Queued -> SymbolIcon("clock", 13.dp, tint = colors.secondary)
        is Downloads.State.Failed -> SymbolIcon("exclamationmark.circle", 14.dp, tint = colors.orange)
        null -> if (!entry.isLocal && Downloads.holds(entry)) SymbolIcon("arrow.down.circle.fill", 14.dp, tint = colors.secondary)
    }
}

/** How far something is, as a ring that closes. */
@Composable
fun Ring(fraction: Float, side: Dp = 16.dp) { val track = colors.fill; val ink = colors.accent; androidx.compose.foundation.Canvas(Modifier.size(side)) { val w = 2.2.dp.toPx(); val stroke = androidx.compose.ui.graphics.drawscope.Stroke(w, cap = androidx.compose.ui.graphics.StrokeCap.Round); val r = size.minDimension / 2 - w / 2; drawCircle(track, r, style = stroke); drawArc(ink, -90f, 360f * fraction.coerceIn(0.03f, 1f), false, center - androidx.compose.ui.geometry.Offset(r, r), androidx.compose.ui.geometry.Size(2 * r, 2 * r), style = stroke) } }

@Composable
fun SkeletonShelf(inset: Dp = 24.dp) = Column(verticalArrangement = Arrangement.spacedBy(Metrics.headingSpacing)) {
    Skeleton(Modifier.padding(horizontal = inset).size(140.dp, 22.dp), 6.dp)
    Row(Modifier.padding(start = inset), Arrangement.spacedBy(14.dp)) { repeat(3) { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Skeleton(Modifier.size(Metrics.shelfCard), 10.dp); Skeleton(Modifier.size(110.dp, 14.dp), 4.dp); Skeleton(Modifier.size(72.dp, 12.dp), 4.dp) } } }
}

/** A line on a quiet ground: sign in, an update. */
@Composable
fun SignInCard(modifier: Modifier = Modifier) = Row(modifier.fillMaxWidth().background(colors.fill.copy(alpha = colors.fill.alpha * 0.6f), rounded(14.dp)).padding(horizontal = 14.dp, vertical = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
    SymbolIcon("person.crop.circle", 17.dp, tint = colors.secondary)
    Text(tr("Sign in to YouTube Music"), Type.subheadline.semibold, modifier = Modifier.weight(1f), lines = 1, shrink = 0.8f)
    Pressable({ com.bitchord.app.data.Auth.loginPresented = true }, Modifier.height(30.dp).background(colors.accent.copy(alpha = 0.16f), CapsuleShape)) { Text(tr("Sign In"), Type.subheadline.semibold, colors.accent, Modifier.padding(horizontal = 14.dp)) }
}
