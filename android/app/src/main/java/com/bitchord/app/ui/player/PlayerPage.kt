package com.bitchord.app.ui.player

import android.os.Build
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.asDrawable
import coil3.request.SuccessResult
import coil3.toBitmap
import com.bitchord.app.data.FeaturePlace
import com.bitchord.app.data.Haptic
import com.bitchord.app.data.Haptics
import com.bitchord.app.data.Look
import com.bitchord.app.data.PlayerFeature
import com.bitchord.app.data.PlayerSwitch
import com.bitchord.app.data.Prefs
import com.bitchord.app.player.MovingCovers
import com.bitchord.app.player.MusicVideo
import com.bitchord.app.player.Player
import com.bitchord.app.player.QueueEntry
import com.bitchord.app.player.Route
import com.bitchord.app.ui.kit.CapsuleShape
import com.bitchord.app.ui.kit.ColorScheme
import com.bitchord.app.ui.kit.ExplicitMark
import com.bitchord.app.ui.kit.Glyph
import com.bitchord.app.ui.kit.LocalReduceMotion
import com.bitchord.app.ui.kit.Menus
import com.bitchord.app.ui.kit.Motion
import com.bitchord.app.ui.kit.MovingPicture
import com.bitchord.app.ui.kit.Pictures
import com.bitchord.app.ui.kit.Sheets
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.artworkGlass
import com.bitchord.app.ui.kit.bold
import com.bitchord.app.ui.kit.medium
import com.bitchord.app.ui.kit.semibold
import com.bitchord.app.ui.kit.systemBottom
import com.bitchord.app.ui.kit.systemTop
import com.bitchord.app.ui.kit.tap
import com.bitchord.app.ui.kit.tr
import com.bitchord.app.ui.root.Navigation
import com.bitchord.app.ui.root.Pages
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

enum class Pane { Main, Lyrics, Queue }

/** Where the small player stands, and how far it has grown into the large one. */
object PlayerMove {
    var pill by mutableStateOf(Rect.Zero)
    var pillCover by mutableStateOf(Rect.Zero)
    /** 0 is the small player, 1 the large. */
    val at = Animatable(0f)
    val moving: Boolean get() = at.value > 0f
}

private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t
private fun smooth(a: Float, b: Float, x: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }

/** A page seen through a window that grows from the small player to the whole screen. */
private class Window(val height: Float, val radius: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rounded(androidx.compose.ui.geometry.RoundRect(0f, 0f, size.width, height, androidx.compose.ui.geometry.CornerRadius(radius)))
}

