package com.bitchord.app.ui.player

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.bitchord.app.data.Haptic
import com.bitchord.app.data.Haptics
import com.bitchord.app.data.Look
import com.bitchord.app.data.PlayerSwitch
import com.bitchord.app.data.Prefs
import com.bitchord.app.player.LyricLoop
import com.bitchord.app.player.LyricWriting
import com.bitchord.app.player.Lyrics
import com.bitchord.app.player.LyricsTiming
import com.bitchord.app.player.Player
import com.bitchord.app.player.Power
import com.bitchord.app.player.Translator
import com.bitchord.app.ui.kit.CapsuleShape
import com.bitchord.app.ui.kit.LocalReduceMotion
import com.bitchord.app.ui.kit.MenuBlock
import com.bitchord.app.ui.kit.MenuRow
import com.bitchord.app.ui.kit.Motion
import com.bitchord.app.ui.kit.Pressable
import com.bitchord.app.ui.kit.SymbolIcon
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.artworkGlass
import com.bitchord.app.ui.kit.heavy
import com.bitchord.app.ui.kit.held
import com.bitchord.app.ui.kit.medium
import com.bitchord.app.ui.kit.rounded
import com.bitchord.app.ui.kit.semibold
import com.bitchord.app.ui.kit.tap
import com.bitchord.app.ui.kit.tr
import kotlinx.coroutines.delay

private val alphas = floatArrayOf(1f, 0.42f, 0.33f, 0.26f, 0.2f, 0.15f, 0.11f)
private val blurs = floatArrayOf(0f, 1.2f, 2f, 2.8f, 3.6f, 4.3f, 5f)
private val ramp = arrayOf(0f to 0f, 0.25f to 0.16f, 0.5f to 0.5f, 0.75f to 0.84f, 1f to 1f)

/** A page fades out at its top and its foot. */
fun ContentDrawScope.fadeEdges(top: Float, foot: Float) {
    if (top > 0) drawRect(Brush.verticalGradient(*ramp.map { it.first to Color.Black.copy(alpha = it.second) }.toTypedArray(), startY = 0f, endY = top), size = Size(size.width, top), blendMode = BlendMode.DstIn)
    if (foot > 0) drawRect(Brush.verticalGradient(*ramp.map { it.first to Color.Black.copy(alpha = it.second) }.toTypedArray(), startY = size.height, endY = size.height - foot), Offset(0f, size.height - foot), Size(size.width, foot), blendMode = BlendMode.DstIn)
}

private val leadStyle = Type.size(34f, leading = 34f * 1.21f).heavy
private val backingStyle = Type.size(23f, leading = 23f * 1.25f).heavy
private val leadLook = SungLook(0.45f, 3.dp, 0.62f, 6.dp, 30.dp, 900, true)
private val backingLook = SungLook(0.625f, 3.dp, 0f, 6.dp, 30.dp, 900, false)

/** What is picked to be shared; the player's ⋯ menu starts it. */
class LyricPicking {
    var on by mutableStateOf(false)
    var rows by mutableStateOf<Set<Int>>(emptySet())
    val active: Boolean get() = on || rows.isNotEmpty()
    fun toggle(row: LyricRow, all: List<LyricRow>) {
        Haptics.play(Haptic.Select)
        rows = if (row.id in rows) rows - row.id else if (rows.isEmpty() || rows.sumOf { all[it].lead.text.length } + row.lead.text.length <= 250) rows + row.id else rows
    }
    fun stop() { on = false; rows = emptySet() }
}

@Composable
fun LyricsPane(picking: LyricPicking, controlsUp: Boolean, onReveal: () -> Unit, onFocus: () -> Unit) {
    val song = Player.current
    LaunchedEffect(song?.id) { picking.stop() }
    val lines = Lyrics.lines
    val reveal by rememberUpdatedState(onReveal)
    Box(Modifier.fillMaxSize().then(if (!controlsUp && (Lyrics.loading || lines.isEmpty())) Modifier.tap { reveal() } else Modifier), contentAlignment = Alignment.Center) {
        when {
            song == null -> Text(tr("Play a song to see lyrics here."), Type.title3, Color.White.copy(alpha = 0.6f), align = TextAlign.Center)
            lines.isNotEmpty() -> Page(remember(lines) { LyricPage(lines) }, picking, controlsUp, onReveal, onFocus)
            Lyrics.loading || !Lyrics.looked -> LyricsSkeleton()
            else -> NoLyrics()
        }
    }
}

