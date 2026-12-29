package com.bitchord.app.ui.player

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.bitchord.app.data.Haptic
import com.bitchord.app.data.Haptics
import com.bitchord.app.player.MusicVideo
import com.bitchord.app.player.Player
import com.bitchord.app.ui.kit.CapsuleShape
import com.bitchord.app.ui.kit.Cover
import com.bitchord.app.ui.kit.MenuBlock
import com.bitchord.app.ui.kit.MenuButton
import com.bitchord.app.ui.kit.MenuRow
import com.bitchord.app.ui.kit.Motion
import com.bitchord.app.ui.kit.Pressable
import com.bitchord.app.ui.kit.Spinner
import com.bitchord.app.ui.kit.SymbolIcon
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.VideoPlane
import com.bitchord.app.ui.kit.artworkGlass
import com.bitchord.app.ui.kit.bold
import com.bitchord.app.ui.kit.fillWith
import com.bitchord.app.ui.kit.medium
import com.bitchord.app.ui.kit.systemBottom
import com.bitchord.app.ui.kit.systemTop
import com.bitchord.app.ui.kit.tr
import kotlinx.coroutines.delay

/** The music video alone in Android's small window over other apps. */
object VideoWindow {
    var open by mutableStateOf(false)
    fun possible(activity: Activity?) = activity != null && activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    fun start(activity: Activity) {
        val shape = (MusicVideo.aspect / MusicVideo.share).coerceIn(0.42f, 2.38f)
        open = true
        val params = PictureInPictureParams.Builder().setAspectRatio(Rational((shape * 1000).toInt(), 1000)).apply { if (Build.VERSION.SDK_INT >= 31) setAutoEnterEnabled(false) }.build()
        if (!runCatching { activity.enterPictureInPictureMode(params) }.getOrDefault(false)) open = false
    }
}

/** Asks for the picture while the app can be seen. */
@Composable
fun Watching() {
    if (LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.STARTED)) DisposableEffect(Unit) { MusicVideo.watch(true); onDispose { MusicVideo.watch(false) } }
}

@Composable
fun VideoWindowFace() = Box(Modifier.fillMaxSize().background(Color.Black).clipToBounds()) {
    Watching()
    val player = MusicVideo.player
    if (player != null) Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (MusicVideo.shown) 1f else 0.01f }) { VideoPlane(player, Modifier.fillWith(MusicVideo.aspect)) }
    if (!MusicVideo.shown) BoxWithConstraints(Modifier.fillMaxSize(), Alignment.Center) { Cover(Player.current?.thumbnailUrl, minOf(maxWidth, maxHeight)) }
}

/** The size of a picture on the page: as wide as there is room, and no taller than the cover. */
fun pictureSize(side: Float, room: Float): Size {
    val shape = (MusicVideo.aspect / MusicVideo.share).coerceIn(0.5f, 2.8f)
    val wide = minOf(room, side * shape).coerceAtLeast(1f)
    return Size(wide, wide / shape)
}

/** The picture in place of the cover, with its few buttons. */
@Composable
fun BoxScope.VideoCard() {
    val player = MusicVideo.player; val up = MusicVideo.shown
    val seen by animateFloatAsState(if (up) 1f else 0f, Motion.easeInOut(0.3), label = "video")
    // Never quite nothing: what is not drawn at all gives the player no place to draw.
    if (player != null) Box(Modifier.matchParentSize().clipToBounds().graphicsLayer { alpha = seen.coerceAtLeast(0.01f) }) { VideoPlane(player, Modifier.fillWith(MusicVideo.aspect, 1f)) }
    var controls by remember { mutableStateOf(true) }; var touched by remember { mutableIntStateOf(0) }
    LaunchedEffect(up) { if (up) { controls = true; touched++ } }
    LaunchedEffect(controls, touched, Player.isPlaying) { if (controls && Player.isPlaying) { delay(3_500); controls = false } }
    var slow by remember { mutableStateOf(false) }
    val waiting = MusicVideo.preparing || player != null && !up
    LaunchedEffect(waiting) { slow = false; if (waiting) { delay(700); slow = true } }
    if (up) Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures(onDoubleTap = { Haptics.play(Haptic.Expand); MusicVideo.large = true }) { controls = !controls; touched++ } })
    if (slow) Box(Modifier.align(Alignment.Center).size(44.dp).artworkGlass(tint = Color.Black.copy(alpha = 0.22f)), contentAlignment = Alignment.Center) { Spinner(20.dp, Color.White) }
    AnimatedVisibility(up && controls, Modifier.matchParentSize(), fadeIn(Motion.easeInOut(0.2)), fadeOut(Motion.easeInOut(0.2))) {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().height(52.dp).background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.35f), Color.Transparent))))
            Row(Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { VideoButtons(14.dp) { touched++ }; VideoButton("arrow.up.left.and.arrow.down.right", tr("Full screen"), 14.dp) { MusicVideo.large = true } }
        }
    }
}