@Composable
fun PlayerOverlay() {
    val at = PlayerMove.at
    val wanted = Navigation.player
    val still = LocalReduceMotion.current
    LaunchedEffect(wanted) {
        if (wanted) at.animateTo(1f, if (still) Motion.easeInOut(0.2) else Motion.spring(0.44, 0.92, 0.0005f)) else at.animateTo(0f, if (still) Motion.easeInOut(0.2) else Motion.spring(0.4, 0.96, 0.0005f))
    }
    val shown by remember { derivedStateOf { at.value > 0f } }
    if (!shown && !wanted) return
    val scope = rememberCoroutineScope()
    PredictiveBackHandler(wanted && Sheets.open.isEmpty() && Menus.open == null) { progress ->
        try { progress.collect { scope.launch { at.snapTo(1 - 0.22f * it.progress) } }; Navigation.player = false } catch (e: CancellationException) { scope.launch { at.animateTo(1f, Motion.spring(0.34, 0.9)) }; throw e }
    }
    ColorScheme(true) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val whole = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
            val density = LocalDensity.current
            val corner = with(density) { 48.dp.toPx() }
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = 0.35f * at.value }.background(Color.Black))
            fun window(): Rect { val pill = PlayerMove.pill.takeIf { it.width > 0 } ?: Rect(0f, whole.height, whole.width, whole.height + 1); return lerp(pill, Rect(Offset.Zero, whole), at.value) }
            val frame = Modifier.graphicsLayer {
                val now = window(); val by = now.width / whole.width
                transformOrigin = TransformOrigin(0f, 0f); scaleX = by; scaleY = by; translationX = now.left; translationY = now.top
                clip = true; shape = Window(now.height / by, mix(now.height / 2, corner, smooth(0f, 0.5f, at.value)) / by * if (at.value >= 1f) 0f else 1f)
            }
            // Pulled down from the top of a list, or from anywhere without one, the player shrinks back under the finger.
            fun pull(amount: Float) = scope.launch { at.snapTo((at.value - amount / whole.height * 0.95f).coerceIn(0.05f, 1f)) }
            fun letGo(speed: Float) { if (at.value < 0.8f || speed > 900) { Haptics.play(Haptic.Tap); Navigation.player = false } else scope.launch { at.animateTo(1f, Motion.spring(0.36, 0.86), -speed / whole.height) } }
            val nested = remember {
                object : NestedScrollConnection {
                    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset = if (source == NestedScrollSource.UserInput && at.value < 1f && available.y < 0) { pull(available.y); available } else Offset.Zero
                    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset = if (source == NestedScrollSource.UserInput && available.y > 0) { pull(available.y); available } else Offset.Zero
                    override suspend fun onPreFling(available: Velocity): Velocity { if (at.value >= 1f) return Velocity.Zero; letGo(available.y); return available }
                }
            }
            val state = remember { PlayerState() }
            LaunchedEffect(wanted) { if (wanted) Navigation.pane?.let { state.pane = Pane.valueOf(it); Navigation.pane = null } }
            Box(Modifier.fillMaxSize().nestedScroll(nested).draggable(rememberDraggableState { if (at.value < 1f || it > 0) pull(it) else state.swipe += it }, Orientation.Vertical, onDragStarted = { state.swipe = 0f }, onDragStopped = {
                if (at.value < 1f) letGo(it) else if (state.pane == Pane.Main && state.swipe < with(density) { -60.dp.toPx() }) { Haptics.play(Haptic.Expand); state.show(Pane.Queue) }
            })) { PlayerPage(state, frame, whole) }
        }
    }
}

class PlayerState {
    var pane by mutableStateOf(when (Prefs.string("last_player_screen")) { "LYRICS" -> Pane.Lyrics; "QUEUE" -> Pane.Queue; else -> Pane.Main })
    var controls by mutableStateOf(true)
    var queueControls by mutableStateOf(true)
    var touched by mutableLongStateOf(System.currentTimeMillis())
    var holding = false
    var swipe = 0f
    val picking = LyricPicking()

    fun show(to: Pane) {
        pane = to; controls = true; queueControls = true; touched = System.currentTimeMillis()
        Prefs.put("last_player_screen", when (to) { Pane.Lyrics -> "LYRICS"; Pane.Queue -> "QUEUE"; Pane.Main -> "MAIN" })
    }
}

