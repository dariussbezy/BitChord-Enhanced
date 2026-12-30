package com.bitchord.app.player

import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player as Media3Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.bitchord.app.App
import com.bitchord.app.ui.kit.tr
import com.bitchord.nativecore.NerdStatsRec
import com.bitchord.nativecore.TrackInfoRec
import com.music.bitchord.data.innertube.StreamDownloadBridge
import com.music.bitchord.data.sources.PlaybackCodecCapabilities
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Songs in Dolby Atmos go to the phone's own Dolby decoder, which knows its
 * speakers and the headphones on it, or on to a receiver that decodes it itself.
 * The engine has no decoder for them; what it adds (the mix, the equalizer) is
 * not there for these songs, as on the iPhone.
 */
@OptIn(UnstableApi::class)
class Dolby private constructor(private val player: ExoPlayer, val info: TrackInfoRec) {
    val position: Double get() = player.currentPosition / 1000.0
    val waiting: Boolean get() = player.playbackState == Media3Player.STATE_BUFFERING
    var onEnd: () -> Unit = {}
    var onFailure: (String) -> Unit = {}
    private val watcher = object : Media3Player.Listener {
        override fun onPlaybackStateChanged(state: Int) { if (state == Media3Player.STATE_ENDED) onEnd() }
        override fun onPlayerError(error: PlaybackException) { onFailure(error.message ?: error.errorCodeName) }
    }.also(player::addListener)

    val stats: NerdStatsRec get() = NerdStatsRec(info.codec, info.sampleRate, 0u, info.channels, info.kbps, null, null, null, emptyList(), 0.0, 0f, 0uL, "", "Android", "", 0uL, "", 0f)

    fun play() = player.play()
    fun pause() = player.pause()
    fun seek(to: Double) = player.seekTo((to * 1000).toLong())
    fun volume(value: Float) { player.volume = value }
    fun speed(value: Float) { player.playbackParameters = PlaybackParameters(value) }
    fun stop() { player.removeListener(watcher); player.release() }

    companion object {
        private val kinds = mapOf("audio/eac3-joc" to "EAC3-JOC", "audio/eac3" to "EAC3", "audio/ac3" to "AC3", "audio/ac4" to "AC4")
        private val known = HashMap<String, String?>()

        /** What a file holds, by what its container says; null where nobody can tell. */
        fun mimeOf(path: String): String? = synchronized(known) {
            known.getOrPut(path + File(path).lastModified()) {
                val reader = MediaExtractor()
                try { reader.setDataSource(path); (0 until reader.trackCount).firstNotNullOfOrNull { reader.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.takeIf { mime -> mime.startsWith("audio/") } } }
                catch (_: Exception) { null } finally { reader.release() }
            }
        }

        /** Whether a song needs this, and in which of Dolby's forms it is. */
        fun kind(source: ResolvedSource): String? {
            val codec = source.codec.orEmpty().lowercase()
            when {
                "joc" in codec || "atmos" in codec -> return "audio/eac3-joc"
                "eac3" in codec || "ec-3" in codec || "ec3" in codec -> return "audio/eac3"
                "ac-4" in codec || "ac4" in codec -> return "audio/ac4"
                codec == "ac3" || codec == "ac-3" -> return "audio/ac3"
            }
            val path = source.source.removePrefix("file://")
            val end = path.substringAfterLast('.', "").lowercase()
            if (!path.startsWith("/")) return if (end == "ec3" || end == "eac3") "audio/eac3" else null
            if (source.origin != ResolvedSource.Origin.Local || end !in setOf("m4a", "mp4", "ec3", "eac3", "ac3", "ac4", "mka", "mkv")) return null
            return mimeOf(path)?.takeIf { it in kinds }
        }

        /** Whether this phone has a decoder for it. Without one the sources are asked for another copy. */
        val available: Boolean by lazy { decodes("audio/eac3-joc") }
        fun start() { Player.scope.launch(Dispatchers.Default) { PlaybackCodecCapabilities.setAppleDolbyAvailable(available) } }

        /** Most phones sold with Dolby Atmos on the box do. */
        private fun decodes(mime: String): Boolean = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { codec -> !codec.isEncoder && codec.supportedTypes.any { it.equals(mime, true) || mime == "audio/eac3-joc" && it.equals("audio/eac3", true) } }

        /** Comes back when the first sound is ready. */
        suspend fun open(entry: QueueEntry, source: ResolvedSource, at: Double): Dolby = suspendCancellableCoroutine { wait ->
            val app = App.instance
            val web = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setDefaultRequestProperties(source.headers)
            val player = ExoPlayer.Builder(app, DefaultRenderersFactory(app).setEnableDecoderFallback(true))
                .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(app, web)))
                // Focus and the headphones being pulled out are looked after by the app for every song alike.
                .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), false)
                .setWakeMode(C.WAKE_MODE_NETWORK).build()
            val first = object : Media3Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    if (state != Media3Player.STATE_READY || !wait.isActive) return
                    player.removeListener(this)
                    val format = player.audioFormat
                    if (format == null) { player.release(); return wait.resumeWithException(StreamError(tr("This phone cannot decode Dolby audio."))) }
                    val word = kinds[format.sampleMimeType] ?: kinds[kind(source)] ?: "EAC3"
                    val length = player.duration.takeIf { it != C.TIME_UNSET }?.let { it / 1000.0 } ?: 0.0
                    wait.resume(Dolby(player, TrackInfoRec(entry.title, entry.artist, source.source, length, word, format.sampleRate.coerceAtLeast(0).toUInt(), 0u,
                        format.channelCount.coerceAtLeast(0).toUInt(), (format.averageBitrate.takeIf { it > 0 }?.div(1000) ?: source.kbps).coerceAtLeast(0).toUInt())))
                }
                override fun onPlayerError(error: PlaybackException) {
                    player.release()
                    if (wait.isActive) wait.resumeWithException(StreamError(if (error.errorCode in 4000..4999 || error.errorCode in 5000..5999) tr("This phone cannot decode Dolby audio.") else tr("Couldn’t open a stream for that track."), error.message ?: error.errorCodeName))
                }
            }
            player.addListener(first)
            val item = MediaItem.Builder().setUri(if (source.source.startsWith("/")) "file://${source.source}" else source.source)
            // An add-on may serve the song in pieces from an address that does not say so.
            when (StreamDownloadBridge.documentKind(source.source)) { "DASH" -> item.setMimeType(MimeTypes.APPLICATION_MPD); "HLS" -> item.setMimeType(MimeTypes.APPLICATION_M3U8) }
            player.setMediaItem(item.build(), (at * 1000).toLong())
            player.prepare()
            wait.invokeOnCancellation { android.os.Handler(player.applicationLooper).post { player.release() } }
        }
    }
}
