package com.bitchord.app.player

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player as Media3Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.bitchord.app.App
import com.bitchord.app.data.Files
import com.bitchord.app.data.Prefs
import com.bitchord.app.ui.kit.Toast
import com.bitchord.app.ui.kit.picturePlayer
import com.bitchord.app.ui.kit.tr
import com.bitchord.nativecore.mapPicture
import com.music.bitchord.data.innertube.PlayerBridge
import com.music.bitchord.data.innertube.StreamResolver
import com.music.bitchord.data.innertube.VideoVersionBridge
import com.music.bitchord.data.settings.YtmCodecPreference
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/** Where the moments of a song are in its video: a cold open, a skit and a longer end each move them. */
@Serializable
class PictureMap(val segments: List<Segment>, val confident: Boolean) {
    @Serializable class Segment(val from: Double, val until: Double, val offset: Double)
    fun videoTime(song: Double) = song + ((segments.firstOrNull { song < it.until } ?: segments.lastOrNull())?.offset ?: 0.0)
    /** Whether the video has this moment of the song at all. */
    fun carries(song: Double) = segments.any { song >= it.from && song < it.until } || segments.lastOrNull()?.let { song >= it.until && song < it.until + 0.5 } ?: true
}

/** What to do about a picture that is not where the sound is. */
internal object VideoSync {
    sealed interface Act { data object None : Act; data object Pause : Act; class Play(val rate: Float) : Act; class Seek(val to: Double) : Act }

    fun decide(song: Double, video: Double, playing: Boolean, songRate: Double, videoRate: Float, sinceSeek: Double, lead: Double): Act {
        if (!song.isFinite() || !video.isFinite()) return Act.None
        val drift = song - video
        val canSeek = sinceSeek >= 0.5
        if (!playing) return if (videoRate != 0f) Act.Pause else if (abs(drift) > 0.15 && canSeek) Act.Seek(song.coerceAtLeast(0.0)) else Act.None
        // Aimed at where the song will be when the seek lands.
        if (abs(drift) > 0.15 && canSeek) return Act.Seek((song + lead.coerceAtLeast(0.0) * songRate).coerceAtLeast(0.0))
        val base = if (songRate > 0) songRate.toFloat() else 1f
        val slack = if (abs(videoRate - base) <= 0.005f) 0.04 else 0.02
        val nudge = if (abs(drift) <= slack) 0f else (drift * 0.8).toFloat().coerceIn(-0.1f, 0.1f)
        val target = (base + nudge).coerceIn(0.1f, 2f)
        return if (videoRate == 0f || abs(videoRate - target) > 0.01f) Act.Play(target) else Act.None
    }
}

/**
 * The music video of the song that plays, without its sound: the song goes on as
 * it is and the picture follows it. Where the video is another recording it is
 * lined up with the song first, and shown only if it is the same performance.
 */
@OptIn(UnstableApi::class)
object MusicVideo {
    var on by mutableStateOf(Prefs.bool("show_music_videos")); private set
    /** Looking for a video or lining it up. */
    var preparing by mutableStateOf(false); private set
    /** The picture is there and belongs to this moment of the song. */
    var shown by mutableStateOf(false); private set
    var player by mutableStateOf<ExoPlayer?>(null); private set
    var aspect by mutableFloatStateOf(16f / 9f); private set
    /** How much of the frame's height is picture; the rest is black bars. */
    var share by mutableFloatStateOf(1f); private set
    var heights by mutableStateOf<List<Int>>(emptyList()); private set
    var height by mutableStateOf<Int?>(null); private set
    var chosen by mutableStateOf((Prefs.get("video_quality_height") as? Int)?.takeIf { it > 0 }); private set
    private var picked: Pick? = null
    fun choose(to: Int?) { chosen = to; ceiling = Int.MAX_VALUE; Prefs.put("video_quality_height", to ?: 0); picked?.let(::reshow) }
    private fun reshow(pick: Pick) { val old = player; player = null; shown = false; clock?.cancel(); Player.scope.launch { old?.release(); if (picked === pick && player == null) show(pick) } }
    /** Over the whole screen. */
    var large by mutableStateOf(false)
    /** A card of the videos shelf was opened: its picture is wanted whatever the switch says. */
    private var asked: String? = null
    private var watched = 0
    private var of: String? = null
    private var job: Job? = null
    private var clock: Job? = null
    private var ahead: Job? = null
    private var map: PictureMap? = null
    private var framed = false
    private var retried: String? = null