@Composable
private fun PlayerPage(state: PlayerState, frame: Modifier, whole: Size) {
    val density = LocalDensity.current
    val still = LocalReduceMotion.current
    val song = Player.current
    val top = systemTop()
    val wide = whole.width > whole.height && whole.width >= with(density) { 560.dp.toPx() }
    val pane = state.pane
    val hero = !wide && Prefs.bool("full_bleed_artwork", true) && whole.width <= with(density) { 620.dp.toPx() }
    var stage by remember { mutableStateOf(IntSize.Zero) }
    val inset = with(density) { top.toPx() }
    val margin = with(density) { 24.dp.toPx() }
    val tools = PlayerTools(pane, state::show, state.picking)

    if (Prefs.bool("keep_screen_on")) { val view = LocalView.current; DisposableEffect(view) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } } }

    // Where the cover rests on the main page, and beside the title when the words or the queue are open.
    val side = if (hero) whole.width else if (wide) minOf(whole.width / 2 - margin * 2, whole.height - inset - with(density) { 110.dp.toPx() }) else maxOf(with(density) { 56.dp.toPx() }, minOf(whole.width - 2 * margin, stage.height - with(density) { 32.dp.toPx() }))
    val rest = if (hero) Rect(Offset(0f, inset), Size(side, side)) else if (wide) Rect(Offset((whole.width / 2 - side) / 2, inset + margin), Size(side, side))
    else Rect(Offset((whole.width - side) / 2, inset + with(density) { 12.dp.toPx() }), Size(side, side))
    val small = with(density) { Rect(Offset(margin, inset + 22.dp.toPx()), Size(56.dp.toPx(), 56.dp.toPx())) }
    val docked = !wide && pane != Pane.Main
    val dock by animateFloatAsState(if (docked) 1f else 0f, if (still) Motion.easeInOut(0.2) else Motion.smooth(0.44), label = "dock")

    val film by animateFloatAsState(if (hero && pane == Pane.Main && MusicVideo.wanted && MusicVideo.shown) 1f else 0f, Motion.easeInOut(if (still) 0.2 else 0.35), label = "behind")
    Box(Modifier.fillMaxSize().then(frame)) { PlayerBackdrop(song, pane != Pane.Main || wide, if (hero) inset + side else inset + side * 0.6f, hero, pane == Pane.Lyrics) { film } }
    PlayerCover(song, rest, small, { dock }, hero, side, frame, inset)

    // Touched, the controls over the words stay; left alone for five seconds, they go.
    LaunchedEffect(pane, state.controls, Player.isPlaying, state.touched) {
        if (pane != Pane.Lyrics || !state.controls || !Player.isPlaying || Look.on(PlayerSwitch.ControlsStay)) return@LaunchedEffect
        delay(5_000)
        while (state.holding || Menus.open != null || Sheets.open.isNotEmpty() || state.picking.active || Player.mixing) delay(500)
        state.controls = false
    }
    Box(Modifier.fillMaxSize().then(frame).graphicsLayer { alpha = smooth(0.35f, 0.85f, PlayerMove.at.value) }.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(false, PointerEventPass.Initial); state.holding = true
            do { val event = awaitPointerEvent(PointerEventPass.Initial) } while (event.changes.any { it.pressed })
            state.holding = false; state.touched = System.currentTimeMillis()
        }
    }) {
        if (wide) WidePlayer(state, tools, side, rest, top) else Column(Modifier.fillMaxSize().padding(top = top)) {
            Box(Modifier.weight(1f).fillMaxWidth().onSizeChanged { stage = it }) {
                AnimatedContent(pane, transitionSpec = {
                    val shift = with(density) { 48.dp.roundToPx() }
                    ContentTransform(fadeIn(Motion.smooth(0.4)) + if (still) fadeIn() else slideInVertically(Motion.smooth(0.44)) { shift }, fadeOut(Motion.easeOut(0.16)), sizeTransform = null)
                }, label = "pane") { which ->
                    when (which) {
                        Pane.Main -> Main(hero, Modifier.fillMaxSize())
                        Pane.Lyrics -> Column(Modifier.fillMaxSize()) { PaneHeader(state, tools); LyricsPane(state.picking, state.controls, { state.controls = true; state.touched = System.currentTimeMillis() }, { if (!Look.on(PlayerSwitch.ControlsStay)) state.controls = false }) }
                        Pane.Queue -> QueuePane({ PaneHeader(state, tools) }, { state.queueControls = false }, { state.queueControls = true })
                    }
                }
            }
            val deck = when (pane) { Pane.Lyrics -> state.controls; Pane.Queue -> state.queueControls || Player.mixing; Pane.Main -> true }
            AnimatedVisibility(deck, enter = expandVertically(Motion.smooth(0.42)) + slideInVertically(Motion.smooth(0.42)) { it } + fadeIn(), exit = shrinkVertically(Motion.smooth(0.42)) + slideOutVertically(Motion.smooth(0.42)) { it } + fadeOut()) { Deck(state, tools) }
        }
        Box(Modifier.align(Alignment.TopCenter).padding(top = top).size(80.dp, 20.dp).tap(label = tr("Close")) { Navigation.player = false }, contentAlignment = Alignment.Center) { Box(Modifier.size(42.dp, 5.dp).background(Color.White.copy(alpha = 0.45f), CapsuleShape)) }
    }
}

/** What stands on the cover. */
@Composable
private fun Main(hero: Boolean, modifier: Modifier) = Box(modifier) {
    if (Look.place(PlayerFeature.PlayingFrom) == FeaturePlace.Player) originCaption()?.let { text ->
        val glass = Look.style == com.bitchord.app.data.ButtonStyle.Glass || Look.style == com.bitchord.app.data.ButtonStyle.Bubbles
        Box(Modifier.align(Alignment.TopCenter).padding(top = if (hero) 26.dp else 16.dp, start = 40.dp, end = 40.dp).then(if (glass) Modifier.height(26.dp).artworkGlass(backdrop = false).padding(horizontal = 12.dp) else Modifier), contentAlignment = Alignment.Center) {
            Text(text, Type.footnote.semibold, Color.White.copy(alpha = 0.92f), lines = 1)
        }
    }
    BestPartPill(Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp))
}