@Composable
private fun Page(page: LyricPage, picking: LyricPicking, controlsUp: Boolean, onReveal: () -> Unit, onFocus: () -> Unit) {
    val still = LocalReduceMotion.current
    val list = rememberLazyListState()
    var focus by remember(page) { mutableStateOf(page.focus(lyricMs())) }
    var reading by remember { mutableStateOf(false) }
    val playing = Player.isPlaying
    val timing = LyricsTiming.ms
    // Looks at the clock when the next line is due, not all the time.
    LaunchedEffect(page, playing, timing, Player.current?.id) {
        while (true) {
            val ms = lyricMs()
            focus = page.focus(ms)
            var wait = 250L
            if (playing) page.next(ms)?.let { val left = it - ms; wait = minOf(wait, maxOf(12, if (left > 60) left / 2 else left)) }
            delay(wait)
        }
    }
    val clock = rememberLyricClock(playing && page.synced)
    LaunchedEffect(playing, positionKey()) { if (!playing) (clock as? androidx.compose.runtime.MutableLongState)?.longValue = lyricMs() }

    val up by rememberUpdatedState(controlsUp); val reveal by rememberUpdatedState(onReveal); val hide by rememberUpdatedState(onFocus)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val height = constraints.maxHeight
        val anchor = 0.32f
        // The line being sung stands a third of the way down.
        suspend fun bring(row: Int, jump: Boolean) {
            val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == row }
            if (item == null || jump) {
                list.scrollToItem(row)
                val put = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == row } ?: return
                list.scrollBy(-(anchor * (height - put.size)) + (put.offset))
            } else list.animateScrollBy(item.offset - anchor * (height - item.size), if (still) Motion.easeInOut(0.25) else Motion.spring(0.68, 0.84))
        }
        LaunchedEffect(page, height) { if (page.synced) bring(focus.lead, true) }
        LaunchedEffect(focus.lead, reading) { if (!reading && page.synced) bring(focus.lead, false) }
        LaunchedEffect(list) {
            list.interactionSource.interactions.collect {
                when (it) { is DragInteraction.Start -> reading = true; is DragInteraction.Stop, is DragInteraction.Cancel -> Unit }
            }
        }
        LaunchedEffect(reading, list.isScrollInProgress) { if (reading && !list.isScrollInProgress) { delay(2_500); reading = false } }
        val subs = Translator.words?.let { words -> val sung = page.rows.filter { !it.gap }; if (words.size == sung.size) sung.zip(words).mapNotNull { (row, text) -> text?.let { row.id to it } }.toMap() else null }.orEmpty()
        val loop = Lyrics.loop
        LazyColumn(
            Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent { drawContent(); fadeEdges(48.dp.toPx(), (if (up) 120.dp else 60.dp).toPx()) }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(false, PointerEventPass.Initial); var moved = 0f; var told = false
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val at = event.changes.firstOrNull { it.id == down.id } ?: break
                            moved = at.position.y - down.position.y
                            if (!told && moved < -20.dp.toPx() && up) { told = true; hide() } else if (!told && moved > 20.dp.toPx() && !up) { told = true; reveal() }
                        } while (event.changes.any { it.pressed })
                    }
                },
            list, PaddingValues(start = 12.dp, end = 12.dp, top = 20.dp, bottom = with(androidx.compose.ui.platform.LocalDensity.current) { (height * 0.62f).toDp() }), verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            itemsIndexed(page.rows, key = { _, row -> row.id }, contentType = { _, row -> row.gap }) { _, row ->
                val target = if (row.timed) (row.timeMs + timing).coerceAtLeast(0) / 1000.0 else null
                // The line that was tapped is the one to go to, at once: the clock is only looked at now and then.
                val go: (Double) -> Unit = { focus = page.focus(row.timeMs + 1); reading = false; Player.seek(it) }
                if (row.gap) Gap(row, page, focus, clock, reading) { target?.let(go) }
                else Row(row, page, focus, clock, reading, subs[row.id], picking, loop?.line == row.id && loop.song == Player.current?.id, target, go)
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            AnimatedVisibility(loop != null && !picking.active, enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
                Pressable({ Lyrics.hold(null) }, Modifier.height(38.dp).artworkGlass(backdrop = false), scale = 0.96f, fade = 0.8f) {
                    Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        SymbolIcon("repeat.1", 15.dp, tint = Color.White); Text(tr("Repeating Line"), Type.subheadline.semibold, Color.White); SymbolIcon("xmark", 11.dp, tint = Color.White.copy(alpha = 0.6f))
                    }
                }
            }
            if (picking.active) ShareBar(page, picking)
            val status = Translator.status ?: if (Look.on(PlayerSwitch.LyricsCredit) && Lyrics.source != null) when (Lyrics.timing) {
                Lyrics.Timing.Analyzing -> tr("Lyrics by %@ · timing the words…", Lyrics.credit!!)
                Lyrics.Timing.Complete -> tr("Lyrics by %@ · timed by BitChord", Lyrics.credit!!)
                Lyrics.Timing.Partial -> tr("Lyrics by %@ · partly timed by BitChord", Lyrics.credit!!)
                else -> if (page.synced) tr("Lyrics by %@", Lyrics.credit!!) else tr("Lyrics by %@ · not synced", Lyrics.credit!!)
            } else null
            if (status != null && controlsUp) Text(status, Type.subheadline.medium, Color.White.copy(alpha = 0.72f), Modifier.fillMaxWidth().padding(horizontal = 24.dp).tap { PlayerSheets.lyricsSource() })
        }
    }
}

