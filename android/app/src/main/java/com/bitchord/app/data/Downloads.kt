package com.bitchord.app.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.bitchord.app.App
import com.bitchord.app.Screen
import com.bitchord.app.R
import com.bitchord.app.player.Log
import com.bitchord.app.player.Lyrics
import com.bitchord.app.player.NetworkState
import com.bitchord.app.player.Player
import com.bitchord.app.player.QualitySearch
import com.bitchord.app.player.QueueEntry
import com.bitchord.app.player.ResolvedSource
import com.bitchord.app.player.StreamCache
import com.bitchord.app.player.StreamError
import com.bitchord.app.player.Streams
import com.bitchord.app.ui.kit.Alerts
import com.bitchord.app.ui.kit.Pictures
import com.bitchord.app.ui.kit.Toast
import com.bitchord.app.ui.kit.tr
import com.bitchord.nativecore.writeTrackTagsWithLyrics
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** Songs kept for good, each a file of its own with its words, name and cover inside. */
object Downloads {
    @Serializable
    data class Saved(val entry: QueueEntry, val path: String, val bytes: Long, val at: Long, val codec: String? = null, val kbps: Int = 0, val loudnessDb: Double? = null, val original: Boolean = false)
    /** A list downloaded as a whole: it stays together, and what is added to it later comes too. */
    @Serializable
    data class Collection(val browseId: String, val title: String, val subtitle: String = "", val art: String? = null, val songs: List<String>, val at: Long)
    @Serializable
    private data class Index(val saved: List<Saved> = emptyList(), val collections: List<Collection> = emptyList(), val waiting: List<QueueEntry> = emptyList())

    sealed interface State {
        data object Queued : State
        class Running(val fraction: Float) : State
        class Failed(val reason: String) : State
    }

    var saved by mutableStateOf<Map<String, Saved>>(emptyMap()); private set
    var collections by mutableStateOf<List<Collection>>(emptyList()); private set
    /** What is on its way, in the order it was asked for. */
    val jobs = mutableStateMapOf<String, Pair<QueueEntry, State>>()
    var order by mutableStateOf<List<String>>(emptyList()); private set
    /** The songs, the newest first. */
    val entries: List<QueueEntry> get() = saved.values.sortedByDescending { it.at }.map { it.entry }
    val waiting: List<Pair<QueueEntry, State>> get() = order.mapNotNull(jobs::get)
    private val running = HashMap<String, Job>()
    private val turns = Semaphore(2)
    private val folder: File by lazy { File(App.instance.filesDir, "downloads").apply { mkdirs() } }

    var wifiOnly: Boolean get() = Prefs.bool("wifi_only_downloads", true); set(value) { Prefs.put("wifi_only_downloads", value); if (!value) resumeWaiting() }

    fun load() {
        val index = Files.read("downloads.json", Index.serializer()) ?: return
        saved = index.saved.filter { File(it.path).length() == it.bytes }.associateBy { it.entry.id }
        collections = index.collections
        for (entry in index.waiting) if (entry.id !in saved) { jobs[entry.id] = entry to State.Queued; order = order + entry.id }
        Player.scope.launch { delay(6_000); resumeWaiting() }
    }

    private fun save() = Files.write("downloads.json", Index.serializer(), Index(saved.values.toList(), collections, order.mapNotNull { jobs[it]?.first }))

    fun holds(entry: QueueEntry) = entry.id in saved
    fun state(entry: QueueEntry): State? = jobs[entry.id]?.second
    val totalBytes: Long get() = saved.values.sumOf { it.bytes }

    suspend fun playable(entry: QueueEntry, onlyOriginal: Boolean): ResolvedSource? {
        val it = saved[entry.id] ?: return null
        if (onlyOriginal && !it.original || withContext(Dispatchers.IO) { File(it.path).length() } != it.bytes) return null
        return ResolvedSource(it.path, kbps = it.kbps, codec = it.codec, seconds = entry.durationSeconds.toInt().takeIf { s -> s > 0 }, loudnessDb = it.loudnessDb, origin = ResolvedSource.Origin.Local, youtubeVideoId = entry.videoId)
    }

    // ---- Asking ------------------------------------------------------------