/** From the shape of the cover to that of a film. */
private class Film(val film: Size, val up: Float, val from: Float, val to: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val w = mix(size.width, film.width, up); val h = mix(size.height, film.height, up)
        return Outline.Rounded(androidx.compose.ui.geometry.RoundRect((size.width - w) / 2, (size.height - h) / 2, (size.width + w) / 2, (size.height + h) / 2, androidx.compose.ui.geometry.CornerRadius(mix(from, to, up))))
    }
}

/**
 * The cover, the same one everywhere: it grows out of the small player, fills
 * the width of the page, and shrinks into its place beside the title.
 */
@Composable
private fun PlayerCover(song: QueueEntry?, rest: Rect, small: Rect, dock: () -> Float, hero: Boolean, side: Float, frame: Modifier, inset: Float) {
    val density = LocalDensity.current
    val still = LocalReduceMotion.current
    val context = LocalContext.current
    val layers = remember { Layers<Pair<String, ImageBitmap?>>() }
    LaunchedEffect(Backdrops.key(song)) {
        val key = Backdrops.key(song) ?: "none"
        if (layers.all.lastOrNull()?.item?.first == key) return@LaunchedEffect
        val url = song?.thumbnailUrl
        suspend fun load(pixels: Int) = url?.let { (SingletonImageLoader.get(context).execute(Pictures.request(context, it, pixels)) as? SuccessResult)?.image?.toBitmap()?.asImageBitmap() }
        val fine = side.toInt().coerceIn(400, 1200)
        // The small player's copy is there already; the sharp one takes its place a moment later.
        if (layers.all.isEmpty()) layers.bring(key to load(120), true)
        val sharp = withTimeoutOrNull(4_000) { load(fine) } ?: load(120)
        if (layers.all.lastOrNull()?.item?.first == key) layers.all[layers.all.size - 1] = Layers.Layer(key to sharp).also { it.alpha.snapTo(1f) } else layers.bring(key to sharp, still)
    }
    val beat by animateFloatAsState(if (hero || Player.isPlaying || Player.isBuffering) 1f else 0.86f, if (still) Motion.easeOut(0.2) else Motion.spring(0.85, 0.75), label = "sleeve")
    val sizeDp = with(density) { rest.width.toDp() }
    val at = PlayerMove.at
    // The music video takes the cover's place on the main page, in its own shape.
    val room = LocalConfiguration.current.screenWidthDp * density.density - with(density) { 24.dp.toPx() }
    val clear by remember { derivedStateOf { dock() < 0.02f && at.value >= 0.98f } }
    val wanted = MusicVideo.wanted && clear && !MusicVideo.large && !VideoWindow.open
    if (wanted) Watching()
    val film = pictureSize(side, if (hero || rest.left < rest.width) room else rest.width)
    val up by animateFloatAsState(if (wanted && MusicVideo.shown) 1f else 0f, if (still) Motion.easeInOut(0.2) else Motion.spring(0.5, 0.88), label = "film")
    fun place(): Rect {
        val d = dock()
        val home = if (hero || d > 0f && beat >= 1f) rest else rest.inflate(-(rest.width * (1 - beat) * (1 - up)) / 2)
        val here = lerp(home, small, d)
        val open = at.value
        return if (open >= 1f || PlayerMove.pillCover.width <= 0) here else lerp(PlayerMove.pillCover, here, open)
    }
    if (rest.width <= 0) return
    Box(
        Modifier.size(sizeDp).graphicsLayer {
            val now = place(); val by = now.width / rest.width; val d = dock(); val open = at.value
            transformOrigin = TransformOrigin(0f, 0f); scaleX = by; scaleY = by; translationX = now.left; translationY = now.top
            val full = if (hero) 0f else 12.dp.toPx()
            val radius = mix(8.dp.toPx(), mix(full, 8.dp.toPx(), d), open).let { if (hero && d == 0f) mix(8.dp.toPx(), 0f, smooth(0.6f, 1f, open)) else it }
            clip = true; shape = if (up <= 0f) androidx.compose.foundation.shape.RoundedCornerShape(radius / by) else Film(film, up, radius / by, 12.dp.toPx() / by)
            if (!hero && open >= 1f && Build.VERSION.SDK_INT >= 28) { shadowElevation = 18.dp.toPx() * (1 - d); ambientShadowColor = Color.Black; spotShadowColor = Color.Black }
            compositingStrategy = if (hero && d < 1f && up < 1f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
        }.drawWithContent {
            drawContent()
            // At rest on the main page its foot melts into the colours below.
            if (hero) {
                val melt = (1 - dock()) * smooth(0.55f, 1f, at.value) * (1 - up)
                if (melt > 0f) {
                    drawRect(Brush.verticalGradient(0f to Color.Black, 0.58f to Color.Black, 1f to Color.Black.copy(alpha = 1 - melt)), blendMode = BlendMode.DstIn)
                    drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.45f to Color.Black.copy(alpha = 0.14f * melt), 0.78f to Color.Black.copy(alpha = 0.32f * melt), 1f to Color.Black.copy(alpha = 0.5f * melt), startY = size.height * 0.62f, endY = size.height), Offset(0f, size.height * 0.62f), Size(size.width, size.height * 0.38f))
                }
            }
        }.tap(!clear && dock() > 0.5f) { Haptics.play(Haptic.Tap); Navigation.pane = null; PlayerPaneBack.tell() },
    ) {
        Box(Modifier.fillMaxSize().background(Color(0xFF2C2C2E)), contentAlignment = Alignment.Center) { Glyph("bch-music-note", sizeDp * 0.4f, tint = Color.White.copy(alpha = 0.4f)) }
        for (layer in layers.all) layer.item.second?.let { Image(it, null, Modifier.fillMaxSize().graphicsLayer { alpha = layer.alpha.value }, contentScale = ContentScale.Crop, filterQuality = FilterQuality.Medium) }
        val clip = MovingCovers.clip.takeIf { clear }
        MovingPicture(if (hero) clip?.url else clip?.square, clip?.fallbackUrl, Player.isPlaying && up == 0f, Modifier.fillMaxSize(), side.toInt().coerceAtMost(1080))
        if (up > 0f && MusicVideo.shown && !hero) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = up)))
        if (wanted) with(density) { Box(Modifier.align(Alignment.Center).requiredSize(film.width.toDp(), film.height.toDp())) { VideoCard() } }
    }
    if (hero) Crown(song, inset, rest.width) { (1 - smooth(0f, 0.25f, dock())) * smooth(0.9f, 1f, at.value) * (1 - up) }
}