/** Changes when the place in the song jumps while it stands still. */
private fun positionKey() = Player.positionSecond.toLong()

@Composable
private fun Row(row: LyricRow, page: LyricPage, focus: LyricFocusState, clock: State<Long>, reading: Boolean, sub: String?, picking: LyricPicking, looped: Boolean, target: Double?, seek: (Double) -> Unit) {
    val still = LocalReduceMotion.current
    val active = row.id in focus.active
    val distance = kotlin.math.abs(row.id - focus.lead)
    val step = if (still || !page.synced || !Look.on(PlayerSwitch.Cascade)) 0 else (row.id - focus.lead).coerceIn(0, 6)
    val alphaTo = when { !page.synced -> 0.95f; active || reading -> 1f; !row.timed -> 0.9f; else -> alphas[distance.coerceIn(1, alphas.size - 1)] }
    val blurTo = if (!page.synced || active || reading || !row.timed || Build.VERSION.SDK_INT < 31 || !Prefs.bool("lyrics_blur", true) || Power.low) 0f else blurs[distance.coerceAtMost(blurs.size - 1)]
    val scaleTo = if (page.synced && row.timed && !active) 0.95f else 1f
    val wait = (step * 45).toLong()
    val alpha by delayed(alphaTo, wait); val scale by delayed(scaleTo, wait); val blur by delayed(blurTo, wait); val drop by delayed(step * 10f, wait)
    val fill by animateFloatAsState(if (row.id in picking.rows) 0.16f else if (looped) 0.1f else if (picking.active) 0.05f else 0f, label = "picked")
    val end = row.secondVoice
    CompositionLocalProvider(LocalLayoutDirection provides if (row.rightToLeft) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        val right = end != row.rightToLeft
        Column(
            Modifier.fillMaxWidth().graphicsLayer {
                this.alpha = alpha; scaleX = scale; scaleY = scale; translationY = drop.dp.toPx(); transformOrigin = TransformOrigin(if (right) 1f else 0f, 0.5f)
                renderEffect = if (blur > 0.15f && Build.VERSION.SDK_INT >= 31) RenderEffect.createBlurEffect(blur.dp.toPx(), blur.dp.toPx(), Shader.TileMode.DECAL).asComposeRenderEffect() else null
            }.clip(rounded(10.dp)).background(Color.White.copy(alpha = fill))
                .held({ held(row, page, picking, looped) }, dark = true) { if (picking.active) picking.toggle(row, page.rows) else target?.let { Haptics.play(Haptic.Select); seek(it) } }
                .padding(start = if (page.duet && end) 54.dp else 10.dp, end = if (page.duet && !end) 54.dp else 10.dp).padding(vertical = 8.dp),
            Arrangement.spacedBy(2.dp),
        ) {
            val align = if (end) TextAlign.End else TextAlign.Start
            SungLine(row.lead, remember(align) { leadStyle.copy(textAlign = align) }, leadLook, active && page.synced, clock, Modifier.fillMaxWidth())
            row.backing?.let { Box(Modifier.graphicsLayer { this.alpha = 0.72f }) { SungLine(it, remember(align) { backingStyle.copy(textAlign = align) }, backingLook, active && page.synced, clock, Modifier.fillMaxWidth()) } }
            AnimatedVisibility(sub != null) { Text(sub.orEmpty(), Type.size(18.7f).semibold, Color.White.copy(alpha = 0.72f), Modifier.fillMaxWidth().padding(top = 2.dp), align) }
        }
    }
}