    fun start() { Player.hooks.songChanged += { reconcile() } }
    fun change(to: Boolean) {
        on = to; if (!to) asked = null; Prefs.put("show_music_videos", to); of = null
        if (to) { without.clear(); plain = false; if (NetworkState.metered && !Prefs.bool("video_over_cellular")) Toast.show(tr("Stream Videos over Cellular") + ": " + tr("Off")) }
        reconcile(tell = true)
    }
    fun open(entry: QueueEntry) { asked = entry.videoId }
    val wanted: Boolean get() = on || asked != null && asked == Player.current?.videoId
    /** Somewhere on the screen there is a place for the picture. */
    fun watch(more: Boolean) {
        watched += if (more) 1 else -1
        // From the page to the whole screen or the small window there is a moment without a place.
        if (more) reconcile() else Player.scope.launch { delay(400); reconcile() }
    }
    fun again() { of = null; reconcile() }

    private val allowed: Boolean get() = NetworkState.connected && !NetworkState.offline && (!NetworkState.metered || Prefs.bool("video_over_cellular")) && !Cast.casting

    /** The song whose video YouTube would not give, and how often: that is no answer, so it is asked again while the song plays. */
    private var refused: String? = null
    private var refusals = 0
    private var again: Job? = null
    /** The hardware's decoder gave no picture here. */
    private var plain = false
    /** No finer than this, once the phone was seen not to keep up. */
    private var ceiling = Int.MAX_VALUE

    private fun reconcile(tell: Boolean = false, fresh: Boolean = false) {
        val entry = Player.current
        val id = entry?.videoId?.takeIf { wanted && watched > 0 && allowed && !entry.isLocal }
        if (id == null) { of = null; return stop() }
        if (id == of) return
        of = id
        stop()
        preparing = true
        job = Player.scope.launch {
            try {
                val began = System.nanoTime()
                val answer = prepared?.takeIf { it.first == id && !fresh }?.let { Answer(it.second, true) } ?: find(entry, true, fresh)
                prepared = null
                val pick = answer.pick
                Log.note("video: " + (if (pick != null) "${pick.id} found" else if (answer.sure) "none for this song" else "not given") + " in %.1f s".format((System.nanoTime() - began) / 1e9), id)
                if (pick != null) { show(pick); next() }
                else if (answer.sure) { if (tell || asked == id) Toast.show(tr("No music video for this song")) }
                else { if (tell || asked == id) Toast.show(tr("The music video couldn’t be loaded")); later(id) }
                preparing = false
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                Log.note("video: ${e.message}", id)
                preparing = false
                if (tell || asked == id) Toast.show(tr("The music video couldn’t be loaded"))
                later(id)
            }
        }
    }

    /** A refused request is often over within a minute or two. */
    private fun later(id: String) {
        if (refused != id) { refused = id; refusals = 0 }
        val wait = listOf(20_000L, 60_000L, 120_000L).getOrNull(refusals++) ?: return
        again?.cancel()
        again = Player.scope.launch { delay(wait); if (of == id && player == null && job?.isActive != true) { of = null; reconcile() } }
    }

    private fun stop() {
        job?.cancel(); clock?.cancel(); ahead?.cancel(); again?.cancel()
        // Let go of first: a slow goodbye is reported as a failure.
        val old = player; player = null; old?.release()
        map = null; picked = null; heights = emptyList(); height = null; preparing = false; shown = false; framed = false
        if (of == null) large = false
    }

    // ---- Finding it ---------------------------------------------------------

    @Serializable private class Version(val videoId: String, val title: String = "", val durationText: String? = null, val type: String? = null, val source: String? = null) { val paired get() = source == "counterpart" }
    private class Pick(val id: String, val side: PlayerBridge.VideoSidePayload, val map: PictureMap?)
    private var prepared: Pair<String, Pick>? = null
    private val without = HashMap<String, Long>()
    /** [sure] is false where a request failed on the way: no video then says nothing about the song. */
    private class Answer(val pick: Pick?, val sure: Boolean)