    private val held: Boolean get() = !NetworkState.connected || wifiOnly && NetworkState.metered

    /** Says what came of it. */
    fun ask(entry: QueueEntry) {
        when {
            entry.isLocal -> return
            holds(entry) || state(entry) is State.Queued || state(entry) is State.Running -> Toast.show(tr("%@ is already downloading or downloaded", entry.title), Toast.Kind.Info)
            wifiOnly && NetworkState.metered -> Toast.failure(tr("Downloads are limited to Wi-Fi. Turn that off in Settings to use mobile data."))
            else -> { queue(listOf(entry)); Toast.show(tr("Downloading %@", entry.title)) }
        }
    }

    private fun queue(entries: List<QueueEntry>) {
        for (entry in entries) {
            if (entry.isLocal || holds(entry) || running[entry.id]?.isActive == true) continue
            jobs[entry.id] = entry.copy(fromAutoplay = false, contextOrder = null) to State.Queued
            if (entry.id !in order) order = order + entry.id
        }
        save()
        resumeWaiting()
    }

    fun collection(browseId: String) = collections.firstOrNull { it.browseId == browseId }
    fun songs(collection: Collection): List<QueueEntry> = collection.songs.mapNotNull { saved[it]?.entry }

    fun ask(browseId: String, title: String, subtitle: String = "", art: String? = null, songs: List<QueueEntry>? = null) {
        if (wifiOnly && NetworkState.metered) return Toast.failure(tr("Downloads are limited to Wi-Fi. Turn that off in Settings to use mobile data."))
        Toast.show(tr("Downloading %@", title))
        Player.scope.launch {
            val all = songs ?: try { YouTube.songs(browseId).second } catch (e: CancellationException) { throw e } catch (e: Exception) { return@launch Toast.failure(tr("Couldn't load %@", title)) }
            collections = collections.filter { it.browseId != browseId } + Collection(browseId, title, subtitle, art ?: all.firstOrNull()?.thumbnailUrl, all.map { it.id }, System.currentTimeMillis())
            queue(all)
        }
    }

    fun retry(id: String) { val entry = jobs[id]?.first ?: return; queue(listOf(entry)) }
    fun retryAll() = queue(jobs.values.filter { it.second is State.Failed }.map { it.first })

    fun resumeWaiting() {
        if (held) return
        for (id in order) {
            val (entry, state) = jobs[id] ?: continue
            if (state != State.Queued || running[id]?.isActive == true) continue
            running[id] = Player.scope.launch { turns.withPermit { fetch(entry) } }
        }
        if (running.values.any { it.isActive }) DownloadService.start()
    }

    fun cancel(id: String) {
        running.remove(id)?.cancel()
        jobs.remove(id); order = order - id
        Streams.pinned -= id; Streams.release()
        save()
    }
    fun cancelAll() = order.toList().forEach(::cancel)

    // ---- Doing it ----------------------------------------------------------