private fun held(row: LyricRow, page: LyricPage, picking: LyricPicking, looped: Boolean): List<MenuBlock> {
    val loop = if (page.synced && row.timed) LyricLoop.of(Player.current?.id.orEmpty(), row.id, row.timeMs, row.untilMs, LyricsTiming.ms.toLong(), Player.duration) else null
    return listOf(MenuBlock(listOfNotNull(
        if (loop != null || looped) MenuRow(tr(if (looped) "Stop Repeating" else "Repeat Line"), if (looped) "repeat.1.circle.fill" else "repeat.1") { Lyrics.hold(if (looped) null else loop) } else null,
        MenuRow(tr(if (row.id in picking.rows) "Remove from Share" else "Add to Share"), "quote.bubble") { picking.toggle(row, page.rows) },
    )))
}

/** Follows [target] after [wait]: the lines below set off one after the other. */
@Composable
private fun delayed(target: Float, wait: Long): State<Float> {
    val value = remember { Animatable(target) }
    val still = LocalReduceMotion.current
    LaunchedEffect(target) { if (value.value != target) { if (wait > 0) delay(wait); value.animateTo(target, if (still) Motion.easeInOut(0.25) else Motion.spring(0.68, 0.84)) } }
    return value.asState()
}

@Composable
private fun Gap(row: LyricRow, page: LyricPage, focus: LyricFocusState, clock: State<Long>, reading: Boolean, onTap: () -> Unit) {
    if (!page.synced) return Spacer(Modifier.height(14.dp))
    val still = LocalReduceMotion.current
    val ahead = row.id > focus.lead
    val playing = ahead && focus.gap == row.id
    val open = playing || ahead && Look.on(PlayerSwitch.DotsAhead) && row.id > (focus.active.lastOrNull() ?: (focus.lead - 1))
    val height by animateDpAsState(if (open) 49.dp else 0.dp, if (still) Motion.easeInOut(0.25) else if (open) Motion.smooth(0.8) else Motion.spring(0.68, 0.84), label = "gap")
    val distance = kotlin.math.abs(row.id - focus.lead)
    val step = if (still || !Look.on(PlayerSwitch.Cascade)) 0 else (row.id - focus.lead).coerceIn(0, 6)
    val alpha by delayed(if (playing || reading) 1f else alphas[distance.coerceIn(1, alphas.size - 1)], step * 45L)
    val drop by delayed(step * 10f, step * 45L)
    Box(Modifier.fillMaxWidth().height(height.coerceAtLeast(0.dp)).clipToBounds().tap(onTap = onTap).padding(horizontal = 10.dp).graphicsLayer { this.alpha = alpha; translationY = drop.dp.toPx() }, contentAlignment = Alignment.CenterStart) {
        AnimatedVisibility(open && !playing, enter = fadeIn(), exit = fadeOut()) { Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) { repeat(3) { Box(Modifier.size(13.dp).background(Color.White.copy(alpha = 0.7f), CapsuleShape)) } } }
        AnimatedVisibility(playing, enter = fadeIn(), exit = fadeOut()) { SungDots(row.timeMs, row.untilMs, clock) }
    }
}