    private suspend fun side(id: String, fresh: Boolean): PlayerBridge.VideoSidePayload? = suspendCancellableCoroutine { wait ->
        val request = PlayerBridge.resolveVideoRequest(id, fresh) { json, message ->
            if (!wait.isActive) return@resolveVideoRequest
            if (json == null) wait.resumeWith(Result.failure(IOException(message ?: "no video")))
            else wait.resume(runCatching { Files.json.decodeFromString(PlayerBridge.VideoSidePayload.serializer(), json) }.getOrNull()?.takeIf { !it.url.isNullOrEmpty() })
        }
        wait.invokeOnCancellation { PlayerBridge.cancelResolve(request) }
    }

    private suspend fun versions(entry: QueueEntry, id: String, beyond: Boolean): List<Version> = suspendCancellableCoroutine { wait ->
        VideoVersionBridge.find(id, entry.title, entry.artist, entry.durationText, beyond) { json, message ->
            if (!wait.isActive) return@find
            if (json == null) wait.resumeWith(Result.failure(IOException(message ?: "no answer"))) else wait.resume(runCatching { Files.json.decodeFromString(ListSerializer(Version.serializer()), json) }.getOrDefault(emptyList()))
        }
    }

    /** Whether it moves: an art track is the cover for four minutes, at next to no bits. */
    private fun moves(side: PlayerBridge.VideoSidePayload, official: Boolean): Boolean {
        val width = side.width ?: return true; val height = side.height ?: return true
        if (!official && width < height * 1.2f) return false
        val dense = (side.bitrate ?: return true) / 1000.0 / (width * height / 1_000_000.0)
        return dense >= if (official) 50 else 700
    }

    private suspend fun find(entry: QueueEntry, urgent: Boolean, fresh: Boolean = false): Answer {
        val id = entry.videoId ?: return Answer(null, true)
        if ((without[id] ?: 0) > System.currentTimeMillis()) return Answer(null, true)
        var sure = true
        suspend fun ask(video: String) = try { side(video, fresh) } catch (e: CancellationException) { throw e } catch (e: Exception) { sure = false; Log.note("video: $video was refused: ${e.message}", id); null }
        ask(id)?.let { own -> if (moves(own, own.musicVideoType == "MUSIC_VIDEO_TYPE_OMV")) return Answer(Pick(id, own, null), true) }
        for (beyond in listOf(false, true)) {
            val all = try { versions(entry, id, beyond) } catch (e: CancellationException) { throw e } catch (e: Exception) { sure = false; Log.note("video: nobody said which there are: ${e.message}", id); break }
            for (one in all.take(4)) {
                val side = ask(one.videoId) ?: continue
                if (!moves(side, one.paired || one.type == "MUSIC_VIDEO_TYPE_OMV")) continue
                val map = align(id, one, urgent)
                if (map == null) { sure = false; continue }
                Log.note("video: picture of ${one.videoId} " + if (map.confident) "aligned in ${map.segments.size} parts" else "is not this recording", id)
                if (map.confident) return Answer(Pick(one.videoId, side, map), true)
            }
            if (all.firstOrNull()?.paired != true) break
        }
        if (sure) without[id] = System.currentTimeMillis() + 20 * 60_000
        return Answer(null, sure)
    }

    /** The next song's, once this one's stands. */
    private fun next() {
        ahead?.cancel()
        val next = Player.nextEntry ?: return
        val id = next.videoId ?: return
        if (id == of || prepared?.first == id || Power.low || Power.hot) return
        ahead = Player.scope.launch {
            delay(8_000)
            runCatching { find(next, false) }.onFailure { if (it is CancellationException) throw it }.getOrNull()?.pick?.let { prepared = id to it }
        }
    }

    // ---- Lining it up -------------------------------------------------------

    private val folder by lazy { File(App.instance.cacheDir, "video-lines").apply { mkdirs() } }

