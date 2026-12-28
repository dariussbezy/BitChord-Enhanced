package com.bitchord.app.ui.kit

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.Uri
import coil3.compose.AsyncImage
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.disk.DiskCache
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.ImageRequest
import coil3.request.Options
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.request.crossfade
import coil3.size.Precision
import coil3.toBitmap
import com.bitchord.app.App
import com.bitchord.app.data.Shares
import com.bitchord.app.data.WebDav
import com.bitchord.app.player.Artwork
import com.music.bitchord.data.webdav.WebDavBridge
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okio.Buffer
import okio.Path.Companion.toOkioPath

/** Pictures of shared folders: beside the songs, and inside their files. */
private class ShareFetcher(private val address: String, private val options: Options) : Fetcher {
    override suspend fun fetch(): FetchResult? {
        val bytes = (if (address.startsWith(WebDav.INSIDE)) WebDav.pictureInside(address.removePrefix(WebDav.INSIDE)) else Shares.picture(address)) ?: throw java.io.IOException("no picture")
        return SourceFetchResult(ImageSource(Buffer().write(bytes), options.fileSystem), null, DataSource.NETWORK)
    }
    object Factory : Fetcher.Factory<Uri> { override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? = if (data.scheme == "smb" || data.scheme == "inside") ShareFetcher(data.toString(), options) else null }
}

/** Where the app's pictures come from and are kept. */
object Pictures {
    private fun loader(context: PlatformContext) = ImageLoader.Builder(context)
        .memoryCache { MemoryCache.Builder().maxSizeBytes(48L shl 20).build() }
        .diskCache { DiskCache.Builder().directory(File(App.instance.cacheDir, "pictures").toOkioPath()).maxSizeBytes(160L shl 20).build() }
        .components { add(ShareFetcher.Factory); add(OkHttpNetworkFetcherFactory(callFactory = { OkHttpClient.Builder().dispatcher(Dispatcher().apply { maxRequestsPerHost = 10 }).addInterceptor { chain -> val asked = chain.request(); chain.proceed(WebDavBridge.playbackHeaders(asked.url.toString()).entries.fold(asked.newBuilder()) { new, (name, value) -> new.header(name, value) }.build()) }.build() })) }
        .build()

    fun install() = SingletonImageLoader.setSafe(::loader)

    fun request(context: PlatformContext, url: String, pixels: Int) = ImageRequest.Builder(context).data(Artwork.sized(url, pixels))
        .size(pixels.coerceAtLeast(1)).precision(Precision.INEXACT).build()

    /** A picture whose pixels can be read. */
    suspend fun bitmap(url: String?, pixels: Int): Bitmap? {
        url ?: return null
        val context = App.instance
        val request = ImageRequest.Builder(context).data(Artwork.sized(url, pixels)).size(pixels).allowHardware(false).build()
        return (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()
    }

    fun clear() { SingletonImageLoader.get(App.instance).run { memoryCache?.clear(); diskCache?.clear() } }

    /** The cover inside a song's own file, kept as a file of its own. */
    suspend fun embedded(path: String): String? = withContext(Dispatchers.IO) {
        val kept = File(App.instance.filesDir, "covers/" + path.hashCode().toUInt().toString(16) + "-" + File(path).length().toString(16) + ".jpg")
        if (kept.exists()) return@withContext kept.path
        val bytes = runCatching { MediaMetadataRetriever().use { it.setDataSource(path); it.embeddedPicture } }.getOrNull() ?: return@withContext null
        kept.parentFile?.mkdirs(); kept.writeBytes(bytes); kept.path
    }
}

/** A cover: a grey square until it is here, a note when there is none. */
@Composable
fun Cover(url: String?, side: Dp, modifier: Modifier = Modifier, radius: Dp = 0.dp, initials: String? = null, circle: Boolean = false) =
    CoverFill(url, side, modifier.size(side), radius, initials, circle)

/** The same in whatever box it is given; [side] says how large it will be drawn. */
@Composable
fun CoverFill(url: String?, side: Dp, modifier: Modifier = Modifier, radius: Dp = 0.dp, initials: String? = null, circle: Boolean = false, scale: ContentScale = ContentScale.Crop) {
    val shape = if (circle) CapsuleShape else if (radius > 0.dp) remember(radius) { rounded(radius) } else RectangleShape
    Box(modifier.clip(shape).background(colors.fill), contentAlignment = Alignment.Center) {
        if (url.isNullOrEmpty()) {
            if (initials != null) Text(initials, Type.title2.semibold, colors.secondary, lines = 1)
            else BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Glyph("bch-music-note", maxWidth * 0.4f, tint = colors.secondary) }
        } else {
            val context = LocalContext.current
            val pixels = with(LocalDensity.current) { side.roundToPx() }.coerceIn(64, 1200)
            val request = remember(url, pixels) { Pictures.request(context, url, pixels).newBuilder().crossfade(180).build() }
            AsyncImage(request, null, Modifier.fillMaxSize(), contentScale = scale)
        }
    }
}