private val verses = listOf(listOf(0.86f, 0.48f), listOf(0.94f), listOf(0.78f, 0.9f, 0.36f), listOf(0.62f), listOf(0.9f, 0.55f), listOf(0.82f, 0.44f), listOf(0.7f))

/** Bars where the words will be, with a light passing over them. */
@Composable
private fun LyricsSkeleton() {
    val still = LocalReduceMotion.current
    val at = if (still) null else rememberInfiniteTransition(label = "lyrics").animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "sweep")
    Box(Modifier.fillMaxSize().padding(horizontal = 24.dp).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        val u = 34.dp.toPx(); var y = 20.dp.toPx()
        val band = size.width * 0.5f; val x = -band + (size.width + band) * (at?.value ?: 0f)
        val brush = if (still) Brush.horizontalGradient(listOf(Color.White.copy(alpha = 0.12f), Color.White.copy(alpha = 0.12f)))
        else Brush.horizontalGradient(listOf(Color.White.copy(alpha = 0.12f), Color.White.copy(alpha = 0.3f), Color.White.copy(alpha = 0.12f)), x, x + band)
        var i = 0
        while (y < size.height) { for (wide in verses[i % verses.size]) { drawRoundRect(brush, Offset(0f, y), Size(size.width * wide, u * 0.8f), androidx.compose.ui.geometry.CornerRadius(6.dp.toPx())); y += u * 1.16f }; y += u * 0.39f; i++ }
        fadeEdges(20.dp.toPx(), 44.dp.toPx())
    })
}

@Composable
fun GlassPill(title: String, symbol: String? = null, onTap: () -> Unit) = Pressable(onTap, Modifier.height(36.dp).artworkGlass(backdrop = false), scale = 0.96f, fade = 0.8f) {
    Row(Modifier.padding(horizontal = 18.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) { symbol?.let { SymbolIcon(it, 14.dp, tint = Color.White) }; Text(title, Type.subheadline.semibold, Color.White, lines = 1) }
}

@Composable
private fun NoLyrics() {
    Column(Modifier.padding(horizontal = 24.dp), Arrangement.spacedBy(18.dp), Alignment.CenterHorizontally) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            SymbolIcon("quote.bubble", 40.dp, tint = Color.White.copy(alpha = 0.35f))
            Text(tr("No lyrics for this track"), Type.title3.semibold, Color.White.copy(alpha = 0.75f), align = TextAlign.Center)
        }
        GlassPill(tr("Choose a Source…")) { PlayerSheets.lyricsSource() }
        val state = LyricWriting.state(Player.current?.id)
        val faint = Color.White.copy(alpha = 0.6f)
        val write = { val song = Player.current; if (song != null) { if (LyricWriting.ready) LyricWriting.write(song) else PlayerSheets.lyricWriting() } }
        when (state) {
            is LyricWriting.State.Writing -> {
                Box(Modifier.width(180.dp).height(4.dp).clip(CapsuleShape).background(Color.White.copy(alpha = 0.2f))) { Box(Modifier.fillMaxWidth(state.progress.coerceIn(0f, 1f)).height(4.dp).background(Color.White)) }
                Text(tr(if (state.reading) "Checking the words… %@" else "Listening to the song… %@", "${(state.progress * 100).toInt()}%"), Type.footnote, faint)
                GlassPill(tr("Stop"), onTap = LyricWriting::stop)
            }
            LyricWriting.State.NothingSung -> Text(tr("Nobody was heard singing."), Type.footnote, faint)
            is LyricWriting.State.Failed -> { Text(state.reason, Type.footnote, faint, align = TextAlign.Center); Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { GlassPill(tr("Try Again"), onTap = write); GlassPill(tr("Settings")) { PlayerSheets.lyricWriting() } } }
            LyricWriting.State.Idle -> GlassPill(tr("Write Them from the Song"), onTap = write)
        }
    }
}