    private suspend fun align(song: String, version: Version, urgent: Boolean): PictureMap? {
        val kept = File(folder, "${song}_${version.videoId}.json")
        withContext(Dispatchers.IO) { Files.read(kept, PictureMap.serializer()) }?.let { return it }
        val work = File(App.instance.cacheDir, "align-" + System.nanoTime()).apply { mkdirs() }
        try {
            val there = Player.loadedPath?.takeIf { Player.current?.videoId == song && it.startsWith("/") && Streams.settled(it) }
            val (one, other) = coroutineScope {
                val mine = async(Dispatchers.IO) { there?.let(::File) ?: fetch(song, File(work, "song")) }
                val theirs = async(Dispatchers.IO) { fetch(version.videoId, File(work, "video")) }
                mine.await() to theirs.await()
            }
            suspend fun measure() = withContext(Dispatchers.Default) { mapPicture(one.path, other.path) }
            val found = if (urgent) measure() else NextSong.turns.withLock { measure() }
            val map = PictureMap(found?.stretches.orEmpty().map { PictureMap.Segment(it.songStart, it.songEnd, it.offset) }, found != null && (found.confident || version.paired && found.confidentIfPaired))
            Files.write(kept, PictureMap.serializer(), map)
            return map
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            Log.note("video align: ${version.videoId}: ${e.message}", song)
            return null
        } finally { withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { work.deleteRecursively() } }
    }

    private suspend fun fetch(id: String, to: File): File {
        StreamCache.path(id)?.takeIf(Streams::settled)?.let { return File(it) }
        val stream = StreamResolver.resolve(id, 0, YtmCodecPreference.AUTO) ?: throw IOException("no audio")
        to.outputStream().use { out ->
            var at = 0L; var total = Long.MAX_VALUE
            while (at < total) {
                currentCoroutineContext().ensureActive()
                val line = URL(stream.url).openConnection() as HttpURLConnection
                try {
                    line.connectTimeout = 10_000; line.readTimeout = 20_000
                    stream.headers.forEach(line::setRequestProperty)
                    line.setRequestProperty("Range", "bytes=$at-${at + PIECE - 1}")
                    if (line.responseCode != 206) throw IOException("HTTP ${line.responseCode}")
                    total = line.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: throw IOException("no size")
                    val got = line.inputStream.use { it.copyTo(out) }
                    if (got == 0L) throw IOException("nothing came")
                    at += got
                } finally { line.disconnect() }
            }
        }
        return to
    }
    private suspend fun currentCoroutineContext() = kotlin.coroutines.coroutineContext

    // ---- Showing it ---------------------------------------------------------