/** The cover is in front of the page it goes back to. */
object PlayerPaneBack { var tell: () -> Unit = {} }

/** The top of the cover mirrored behind the status bar, out of focus, so that the picture has no edge. */
@Composable
private fun Crown(song: QueueEntry?, inset: Float, width: Float, alpha: () -> Float) {
    val layers = rememberBackdrops(song)
    Canvas(Modifier.fillMaxSize()) {
        val seen = alpha()
        if (seen <= 0f || inset <= 0f) return@Canvas
        val over = 38.dp.toPx()
        for (layer in layers.all) {
            val soft = layer.item.soft; val a = layer.alpha.value * seen; val by = soft.width / width
            val rows = (inset * by).toInt().coerceIn(1, soft.height)
            drawContext.canvas.save(); drawContext.canvas.translate(0f, inset); drawContext.canvas.scale(1f, -1f)
            drawImage(soft, IntOffset.Zero, IntSize(soft.width, rows), IntOffset.Zero, IntSize(width.toInt() + 1, inset.toInt() + 1), a, filterQuality = FilterQuality.Medium)
            drawContext.canvas.restore()
            val steps = 12
            for (i in 0 until steps) {
                val y = over * i / steps; val from = (y * by).toInt()
                drawImage(soft, IntOffset(0, from), IntSize(soft.width, maxOf(1, (over / steps * by).toInt() + 1)), IntOffset(0, (inset + y).toInt()), IntSize(width.toInt() + 1, (over / steps).toInt() + 1), a * (1 - (i + 0.5f) / steps), filterQuality = FilterQuality.Medium)
            }
        }
        drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.33f * seen), Color.Transparent), 0f, inset + over), size = Size(width, inset + over))
    }
}