    private suspend fun fetch(entry: QueueEntry) {
        val id = entry.id
        jobs[id] = entry to State.Running(0f)
        Streams.pinned += id
        try {
            // What was heard already is not fetched a second time.
            val first = withContext(Dispatchers.IO) { Streams.resolve(entry) }
            val arriving = File(first.source)
            while (!Streams.settled(first.source)) {
                if (Streams.failed(first.source)) throw StreamError(tr("The download stopped before its end."))
                val whole = withContext(Dispatchers.IO) { runCatching { File(arriving.path + ".len").readText().trim().toLong() }.getOrNull() } ?: 0L
                if (whole > 0) jobs[id] = entry to State.Running((arriving.length() / whole.toFloat()).coerceIn(0f, 0.99f))
                delay(400)
            }
            // The best copy the listener's sources have, checked against this one.
            val source = QualitySearch.forKeeping(entry, first) { id in jobs } ?: first
            val from = File(source.source)
            val codec = source.codec ?: withContext(Dispatchers.IO) { StreamCache.noteAt(from.path)?.codec }
            val kept = withContext(Dispatchers.IO) {
                val name = MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).take(16).joinToString("") { "%02x".format(it) }
                val to = File(folder, "$name.${from.extension.ifEmpty { "m4a" }}")
                val part = File(to.path + ".part")
                from.copyTo(part, true)
                if (!part.renameTo(to)) throw StreamError(tr("There is no storage left on this device."))
                dress(to, entry)
                Saved(entry, to.path, to.length(), System.currentTimeMillis(), codec, source.kbps, source.loudnessDb, source.origin != ResolvedSource.Origin.Substitute)
            }
            saved = saved + (id to kept)
            jobs.remove(id); order = order - id
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.note("not downloaded: $e", id)
            jobs[id] = entry to State.Failed(e.message ?: "$e")
        } finally {
            Streams.pinned -= id
            running.remove(id)
            save()
        }
    }

    /** Name, cover and words go into the file, for whatever plays it later. */
    private suspend fun dress(file: File, entry: QueueEntry) {
        val cover = Pictures.bitmap(entry.thumbnailUrl, 1200)?.let { picture -> ByteArrayOutputStream().also { picture.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }.toByteArray() } ?: ByteArray(0)
        val words = Lyrics.known(entry.id)
        val timed = words?.takeIf { lines -> lines.any { it.timeMs > 0 } }?.joinToString("\n") { "[%02d:%02d.%02d]%s".format(it.timeMs / 60_000, it.timeMs / 1000 % 60, it.timeMs / 10 % 100, it.text) }
        runCatching { writeTrackTagsWithLyrics(file.path, entry.title, entry.artist, entry.albumName.orEmpty(), cover, words?.joinToString("\n") { it.text }, timed) }
    }

    // ---- Letting go --------------------------------------------------------

    fun delete(ids: kotlin.collections.Collection<String>) {
        for (id in ids) saved[id]?.let { File(it.path).delete() }
        saved = saved - ids.toSet()
        collections = collections.filter { list -> list.songs.any { it in saved || it in jobs } }
        save()
    }

    fun delete(collection: Collection) {
        val others = collections.filter { it.browseId != collection.browseId }
        collections = others
        val shared = others.flatMap { it.songs }.toSet()
        collection.songs.filter { it in jobs && it !in shared }.forEach(::cancel)
        delete(collection.songs.filter { it !in shared })
    }

    fun confirmDelete(entry: QueueEntry) = Alerts.confirm(tr("Delete the download?"), tr("“%@” will be removed from this device. It will download again when played.", entry.title), tr("Delete Download")) {
        delete(listOf(entry.id)); Toast.show(tr("Deleted %@", entry.title))
    }

    val busy: Boolean get() = jobs.values.any { it.second is State.Running || it.second == State.Queued && !held }
}

/** Keeps the phone from stopping a download that goes on behind another app, and shows how far it is. */
class DownloadService : Service() {
    private var follow: Job? = null
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("downloads", tr("Downloads"), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        runCatching { if (Build.VERSION.SDK_INT >= 29) startForeground(7, note(0), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(7, note(0)) }.onFailure { stopSelf(); return START_NOT_STICKY }
        if (follow == null) follow = Player.scope.launch {
            while (Downloads.busy) { val run = Downloads.jobs.values.map { it.second }.filterIsInstance<Downloads.State.Running>(); manager.notify(7, note((run.sumOf { it.fraction.toDouble() } / maxOf(1, run.size) * 100).toInt())); delay(1_500) }
            stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun note(percent: Int): Notification {
        val now = Downloads.jobs.values.firstOrNull { it.second is Downloads.State.Running }?.first
        return Notification.Builder(this, "downloads").setSmallIcon(R.drawable.media3_notification_small_icon).setContentTitle(now?.title ?: tr("Downloads")).setContentText(now?.artist)
            .setProgress(100, percent, percent == 0).setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(PendingIntent.getActivity(this, 2, Intent(this, Screen::class.java), PendingIntent.FLAG_IMMUTABLE)).build()
    }

    override fun onTimeout(startId: Int, type: Int) = stopSelf()
    override fun onDestroy() { follow?.cancel(); follow = null; super.onDestroy() }

    companion object {
        fun start() { runCatching { App.instance.startForegroundService(Intent(App.instance, DownloadService::class.java)) } }
    }
}