    private fun show(pick: Pick) {
        val side = pick.side
        // As fine as the screen shows it, and no finer.
        val lines = minOf(App.instance.resources.displayMetrics.let { minOf(it.widthPixels, it.heightPixels) }, if (NetworkState.metered) 480 else 1080)
        val wanted = chosen ?: minOf(lines, ceiling)
        val fit = side.renditions.sortedBy { it.height }.let { all -> all.lastOrNull { it.height <= wanted } ?: all.firstOrNull() }
        picked = pick
        heights = side.renditions.map { it.height }.distinct().sortedDescending().takeIf { it.size >= 2 }.orEmpty()
        height = fit?.height ?: side.height
        aspect = ((fit?.width ?: side.width ?: 16).toFloat() / (fit?.height ?: side.height ?: 9)).coerceIn(0.4f, 2.6f)
        map = pick.map
        framed = false; settling = false; waits = 0
        share = VideoBars.known(pick.id) ?: 1f
        val began = System.nanoTime()
        val made = picturePlayer(App.instance, 8_000, 20_000, plain = plain).apply { setSeekParameters(SeekParameters.EXACT) }
        made.addListener(object : Media3Player.Listener {
            override fun onRenderedFirstFrame() { if (player === made) { if (!framed) Log.note("video: ${height}p after ${(System.nanoTime() - began) / 1_000_000} ms", of); framed = true; follow() } }
            // How long a jump takes, so that the next one lands where the song will be by then.
            override fun onPlaybackStateChanged(state: Int) { if (player === made && state == Media3Player.STATE_READY && settling) { settling = false; val took = (System.nanoTime() / 1_000_000 - lastSeek) / 1000.0; lead = (if (took > lead) took * 1.25 else (lead + took) / 2).coerceIn(0.05, 6.0); step() } }
            override fun onPlayerError(error: PlaybackException) {
                if (player !== made) return
                Log.note("video: the player failed: ${error.errorCodeName}", of)
                val failed = of
                // The decoder's fault is not the link's: the same picture, without the hardware.
                if (error.errorCode in 4_000..4_999 && !plain) { plain = true; return reshow(pick) }
                stop()
                if (retried != failed) { retried = failed; of = null; reconcile(fresh = true) }
            }
        })
        made.addAnalyticsListener(object : AnalyticsListener {
            private var heavy = 0
            // Dozens of pictures left out within a few seconds, and again: too fine for this phone.
            override fun onDroppedVideoFrames(at: AnalyticsListener.EventTime, count: Int, ms: Long) {
                if (player !== made || !made.isPlaying || count * 1000L < ms * 8 || ++heavy < 2 || chosen != null) return
                val less = side.renditions.map { it.height }.filter { it < (height ?: 0) && it >= 240 }.maxOrNull() ?: return
                Log.note("video: ${height}p is too much here, ${less}p instead", of)
                ceiling = less
                reshow(pick)
            }
        })
        made.setMediaSource(ProgressiveMediaSource.Factory { PieceSource(side.headers) }.createMediaSource(MediaItem.fromUri(fit?.url ?: side.url!!)), ((videoTime() + if (Player.isPlaying) lead + MARGIN else 0.0) * 1000).toLong())
        lastSeek = System.nanoTime() / 1_000_000; settling = true
        made.prepare()
        player = made
        clock = Player.scope.launch {
            var told = false
            launch { VideoBars.of(pick.id, aspect)?.let { if (picked === pick) share = it } }
            while (true) {
                if (!allowed) { reconcile(); break }
                if (!told && !framed && Player.isPlaying && System.nanoTime() - began > 15_000_000_000) {
                    told = true
                    Log.note("video: no picture after 15 s, state ${made.playbackState}", of)
                    // Loaded and still nothing to see is the decoder; otherwise it is the network, and that goes on.
                    if (made.playbackState == Media3Player.STATE_READY && !plain) { plain = true; reshow(pick); break }
                }
                follow(); delay(250)
            }
        }
    }

    private fun videoTime(): Double { val song = Player.heard(); return map?.videoTime(song) ?: song }
    private var lastSeek = 0L
    private var lead = 0.5

    private fun follow() {
        val player = player ?: return
        val song = Player.heard()
        val carried = map?.carries(song) ?: true
        shown = framed && carried
        val now = System.nanoTime() / 1_000_000
        if (player.playbackState != Media3Player.STATE_READY || settling || now < waits) return
        val rate = if (player.isPlaying) player.playbackParameters.speed else 0f
        when (val act = VideoSync.decide(videoTime(), player.currentPosition / 1000.0, Player.isPlaying && carried, Player.speed, rate, (now - lastSeek) / 1000.0, lead + MARGIN)) {
            VideoSync.Act.None -> Unit
            VideoSync.Act.Pause -> player.pause()
            is VideoSync.Act.Play -> { player.playbackParameters = PlaybackParameters(act.rate); player.play() }
            is VideoSync.Act.Seek -> { lastSeek = now; settling = true; player.pause(); player.seekTo((act.to * 1000).toLong()) }
        }
    }
    private var settling = false
    private var waits = 0L

    /** Landed a little ahead of the song, the picture stands until the song is there: to jump again would only miss it again. */
    private fun step() {
        val player = player ?: return
        if (!Player.isPlaying || map?.carries(Player.heard()) == false) return follow()
        val ahead = ((player.currentPosition / 1000.0 - videoTime()) / Player.speed.coerceAtLeast(0.1)).takeIf { it in 0.0..8.0 } ?: 0.0
        waits = System.nanoTime() / 1_000_000 + (ahead * 1000).toLong()
        Player.scope.launch { delay((ahead * 1000).toLong()); if (MusicVideo.player === player && Player.isPlaying) { player.playbackParameters = PlaybackParameters(Player.speed.toFloat()); player.play() } }
    }
    private const val MARGIN = 0.12

    const val PIECE = 1_000_000L
}

/** Black bars above and below a picture, found in the three stills YouTube keeps of every video. */
internal object VideoBars {
    private val shares = HashMap<String, Float>()
    fun known(id: String) = shares[id]