@Composable
private fun VideoButton(symbol: String, label: String, glyph: Dp, onTap: () -> Unit) =
    Pressable({ Haptics.play(Haptic.Tap); onTap() }, Modifier.size(44.dp).padding(4.dp).artworkGlass(tint = Color.Black.copy(alpha = 0.22f)), label = label) { SymbolIcon(symbol, glyph, tint = Color.White) }

/** How fine the picture is, and the small window. */
@Composable
private fun VideoButtons(glyph: Dp, onUse: () -> Unit) {
    if (MusicVideo.heights.isNotEmpty()) MenuButton({
        listOf(MenuBlock(listOf(MenuRow(tr("Automatic"), on = MusicVideo.chosen == null) { MusicVideo.choose(null) }) + MusicVideo.heights.map { MenuRow("${it}p", on = MusicVideo.chosen == it) { MusicVideo.choose(it) } }))
    }, Modifier.height(32.dp).artworkGlass(tint = Color.Black.copy(alpha = 0.22f)), dark = true, label = tr("Video Quality")) {
        Box(Modifier.height(32.dp).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) { Text(MusicVideo.height?.let { "${it}p" } ?: tr("Auto"), Type.caption2.bold, Color.White) }
    }
    val activity = LocalActivity.current
    if (VideoWindow.possible(activity)) VideoButton("pip.enter", tr("Picture in Picture"), glyph) { onUse(); VideoWindow.start(activity!!) }
}