@Composable
private fun PaneHeader(state: PlayerState, tools: PlayerTools) {
    PlayerPaneBack.tell = { state.show(Pane.Main) }
    val song = Player.current
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 22.dp, bottom = 4.dp).height(56.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Spacer(Modifier.size(56.dp))
        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) { Text(song?.title ?: tr("Nothing playing"), Type.headline, Color.White, Modifier.weight(1f, false), lines = 1); if (song?.isExplicit == true) ExplicitMark(Color.White.copy(alpha = 0.65f), 13.dp) }
            Text(song?.artist.orEmpty(), Type.subheadline, Color.White.copy(alpha = 0.7f), Modifier.tap(song != null) { song?.let(::openArtist) }, lines = 1)
        }
        if (song != null) LikeButton()
        if (state.picking.active) GlassCircle("xmark", tr("Stop picking lyrics")) { Haptics.play(Haptic.Tap); state.picking.stop() } else MoreButton(tools)
    }
}

private fun openArtist(song: QueueEntry) {
    val all = com.bitchord.app.ui.root.Actions.artists(song.artist, song.artistId)
    all.firstOrNull()?.let { (name, id) -> Pages.artist(name, id) }
}

@Composable
private fun LikeButton() { val liked = Player.isLiked; GlassCircle(if (liked) "star.fill" else "star", tr(if (liked) "Remove from Liked" else "Like"), liked) { Haptics.play(if (liked) Haptic.ToggleOff else Haptic.ToggleOn); Player.toggleLike() } }

@Composable
private fun Credits(tools: PlayerTools, modifier: Modifier = Modifier) {
    val song = Player.current
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        // Each keeps its own words while it goes.
        AnimatedContent(song, Modifier.weight(1f), transitionSpec = { ContentTransform(fadeIn(Motion.smooth(0.4)), fadeOut(Motion.smooth(0.3)), sizeTransform = null) }, contentKey = { it?.id }, label = "credits") { now ->
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(2.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Marquee(now?.title ?: tr("Nothing playing"), Type.size(20f, androidx.compose.ui.text.font.FontWeight.Bold, 25f, -0.006f), Color.White, Modifier.weight(1f, now?.isExplicit != true).tap(now?.albumId != null) { now?.albumId?.let { Pages.browse(it, now.albumName ?: tr("Album")) } })
                    if (now?.isExplicit == true) ExplicitMark(Color.White.copy(alpha = 0.55f), 15.dp)
                }
                Marquee(now?.artist.orEmpty(), Type.size(20f, androidx.compose.ui.text.font.FontWeight.Medium, 25f, -0.004f), Color.White.copy(alpha = 0.55f), Modifier.tap(now != null) { now?.let(::openArtist) }, 2_600)
            }
        }
        Spacer(Modifier.width(10.dp))
        if (song != null) { LikeButton(); Spacer(Modifier.width(8.dp)) }
        MoreButton(tools)
    }
}

@Composable
private fun Deck(state: PlayerState, tools: PlayerTools) {
    val pane = state.pane
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 10.dp + systemBottom()), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
        AnimatedVisibility(pane == Pane.Main, enter = fadeIn(Motion.easeInOut(0.2)) + expandVertically(Motion.smooth(0.4)), exit = fadeOut(Motion.easeInOut(0.2)) + shrinkVertically(Motion.smooth(0.4))) { Credits(tools, Modifier.padding(horizontal = 24.dp)) }
        val line = Prefs.bool("player_lyric_line", true) && !Prefs.bool("hide_lyrics_preview")
        AnimatedVisibility(pane != Pane.Lyrics && line, enter = fadeIn(Motion.easeInOut(0.2)) + expandVertically(Motion.smooth(0.4)), exit = fadeOut(Motion.easeInOut(0.2)) + shrinkVertically(Motion.smooth(0.4))) {
            LyricStrip(Modifier.tap { Haptics.play(Haptic.Expand); state.show(Pane.Lyrics) }.padding(horizontal = 24.dp))
        }
        Scrubber(Modifier.padding(horizontal = 32.dp), pane == Pane.Main && Look.place(PlayerFeature.Quality) == FeaturePlace.Player, { state.holding = it }) { PlayerSheets.mix() }
        Transport()
        if (!Prefs.bool("hide_volume_bar")) VolumeRow(Modifier.padding(horizontal = 32.dp))
        ActionRow(state, tools)
    }
}