    suspend fun of(id: String, aspect: Float): Float? = shares[id] ?: withContext(Dispatchers.IO) {
        val bars = coroutineScope { (1..3).map { async { still(id, it)?.let(::bar) } }.mapNotNull { it.await() } }
        share(bars)?.let { (it * maxOf(1f, aspect / (16f / 9))).let { own -> if (own > 0.97f) 1f else own } }
    }?.also { shares[id] = it }

    private fun still(id: String, number: Int): Bitmap? {
        for (size in listOf("maxres", "mq")) try {
            val line = URL("https://i.ytimg.com/vi/$id/$size$number.jpg").openConnection() as HttpURLConnection
            try { line.connectTimeout = 4_000; line.readTimeout = 4_000; if (line.responseCode == 200) line.inputStream.use { BitmapFactory.decodeStream(it) }?.let { return it } } finally { line.disconnect() }
        } catch (_: IOException) {}
        return null
    }

    /** The brightest of every row, but for a few specks. */
    private fun bar(still: Bitmap): Float? {
        val small = Bitmap.createScaledBitmap(still, 160, still.height, true); val line = IntArray(160)
        return bar(IntArray(small.height) { y ->
            small.getPixels(line, 0, 160, 0, y, 160, 1)
            val values = (2 until 158 step 2).map { x -> line[x].let { maxOf(it shr 16 and 255, it shr 8 and 255, it and 255) } }.sorted()
            values[values.size - 1 - values.size / 25]
        })
    }
    internal fun bar(rows: IntArray): Float? {
        if (rows.size <= 20) return null
        val top = rows.indexOfFirst { it > 26 }; val last = rows.indexOfLast { it > 26 }
        if (top < 0 || rows.max() <= 70 || rows.count { it > 26 } <= rows.size * 0.4) return null
        return minOf(top, rows.size - 1 - last) / rows.size.toFloat()
    }
    /** Two stills that agree; one alone may be a dark scene. */
    internal fun share(bars: List<Float>): Float? {
        val sorted = bars.sorted()
        val at = (0 until sorted.size - 1).firstOrNull { sorted[it + 1] - sorted[it] <= 0.006f } ?: return null
        val bar = sorted[at + 1]
        return if (bar < 0.015f) 1f else if (bar <= 0.24f) 1 - 2 * (bar + 0.003f) else null
    }
}

/** YouTube slows a request for a whole file down to the pace of the video. Asked for a piece at a time, it comes as fast as it can. */
@OptIn(UnstableApi::class)
internal class PieceSource(headers: Map<String, String>) : DataSource {
    private val line = DefaultHttpDataSource.Factory().setDefaultRequestProperties(headers).setAllowCrossProtocolRedirects(true).createDataSource()
    private lateinit var asked: DataSpec
    private var at = 0L
    private var end = C.LENGTH_UNSET.toLong()
    private var left = 0L
    private var opened = false

    override fun addTransferListener(listener: TransferListener) = line.addTransferListener(listener)
    override fun getUri() = line.uri
    override fun getResponseHeaders(): Map<String, List<String>> = line.responseHeaders

    override fun open(spec: DataSpec): Long {
        asked = spec
        at = spec.position
        val whole = spec.uri.getQueryParameter("clen")?.toLongOrNull()
        end = when { spec.length != C.LENGTH_UNSET.toLong() -> at + spec.length; whole != null -> whole; else -> C.LENGTH_UNSET.toLong() }
        if (end < 0) { opened = true; left = line.open(spec); return left.also { if (left < 0) left = Long.MAX_VALUE } }
        piece()
        return end - spec.position
    }
    private fun piece() {
        if (opened) line.close()
        val count = minOf(MusicVideo.PIECE, end - at)
        opened = true
        left = count
        if (count > 0) line.open(asked.buildUpon().setPosition(at).setLength(count).build())
    }
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (left == 0L) { if (end < 0 || at >= end) return C.RESULT_END_OF_INPUT; piece() }
        val got = line.read(buffer, offset, minOf(length.toLong(), left).toInt())
        if (got == C.RESULT_END_OF_INPUT) { if (end < 0) return got; throw IOException("cut short") }
        at += got
        if (left != Long.MAX_VALUE) left -= got
        return got
    }
    override fun close() { if (opened) { opened = false; line.close() } }
}