/** The picture over the whole screen, turned on its side with the phone. */
@Composable
fun VideoTheater() {
    if (!MusicVideo.large) return
    val activity = LocalActivity.current as? ComponentActivity
    fun close() { Haptics.play(Haptic.Tap); MusicVideo.large = false }
    BackHandler { close() }
    Watching()
    DisposableEffect(Unit) {
        val before = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val bars = activity?.window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { activity?.requestedOrientation = before; bars?.show(WindowInsetsCompat.Type.systemBars()) }
    }
    DisposableEffect(Player.isPlaying) { val window = activity?.window; if (Player.isPlaying) window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); onDispose { window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) } }
    // Nothing to see for this song and nothing coming: the player is the better page.
    LaunchedEffect(Player.current?.id, MusicVideo.preparing, MusicVideo.player) { if (!MusicVideo.preparing && MusicVideo.player == null) { delay(1_500); MusicVideo.large = false } }
    var controls by remember { mutableStateOf(true) }; var touched by remember { mutableIntStateOf(0) }; var fill by remember { mutableStateOf(false) }; var wide by remember { mutableStateOf(true) }
    fun use() { controls = true; touched++ }
    LaunchedEffect(controls, touched, Player.isPlaying) { if (controls && Player.isPlaying) { delay(3_500); controls = false } }
    LaunchedEffect(Player.current?.id) { use() }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) { detectTapGestures(onDoubleTap = { fill = !fill }) { controls = !controls; touched++ } }
        .pointerInput(Unit) { detectTransformGestures { _, _, zoom, _ -> if (zoom > 1.04f) fill = true else if (zoom < 0.96f) fill = false } }
        .pointerInput(Unit) { var down = 0f; detectVerticalDragGestures({ down = 0f }, { if (down > 100.dp.toPx()) close() }) { _, by -> down += by } }) {
        val room = maxWidth / maxHeight; val frame = MusicVideo.aspect; val picture = frame / MusicVideo.share
        val zoom by animateFloatAsState(if (fill) maxOf(room, picture) / minOf(room, frame) else 1f, Motion.smooth(0.3), label = "fill")
        val seen by animateFloatAsState(if (MusicVideo.shown) 1f else 0f, Motion.easeInOut(0.3), label = "picture")
        val side = minOf(maxWidth, maxHeight)
        if (seen < 1f) Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1 - seen }, contentAlignment = Alignment.Center) { Cover(Player.current?.thumbnailUrl, side) }
        MusicVideo.player?.let { player -> Box(Modifier.fillMaxSize().clipToBounds().graphicsLayer { alpha = seen.coerceAtLeast(0.01f) }) { VideoPlane(player, Modifier.fillWith(frame, zoom, fit = true)) } }
        if (MusicVideo.preparing || MusicVideo.player != null && !MusicVideo.shown) Spinner(28.dp, Color.White, Modifier.align(Alignment.Center))
        AnimatedVisibility(controls, Modifier.matchParentSize(), fadeIn(Motion.easeInOut(0.2)), fadeOut(Motion.easeInOut(0.2))) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f))) {
                Box(Modifier.fillMaxWidth().height(160.dp).background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.62f), Color.Transparent))))
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(200.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f)))))
                Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(horizontal = 24.dp).padding(top = maxOf(12.dp, systemTop() + 4.dp)), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) { Text(Player.current?.title ?: tr("Music Video"), Type.headline, Color.White, lines = 1); Text(Player.current?.artist.orEmpty(), Type.subheadline, Color.White.copy(alpha = 0.75f), lines = 1) }
                    VideoButtons(15.dp, ::use)
                    VideoButton(if (wide) "rectangle.portrait.rotate" else "rectangle.landscape.rotate", tr("Rotate"), 15.dp) { use(); wide = !wide; activity?.requestedOrientation = if (wide) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
                    VideoButton("xmark", tr("Close"), 15.dp, ::close)
                }
                Row(Modifier.align(Alignment.Center).widthIn(max = 420.dp), Arrangement.spacedBy(24.dp), Alignment.CenterVertically) {
                    @Composable fun key(symbol: String, label: String, side: Dp, act: () -> Unit) = Pressable({ act(); use() }, Modifier.size(50.dp), label = label) { SymbolIcon(symbol, side, tint = Color.White) }
                    key("backward.fill", tr("Previous"), 24.dp) { Haptics.play(Haptic.SkipPrevious); Player.previous() }
                    key("gobackward.10", tr("Back 10 seconds"), 26.dp) { Haptics.play(Haptic.Tap); Player.seek((Player.now() - 10).coerceAtLeast(0.0)) }
                    Pressable({ Haptics.play(if (Player.isPlaying) Haptic.Pause else Haptic.Resume); Player.toggle(); use() }, Modifier.size(76.dp).artworkGlass(tint = Color.Black.copy(alpha = 0.22f)), label = tr(if (Player.isPlaying) "Pause" else "Play")) { SymbolIcon(if (Player.isPlaying) "pause.fill" else "play.fill", 30.dp, tint = Color.White) }
                    key("goforward.10", tr("Forward 10 seconds"), 26.dp) { Haptics.play(Haptic.Tap); Player.seek(minOf(Player.now() + 10, Player.duration)) }
                    key("forward.fill", tr("Next"), 24.dp) { Haptics.play(Haptic.SkipNext); Player.next() }
                }
                TheaterBar(Modifier.align(Alignment.BottomCenter).padding(horizontal = 24.dp).padding(bottom = maxOf(16.dp, systemBottom() + 4.dp)), ::use)
            }
        }
    }
}

@Composable
private fun TheaterBar(modifier: Modifier, onUse: () -> Unit) = Column(modifier, Arrangement.spacedBy(2.dp)) {
    val whole = Player.duration.takeIf { it.isFinite() && it > 0 } ?: 1.0
    var at by remember { mutableStateOf(Player.now()) }; var held by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(Player.isPlaying) { while (true) { at = Player.now(); delay(250) } }
    PullBar({ (at / whole).toFloat().coerceIn(0f, 1f) }, { held = it; onUse() }, { Player.seek(it * whole); at = it * whole; onUse() }, height = 30.dp, anywhere = false) { share, thick ->
        val y = (size.height - thick) / 2; val round = CornerRadius(thick / 2)
        drawRoundRect(Color.White.copy(alpha = 0.26f), Offset(0f, y), Size(size.width, thick), round)
        drawRoundRect(Color.White, Offset(0f, y), Size((size.width * share).coerceAtLeast(thick), thick), round)
    }
    Row(Modifier.fillMaxWidth()) { Text(clockTime(held?.let { it * whole } ?: at), Type.caption.medium, Color.White.copy(alpha = 0.75f)); Spacer(Modifier.weight(1f)); Text(clockTime(whole), Type.caption.medium, Color.White.copy(alpha = 0.75f)) }
}