@Composable
private fun ActionRow(state: PlayerState, tools: PlayerTools) {
    val pane = state.pane; val bar = tools.bar()
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val inset = (maxWidth * 0.2f - 22.dp).coerceAtLeast(0.dp)
            val room = if (bar.isEmpty()) inset else maxOf(16.dp, minOf(inset, (maxWidth - toolBarWidth(bar.size, Look.style) - 116.dp) / 2))
            Row(Modifier.fillMaxWidth().padding(horizontal = room), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                PaneButton("bch-lyrics", pane == Pane.Lyrics, tr("Lyrics")) { Haptics.play(Haptic.Expand); state.show(if (pane == Pane.Lyrics) Pane.Main else Pane.Lyrics) }
                if (bar.isNotEmpty()) Box(Modifier.weight(1f).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) { ToolBar(bar, Look.style) }
                Box {
                    PaneButton("bch-queue", pane == Pane.Queue, tr("Up Next")) { Haptics.play(Haptic.Expand); state.show(if (pane == Pane.Queue) Pane.Main else Pane.Queue) }
                    if (pane != Pane.Queue && Look.on(PlayerSwitch.QueueMarks)) QueueMarks(Modifier.align(Alignment.TopEnd))
                }
            }
        }
        if (Look.on(PlayerSwitch.OutputName)) Text(Route.name, Type.caption.semibold, Color.White.copy(alpha = 0.62f), lines = 1)
        Player.lastError?.takeIf { it.isNotEmpty() }?.let { error ->
            Row(Modifier.padding(horizontal = 32.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Text(error, Type.caption, Color.White.copy(alpha = 0.76f), Modifier.weight(1f, false), lines = 2)
                if (!Player.isBuffering) Text(tr("Retry"), Type.caption.semibold, Color.White, Modifier.background(Color.White.copy(alpha = 0.22f), CapsuleShape).tap { Player.toggle() }.padding(horizontal = 12.dp, vertical = 6.dp))
            }
        }
    }
}

/** Small signs on the queue button of what is switched on in it. */
@Composable
private fun QueueMarks(modifier: Modifier) = Row(modifier, Arrangement.spacedBy(1.dp)) {
    if (Player.shuffle) com.bitchord.app.ui.kit.SymbolIcon("shuffle", 7.dp, tint = Color.White)
    if (Player.repeat != com.bitchord.app.player.RepeatMode.Off) com.bitchord.app.ui.kit.SymbolIcon(if (Player.repeat == com.bitchord.app.player.RepeatMode.One) "repeat.1" else "repeat", 7.dp, tint = Color.White)
    if (Player.autoplay) com.bitchord.app.ui.kit.SymbolIcon("infinity", 7.dp, tint = Color.White)
}

/** On its side: the cover to the left, the rest to the right. */
@Composable
private fun WidePlayer(state: PlayerState, tools: PlayerTools, side: Float, rest: Rect, top: Dp) = Row(Modifier.fillMaxSize().padding(top = top, bottom = systemBottom())) {
    Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.BottomCenter) { Box(Modifier.padding(bottom = 10.dp).widthIn(max = 420.dp)) { ActionRow(state, tools) } }
    Box(Modifier.weight(1f).fillMaxHeight().padding(end = 12.dp), contentAlignment = Alignment.Center) {
        when (state.pane) {
            Pane.Main -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { Credits(tools, Modifier.padding(horizontal = 20.dp)); LyricStrip(Modifier.padding(horizontal = 20.dp)); Scrubber(Modifier.padding(horizontal = 20.dp), Look.place(PlayerFeature.Quality) == FeaturePlace.Player); Transport() }
            Pane.Lyrics -> LyricsPane(state.picking, true, {}, {})
            Pane.Queue -> QueuePane({ Spacer(Modifier.height(16.dp)) }, {}, {})
        }
    }
}