@Composable
private fun ShareBar(page: LyricPage, picking: LyricPicking) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(46.dp).artworkGlass(backdrop = false).padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        val count = picking.rows.sumOf { page.rows.getOrNull(it)?.lead?.text?.length ?: 0 }
        Text(if (picking.rows.isEmpty()) tr("Pick lines to share") else tr("%lld/%lld characters", count, 250), Type.subheadline.medium, Color.White.copy(alpha = 0.8f), Modifier.weight(1f), lines = 1)
        if (picking.rows.isNotEmpty()) Pressable({ PlayerSheets.shareLyrics(picking.rows.sorted().mapNotNull { page.rows.getOrNull(it) }) }) { Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { SymbolIcon("square.and.arrow.up", 14.dp, tint = Color.White); Text(tr("Share"), Type.subheadline.semibold, Color.White) } }
        Text(tr("Done"), Type.subheadline.semibold, Color.White, Modifier.tap { picking.stop() })
    }
}

/** The line being sung, small, over the player's controls. */
@Composable
fun LyricStrip(modifier: Modifier = Modifier) {
    val still = LocalReduceMotion.current
    val lines = Lyrics.lines
    val page = remember(lines) { LyricPage(lines) }
    var focus by remember(page) { mutableStateOf(page.focus(lyricMs())) }
    val playing = Player.isPlaying; val timing = LyricsTiming.ms
    LaunchedEffect(page, playing, timing) {
        while (page.synced) {
            val ms = lyricMs(); focus = page.focus(ms); var wait = 250L
            if (playing) page.next(ms)?.let { val left = it - ms; wait = minOf(wait, maxOf(12, if (left > 60) left / 2 else left)) }
            delay(wait)
        }
    }
    val clock = rememberLyricClock(playing && page.synced && (focus.gap != null || page.rows.getOrNull(focus.lead)?.lead?.words?.isNotEmpty() == true))
    val style = Type.size(15f, leading = 20f).semibold
    Box(modifier.fillMaxWidth().height(40.dp), contentAlignment = Alignment.CenterStart) {
        if (lines.isEmpty() || !page.synced) {
            Text(if (Lyrics.loading) tr("Looking for lyrics…") else if (Player.current == null) "" else if (Lyrics.looked && lines.isEmpty()) tr("No lyrics for this track") else tr("Lyrics off"), Type.footnote.medium, Color.White.copy(alpha = if (Lyrics.loading) 0.5f else 0.4f), lines = 1)
            return@Box
        }
        val gap = focus.gap
        val shown = if (gap != null) -gap - 1 else if (focus.active.isNotEmpty()) focus.active.first() * 2 + 1 else focus.lead * 2
        androidx.compose.animation.AnimatedContent(shown, Modifier.fillMaxWidth(), transitionSpec = {
            val move = if (still) 0 else 1
            androidx.compose.animation.ContentTransform(fadeIn(Motion.smooth(0.45)) + slideInVertically(Motion.smooth(0.45)) { it / 3 * move }, fadeOut(Motion.smooth(0.3)) + slideOutVertically(Motion.smooth(0.45)) { -it / 3 * move }, sizeTransform = null)
        }, contentAlignment = Alignment.CenterStart, label = "strip") { which ->
            val row = page.rows.getOrNull(if (which < 0) -which - 1 else which / 2) ?: return@AnimatedContent
            Box(Modifier.fillMaxWidth().height(40.dp), contentAlignment = if (row.rightToLeft) Alignment.CenterEnd else Alignment.CenterStart) {
                if (which < 0) SungDots(row.timeMs, row.untilMs, clock, 6.dp, 5.dp, appears = true)
                else {
                    val text = remember(row) { row.backing?.let { back -> SungText(row.lead.text + " " + back.text, if (row.lead.words.isEmpty()) emptyList() else row.lead.words + back.words.map { SungWord(it.from + row.lead.text.length + 1, it.to + row.lead.text.length + 1, it.startMs, it.endMs) }) } ?: row.lead }
                    val lit = which % 2 == 1
                    SungLine(text, style, stripLook, lit && row.timed && text.words.isNotEmpty(), clock, Modifier.fillMaxWidth(), Color.White.copy(alpha = if (lit) 0.92f else 0.38f), 2)
                }
            }
        }
    }
}
private val stripLook = SungLook(0.4f, 1.5.dp, 0.5f, 3.dp, 16.dp, 700, false, 0.45f)
