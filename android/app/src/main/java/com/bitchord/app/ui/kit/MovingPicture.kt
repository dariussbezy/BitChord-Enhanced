package com.bitchord.app.ui.kit

import android.content.Context
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player as Media3Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import com.bitchord.app.App
import com.bitchord.app.player.Power
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** A player of pictures alone. It takes another decoder where the first will not start; [plain] leaves out the ones made of hardware. */
@OptIn(UnstableApi::class)
fun picturePlayer(context: Context, least: Int, most: Int, sources: MediaSource.Factory? = null, plain: Boolean = false): ExoPlayer =
    ExoPlayer.Builder(context.applicationContext, DefaultRenderersFactory(context.applicationContext).setEnableDecoderFallback(true).apply { if (plain) setMediaCodecSelector(MediaCodecSelector.PREFER_SOFTWARE) })
        .apply { if (sources != null) setMediaSourceFactory(sources) }
        .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(least, most, 500, 500).build()).build().apply {
            trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
            volume = 0f
        }

/** Clips are short and go round and round: kept on the phone, each comes over the network once. */
@OptIn(UnstableApi::class)
object ClipCache {
    private val folder by lazy { File(App.instance.cacheDir, "canvas") }
    private val cache by lazy { SimpleCache(folder, LeastRecentlyUsedCacheEvictor(150_000_000), StandaloneDatabaseProvider(App.instance)) }
    val source by lazy { CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true)).setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR) }
    fun clear() { if (folder.exists()) runCatching { cache.keys.toList().forEach(cache::removeResource) } }
}

/** Fills its place with a picture of [aspect], the middle of it in the middle; [zoom] goes closer. */
fun Modifier.fillWith(aspect: Float, zoom: Float = 1f, fit: Boolean = false) = layout { measurable, room ->
    val w = room.maxWidth; val h = room.maxHeight
    val byWidth = if (fit) w <= h * aspect else w >= h * aspect
    val wide = (if (byWidth) w.toFloat() else h * aspect) * zoom
    val placed = measurable.measure(Constraints.fixed(wide.roundToInt().coerceAtLeast(1), (wide / aspect).roundToInt().coerceAtLeast(1)))
    layout(w, h) { placed.place((w - placed.width) / 2, (h - placed.height) / 2) }
}

/** A clip without sound that starts over at its end, fading in over whatever is behind it. Rests while [playing] is false, and is not there at all on a hot phone. */
@Composable
fun MovingPicture(url: String?, fallback: String?, playing: Boolean, modifier: Modifier = Modifier, pixels: Int = 1080, frame: @Composable BoxScope.(content: @Composable () -> Unit) -> Unit = { it() }) {
    val still = LocalReduceMotion.current
    var cool by remember { mutableStateOf(!Power.low && !Power.hot) }
    LaunchedEffect(url, playing) { if (url != null) while (true) { cool = !Power.low && !Power.hot; delay(10_000) } }
    Crossfade(url.takeIf { !still && cool }, modifier, Motion.easeInOut(0.25), "clip") { shown -> if (shown != null) key(shown) { Clip(shown, fallback, playing, pixels, frame) } }
}

@OptIn(UnstableApi::class)
@Composable
private fun Clip(url: String, fallback: String?, playing: Boolean, pixels: Int, frame: @Composable BoxScope.(content: @Composable () -> Unit) -> Unit) {
    val context = LocalContext.current
    val seen = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.STARTED)
    var aspect by remember { mutableFloatStateOf(1f) }
    var framed by remember { mutableStateOf(false) }
    val player = remember {
        picturePlayer(context, 3_000, 10_000, DefaultMediaSourceFactory(ClipCache.source)).apply {
                trackSelectionParameters = trackSelectionParameters.buildUpon().setMaxVideoSize(pixels, pixels * 2).build()
                repeatMode = Media3Player.REPEAT_MODE_ONE
                addListener(object : Media3Player.Listener {
                    var other = fallback?.takeIf { it != url }
                    override fun onVideoSizeChanged(size: VideoSize) { if (size.width > 0 && size.height > 0) aspect = size.width * size.pixelWidthHeightRatio / size.height }
                    override fun onRenderedFirstFrame() { framed = true }
                    var again = 2
                    override fun onPlayerError(error: PlaybackException) {
                        framed = false
                        // Android takes a decoder back when another app wants one: this clip only has to ask for it again.
                        if (error.errorCode !in 2000..3999) { if (again-- > 0) prepare() } else other?.let { next -> other = null; setMediaItem(MediaItem.fromUri(next)); prepare() }
                    }
                })
                setMediaItem(MediaItem.fromUri(url)); prepare()
            }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    LaunchedEffect(playing, seen) { player.playWhenReady = playing && seen }
    val alpha by animateFloatAsState(if (framed) 1f else 0f, Motion.easeInOut(0.25), label = "framed")
    Box(Modifier.fillMaxSize().clipToBounds().graphicsLayer { this.alpha = alpha }) { frame { VideoPlane(player, Modifier.fillWith(aspect)) } }
}

/** Where a player draws. Laid out like anything else, so it can be scaled, clipped and faded. */
@Composable
fun VideoPlane(player: ExoPlayer, modifier: Modifier = Modifier, onView: (TextureView) -> Unit = {}) = key(player) {
    AndroidView({ TextureView(it).apply { isOpaque = false; player.setVideoTextureView(this); onView(this) } }, modifier, onRelease = { player.clearVideoTextureView(it) })
}
