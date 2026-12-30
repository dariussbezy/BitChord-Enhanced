package com.bitchord.app.player

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.bitchord.app.data.Auth
import com.bitchord.app.data.Files
import com.bitchord.app.data.LikedSongs
import com.bitchord.app.data.Likes
import com.bitchord.app.data.Listening
import com.bitchord.app.data.Look
import com.bitchord.app.data.PlayerSwitch
import com.bitchord.app.data.Prefs
import com.bitchord.app.ui.kit.tr
import com.bitchord.nativecore.EngineCallback
import com.bitchord.nativecore.KaraokeStatusRec
import com.bitchord.nativecore.LoadRequest
import com.bitchord.nativecore.MixStateRec
import com.bitchord.nativecore.NerdStatsRec
import com.bitchord.nativecore.PlaybackState
import com.bitchord.nativecore.PlayerEngine
import com.bitchord.nativecore.TrackEndReason
import com.bitchord.nativecore.TrackInfoRec
import com.bitchord.nativecore.TransitionPlanRec
import com.bitchord.nativecore.TransitionStyleRec
import com.bitchord.nativecore.setAutomixWishes
import com.music.bitchord.data.innertube.PlaybackTrackerBridge
import com.music.bitchord.data.innertube.PlayerBridge
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.playback.OriginalVersion
import com.music.bitchord.data.scrobbling.ResonanceManager
import com.music.bitchord.data.scrobbling.ScrobbleBridge
import com.music.bitchord.data.settings.PlatformSettings
import com.music.bitchord.playback.QueueBuilderBridge
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** Why it stands still: only some of these may be undone by the phone itself. */
enum class PauseCause { None, User, Interruption, RouteLost, SleepTimer }

class Window(val start: Double, val end: Double)

/**
 * The player: the queue, the song playing, the one after it, and how one goes
 * into the other. Everything here runs on the main thread; what takes time is
 * handed to the engine's own line ([Gate]) or to a background task.
 */
object Player {
    val scope: CoroutineScope = MainScope()
    /** Null only where screens are drawn without a phone. */
    var engine: PlayerEngine? = null; private set
    internal val gate = Gate()
    private var started = false
    private var starting: Job? = null

    // ---- What the screens show ---------------------------------------------

    var state by mutableStateOf(PlaybackState.STOPPED); private set
    var current by mutableStateOf<QueueEntry?>(null); private set
    var queue by mutableStateOf<List<QueueEntry>>(emptyList()); private set
    var playingIndex by mutableIntStateOf(0); private set
    var positionSecond by mutableDoubleStateOf(0.0); private set
    var duration by mutableDoubleStateOf(0.0); private set
    var lastError by mutableStateOf<String?>(null)
    var repeat by mutableStateOf(RepeatMode.Off); private set
    var shuffle by mutableStateOf(false); private set
    var context by mutableStateOf<String?>(null); private set
    var contextId by mutableStateOf<String?>(null); private set
    var nerd by mutableStateOf<NerdStatsRec?>(null); private set
    var transitionWindow by mutableStateOf<Window?>(null); private set
    var mixing by mutableStateOf(false); private set
    var plan by mutableStateOf<TransitionPlanRec?>(null); private set
    var planReason by mutableStateOf<String?>(null); private set
    var speed by mutableDoubleStateOf(1.0); private set
    var pitch by mutableStateOf(0f); private set
    var autoplay by mutableStateOf(true); private set
    var automix by mutableStateOf(true); private set
    var karaoke by mutableStateOf(false); private set
    var karaokeStatus by mutableStateOf<KaraokeStatusRec?>(null); private set
    var sleepAt by mutableStateOf<Long?>(null); private set
    var sleepAfterTrack by mutableStateOf(false); private set
    var mixesWithOthers by mutableStateOf(false); private set
    /** What is known of where each song came from. */
    val origins = HashMap<String, ResolvedSource>()

    val isPlaying: Boolean get() = state == PlaybackState.PLAYING
    val isBuffering: Boolean get() = state == PlaybackState.BUFFERING
    val canNext: Boolean get() = playingIndex + 1 < queue.size || repeat == RepeatMode.All && queue.isNotEmpty() || repeat == RepeatMode.One && automix && current != null
    val canPrevious: Boolean get() = playingIndex > 0 || contextBase > 0 || repeat == RepeatMode.All && queue.isNotEmpty()
    val isLiked: Boolean get() = current?.let(Likes::liked) ?: false

    // ---- What it keeps to itself -------------------------------------------

    private var position = 0.0
    private var sampledAt = 0L
    internal var playGeneration = 0L; private set
    private var resumeGeneration = 0L
    internal var loadedId: String? = null; private set
    internal var loadedPath: String? = null; private set
    private var loadedHeaders: Map<String, String> = emptyMap()
    private val armedHeaders = HashMap<String, Map<String, String>>()
    private var holdAfterLoad = false
    private var loadingGeneration: Long? = null
    private var restored: Pair<String, Double>? = null
    private var needsFresh = false
    private var historyId: String? = null
    private var pauseCause = PauseCause.None
    private var interrupted = false
    private var automaticLoad: String? = null
    private var automaticSkips = 0
    private val unplayable = HashMap<String, Long>()
    private val retried = HashMap<String, Long>()
    private var recoveries = 0
    private var stillAt = -1.0
    private var stillSince = 0L
    private var waitingForNetwork: Pair<String, Double>? = null
    private var pathChanges = 0
    private var scrobbled = false
    private var resonated = false
    private var mixUntil = 0L
    private var lastSkip = 0L
    internal var nextJob: Job? = null
    internal var nextRevision = 0L
    private var warmJob: Job? = null
    private var warmedFor = ""
    private var clock: Job? = null
    /** The phone's own Dolby decoder, for the song it plays. */
    internal var dolby: Dolby? = null; private set
    /** The engine rests: a receiver or the Dolby decoder has the song. */
    private val elsewhere: Boolean get() = Cast.casting || dolby != null
    /** The screen is off or another app is in front. */
    var away = false; set(value) { if (field != value) { field = value; paceClock() } }
    /** Somebody looks at the numbers of the sound. */
    var statsWatched = 0

    val hooks = Hooks()
    /** What follows the song: the system's player, the lyrics, the party. */
    class Hooks {
        val songChanged = mutableListOf<(QueueEntry?) -> Unit>()
        val changed = mutableListOf<() -> Unit>()
        /** Once a second while a song plays. */
        val second = mutableListOf<() -> Unit>()
        /** The listener pressed something, as opposed to the party. */
        var intent: () -> Unit = {}
    }

    private fun announce() = hooks.changed.forEach { it() }

    // ---- Beginning ---------------------------------------------------------

    fun install(engine: PlayerEngine?) {
        this.engine = engine
        speed = PlatformSettings.getFloat("playback_speed", 1f).toDouble().coerceIn(0.5, 2.0)
        pitch = PlatformSettings.getFloat("pitch_semitones", 0f).coerceIn(-12f, 12f)
        autoplay = Prefs.bool("autoplay", true)
        automix = Prefs.bool("smart_fade_enabled", true)
        mixesWithOthers = Prefs.bool("session_mixes_with_others")
        engine?.registerCallback(object : EngineCallback {
            override fun onStateChanged(state: PlaybackState) { scope.launch { engineState(state) } }
            override fun onTrackEnded(reason: TrackEndReason, source: String) { scope.launch { trackEnded(reason, source) } }
            override fun onError(message: String) { Log.note("engine error: $message"); scope.launch { lastError = message } }
            override fun onHandoff(info: TrackInfoRec) { scope.launch { handedOff(info) } }
            override fun onDurationChanged(seconds: Double) { scope.launch { duration = seconds; showWindow(); announce(); Lyrics.durationKnown() } }
        })
        applyWishes()
        applyVolume()
        restore()
        Auth.onSessionChange += { warmedFor = "" }
    }

    fun applyWishes() { engine?.let { setAutomixWishes(Look.on(PlayerSwitch.FreeJoins), Look.on(PlayerSwitch.SpeedsUp)) } }

    /** The engine and its output open when something is first played, not with the app. */
    private fun startEngine() {
        if (started) return
        started = true
        val engine = engine ?: return
        starting = scope.launch(Dispatchers.IO) {
            try {
                engine.setOutputPcmMode("FLOAT_32")
                engine.setAutomixPerformance(Prefs.string("automix_performance", "BALANCED"))
                engine.setAutomixPhraseBars(PlatformSettings.getInt("automix_phrase_bars", 0).let { if (it == 8 || it == 16) it else 0 }.toUInt())
                engine.setAutomixLoopmixEnabled(false)
                engine.start(null, null)
                Sound.applyAll(engine)
                engine.setCrossfadeWindow(PlatformSettings.getInt("crossfade_seconds", 0).toDouble())
                engine.setSkipSilence(Prefs.bool("skip_silence"))
                engine.setPlaybackSpeed(speed.toFloat())
                engine.setPitchSemitones(pitch)
                engine.setSkipMixEnabled(Prefs.bool("automix_on_skip"))
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { started = false; lastError = tr("Audio engine failed to start: %@", e.message ?: "$e") }
                throw CancellationException("no engine")
            }
        }
        scope.launch { Models.load(); if (automix) prepareNext() }
        paceClock()
    }

    // ---- The clock ---------------------------------------------------------

    /** Four times a second while the player is watched, once when it is not. */
    private fun paceClock() {
        if (!started) return
        clock?.cancel()
        clock = scope.launch {
            while (true) {
                tick()
                val quick = (isPlaying || isBuffering) && (!away || FloatingLyrics.on)
                delay(if (quick) 250 else 1000)
                if (!isPlaying && !isBuffering && waitingForNetwork == null && sleepAt == null) break
            }
        }
    }

    private var secondAt = 0L

    private fun tick() {
        val engine = engine ?: return
        val now = SystemClock.elapsedRealtime()
        sleepAt?.let { if (System.currentTimeMillis() >= it) { sleepAt = null; pause(PauseCause.SleepTimer) } else if (it - System.currentTimeMillis() < 10_000) engine.setSleepGain((it - System.currentTimeMillis()) / 10_000f) }
        if (!elsewhere) watchStream(engine, now)
        if (!isPlaying) return
        setPosition(now())
        if (mixing && (mixUntil < now || engine.mixState() == null && mixUntil - now < 0)) endMix()
        if (now - secondAt < 900) return
        secondAt = now
        val stats = if (Cast.casting) null else dolby?.stats ?: engine.nerdStats()
        if (stats == null) nerd = null else if (statsWatched > 0 || nerd == null || nerd?.codec != stats.codec || nerd?.kbps != stats.kbps || nerd?.sampleRate != stats.sampleRate) nerd = stats
        val song = current ?: return
        Listening.sample(song, duration)
        historyId?.let { PlaybackTrackerBridge.onProgress(it, position.toLong()) }
        scrobble(song)
        if (now % 5000 < 1000) savePosition()
        BestPart.passed(position)
        hooks.second.forEach { it() }
    }

    private fun setPosition(seconds: Double) {
        position = if (seconds.isFinite()) seconds else 0.0
        sampledAt = SystemClock.elapsedRealtime()
        val whole = kotlin.math.floor(position)
        if (whole != positionSecond) positionSecond = whole
    }

    /** Where the listener is, to the frame: what lyrics follow. */
    fun heard(): Double = if (!isPlaying) position else Cast.position ?: dolby?.position ?: engine?.heardPositionSeconds() ?: position
    fun now(): Double = if (!isPlaying) position else Cast.position ?: dolby?.position ?: engine?.positionSeconds() ?: position
    fun mixState(): MixStateRec? = if (elsewhere) null else engine?.mixState()

    // ---- Playing a list ----------------------------------------------------

    internal var contextEntries: List<QueueEntry> = emptyList(); private set
    private var contextOrdered: List<QueueEntry> = emptyList()
    private var contextCursor = 0
    private var contextBase = 0
    private var contextMore: (suspend () -> Pair<List<QueueEntry>, Boolean>)? = null
    private var contextJob: Job? = null
    private var contextGeneration = 0L
    internal var queueRevision = 0L

    val sequencing: Boolean get() = automix && Prefs.bool("automix_smart_sequence", true)

    /**
     * Plays [entries] from [index]. A named list ([listId]) is queued a stretch at
     * a time, and [more] brings the rest of it when the queue comes near its end.
     */
    fun play(
        entries: List<QueueEntry>, index: Int = 0, title: String? = null, listId: String? = null, shuffled: Boolean? = null,
        anywhere: Boolean = false, more: (suspend () -> Pair<List<QueueEntry>, Boolean>)? = null,
    ) {
        hooks.intent()
        if (index !in entries.indices) return
        val wantsShuffle = shuffled ?: shuffle
        if (current?.id == entries[index].id && contextId == listId && listId != null && !anywhere && wantsShuffle == shuffle && (isPlaying || isBuffering)) return
        var list = entries.mapIndexed { order, entry -> entry.copy(contextOrder = order, fromAutoplay = false) }
        contextEntries = list
        var at = index
        if (anywhere && wantsShuffle && !sequencing) { val seed = list.indices.random(); list = listOf(list[seed]) + list.filterIndexed { i, _ -> i != seed }; at = 0 }
        val ordered = QueuePolicy.order(list, at, sequencing, wantsShuffle, tasteScores(list))
        contextGeneration++
        contextJob?.cancel()
        contextJob = null
        contextMore = more
        if (listId != null) {
            contextOrdered = ordered
            val part = QueueWindow.initial(ordered.size, at)
            queue = ordered.slice(part)
            contextBase = part.first
            contextCursor = part.last + 1
            at -= part.first
        } else {
            contextEntries = emptyList(); contextOrdered = emptyList(); contextBase = 0; contextCursor = 0
            queue = ordered
        }
        context = title
        contextId = listId
        shuffle = wantsShuffle
        queueRevision++
        undo = null
        restored = null
        playingIndex = at
        load(at)
        fillWindow()
    }

    fun playRadio(entry: QueueEntry, title: String? = null) = play(listOf(entry), 0, title)

    fun isContext(id: String) = contextId == id && queue.isNotEmpty() && state != PlaybackState.STOPPED

    /** A page's big button: plays its list, or pauses it when it is the one playing. */
    fun toggleContext(entries: List<QueueEntry>, title: String, id: String, shuffled: Boolean? = null, more: (suspend () -> Pair<List<QueueEntry>, Boolean>)? = null) {
        if (isContext(id)) toggle() else play(entries, 0, title, id, shuffled, anywhere = true, more = more)
    }

    private fun fillWindow() {
        if (contextId == null || contextOrdered.isEmpty()) return
        val add = QueueWindow.appendCount(queue.size - playingIndex - 1, contextOrdered.size - contextCursor)
        if (add > 0) {
            val rows = contextOrdered.subList(contextCursor, contextCursor + add)
            // Before what AutoPlay has already put after the list.
            val end = QueuePolicy.upcoming(queue, playingIndex, QueuePolicy.Tier.Autoplay).firstOrNull() ?: queue.size
            queue = queue.subList(0, end) + rows + queue.subList(end, queue.size)
            contextCursor += add
            queueRevision++
        }
        val more = contextMore
        if (more != null && contextJob == null && contextCursor >= contextOrdered.size && queue.size - playingIndex - 1 <= QueueWindow.LOW_WATER) {
            val generation = contextGeneration
            contextJob = scope.launch {
                for (wait in longArrayOf(0, 2_000, 5_000, 15_000)) {
                    delay(wait)
                    val page = try { more() } catch (e: CancellationException) { throw e } catch (_: Exception) { continue }
                    if (generation != contextGeneration) return@launch
                    val known = contextEntries.map { it.id }.toHashSet()
                    val added = page.first.filter { known.add(it.id) }.mapIndexed { i, entry -> entry.copy(contextOrder = contextEntries.size + i, fromAutoplay = false) }
                    contextEntries = contextEntries + added
                    contextOrdered = contextOrdered + added
                    if (!page.second || added.isEmpty()) contextMore = null
                    contextJob = null
                    fillWindow()
                    prepareNext()
                    return@launch
                }
                contextJob = null
            }
        }
    }

    internal fun tasteScores(entries: List<QueueEntry>, fits: Map<Int, Double> = emptyMap()): List<Double> {
        val liked = Listening.affinity()
        val played = Listening.lastPlayed()
        val now = System.currentTimeMillis().toDouble()
        return entries.mapIndexed { index, entry ->
            QueuePolicy.score(fits[index], liked[Listening.primaryArtist(entry.artist)?.lowercase()] ?: 0.0, played[entry.id], now)
        }
    }

    // ---- Loading a song ----------------------------------------------------

    private fun load(index: Int, at: Double = 0.0, fill: Boolean = true, fresh: Boolean = false, keepIntent: Boolean = false, settling: Boolean = false, reuse: ResolvedSource? = null) {
        val entry = queue.getOrNull(index) ?: return
        if (Cast.casting) return loadOnReceiver(index, at, fill)
        val engine = engine
        val silent = !isPlaying && !isBuffering
        val shouldPlay = isPlaying || isBuffering && !holdAfterLoad
        startEngine()
        val starting = starting
        if (current?.id != entry.id || !fresh) recoveries = if (fresh) recoveries else 0
        val outgoing = position
        val wasAudible = isPlaying || state == PlaybackState.PAUSED && loadedId != null
        waitingForNetwork = null
        needsFresh = false
        nextJob?.cancel()
        val generation = ++playGeneration
        resumeGeneration++
        Streams.release(setOf(entry.id))
        // Between two songs with the screen off the output stays open, so that the
        // phone does not take the app for one that has finished.
        val keepsOutput = !silent && away
        if (keepsOutput) gate.advance(generation) { engine?.clearVoices() }
        else { runCatching { engine?.pause() }; gate.advance(generation) { engine?.stop() } }
        endMix()
        dolby?.stop(); dolby = null
        plan = null; planReason = null; transitionWindow = null
        playingIndex = index
        current = entry
        historyId = youtubeId(entry)
        setPosition(at)
        duration = entry.durationSeconds
        lastError = null
        holdAfterLoad = keepIntent && !shouldPlay
        loadingGeneration = generation
        loadedId = null
        loadedPath = null
        loadedHeaders = emptyMap()
        armedHeaders.clear()
        state = PlaybackState.BUFFERING
        Focus.want()
        paceClock()
        if (wasAudible && !fresh) PlaybackTrackerBridge.onTrackChanged(outgoing.toLong())
        songChanged(entry)
        save()
        Autoplay.fill(force = fill && !settling)
        scope.launch {
            try {
                if (settling) { delay(280); if (playGeneration != generation) return@launch; Autoplay.fill(force = true) }
                starting?.join()
                // Without an output the song would run on unheard: once more, and then it waits.
                if (!started && engine != null) { startEngine(); this@Player.starting?.join() }
                if (!started && engine != null) {
                    if (playGeneration == generation) { loadingGeneration = null; holdAfterLoad = false; restored = entry.id to at; state = PlaybackState.PAUSED; announce() }
                    return@launch
                }
                val source = reuse ?: withContext(Dispatchers.IO) { Streams.resolve(entry, fresh) }
                if (playGeneration != generation) return@launch
                origins[entry.id] = source
                if (Dolby.kind(source) != null) {
                    val made = Dolby.open(entry, source, at)
                    if (playGeneration != generation) { made.stop(); return@launch }
                    dolby = made
                    made.onEnd = { if (dolby === made) trackEnded(TrackEndReason.NATURAL, "") }
                    made.onFailure = { why -> if (dolby === made) { made.stop(); dolby = null; state = PlaybackState.BUFFERING; failed(entry, StreamError(tr("The audio stream failed; requesting a fresh stream."), why)) } }
                    made.speed(speed.toFloat())
                    gain()
                    val hold = holdAfterLoad
                    if (!hold) made.play()
                    loaded(entry, index, made.info, at, source.headers)
                    if (hold) { holdAfterLoad = false; state = PlaybackState.PAUSED; announce(); save() }
                    return@launch
                }
                val info = gate.perform(generation) {
                    engine!!.loadTrackPaused(request(entry, source, at))
                } ?: return@launch
                if (playGeneration != generation) return@launch
                val hold = holdAfterLoad
                if (!hold) { if (silent) engine!!.riseOnPlay(Sound.startFade); engine!!.play() }
                loaded(entry, index, info, at, source.headers)
                if (hold) { holdAfterLoad = false; engine!!.pause(); state = PlaybackState.PAUSED; announce(); save() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (playGeneration == generation) failed(entry, e)
            }
        }
    }

    internal fun request(entry: QueueEntry, source: ResolvedSource, at: Double, plan: TransitionPlanRec? = null) = LoadRequest(
        source.source, entry.title, entry.artist, at, plan, source.headers, source.kbps.coerceAtLeast(0).toUInt(), source.loudnessDb,
        entry.durationSeconds.takeIf { it > 0 } ?: source.seconds?.toDouble(),
    )

    private fun loaded(entry: QueueEntry, index: Int, info: TrackInfoRec, at: Double, headers: Map<String, String>) {
        // For a report: how long the output keeps the sound, by its own word and as the lyrics count it.
        if (engine != null && dolby == null) scope.launch {
            var counted = -1
            val route = Route.key
            // Early for what the song began with, later for what it settled on.
            for (wait in listOf(2_000L, 8_000L, 20_000L)) {
                delay(wait)
                val engine = engine
                if (engine == null || loadedId != entry.id || !isPlaying || Route.key != route) return@launch
                val now = (engine.outputDelaySeconds() * 1000).toInt()
                if (kotlin.math.abs(now - counted) > 15) Log.note("output: ${Route.name} holds ${(engine.statedOutputDelaySeconds() * 1000).toInt()} ms, counted as $now ms", entry.id)
                counted = now
                if (wait > 2_000) Route.remember(now / 1000.0)
            }
        }
        loadingGeneration = null
        playingIndex = index
        loadedId = entry.id
        loadedPath = info.source
        loadedHeaders = headers
        automaticLoad = null
        automaticSkips = 0
        stillAt = -1.0
        duration = info.durationSeconds.takeIf { it > 0 } ?: entry.durationSeconds
        setPosition(at)
        state = PlaybackState.PLAYING
        pauseCause = PauseCause.None
        lastError = null
        if (dolby == null) Sound.songStarted(engine)
        nerd = dolby?.stats ?: engine?.nerdStats()
        began(entry)
        announce()
        save()
        paceClock()
        fillWindow()
        prepareNext()
        if (dolby == null) Autoplay.sequence()
        Lyrics.audioReady()
        if (dolby == null) QualitySearch.look(entry)
    }

    private fun began(entry: QueueEntry) {
        val source = origins[entry.id]
        Log.note("resolved ${source?.origin?.name?.lowercase() ?: "unknown"} ${if (source?.lossless == true) "${source.codec ?: "FLAC"} · lossless" else "${nerd?.kbps?.toInt() ?: 0} kbps"} \"${entry.title}\"", entry.id)
        Log.note("quality-start measured_codec=${nerd?.codec ?: ""} ", entry.id)
        scrobbled = false; resonated = false
        historyId?.let { QueueBuilderBridge.rememberPlayed(it); PlaybackTrackerBridge.onPlaying(it) }
        ScrobbleBridge.nowPlaying(entry.artist, entry.title, entry.albumName, duration.toInt(), 0)
    }

    private fun songChanged(entry: QueueEntry?) {
        hooks.songChanged.forEach { it(entry) }
        announce()
    }

    fun youtubeId(entry: QueueEntry): String? = if (entry.source.startsWith("yt:")) entry.videoId else null

    private fun failed(entry: QueueEntry, error: Exception) {
        loadingGeneration = null
        val held = holdAfterLoad
        holdAfterLoad = false
        val message = error.message ?: "$error"
        Log.note("could not play ${entry.title}: ${(error as? StreamError)?.raw ?: message}", entry.id)
        if (automaticLoad == entry.id && isBuffering && automaticSkips < 3 && setAside(entry, error)) {
            nextPlayable(playingIndex)?.let { next ->
                automaticSkips++
                automaticLoad = queue[next].id
                return load(next)
            }
        }
        automaticLoad = null
        restored = entry.id to position
        needsFresh = true
        val now = SystemClock.elapsedRealtime()
        val worth = NetworkState.connected && !NetworkState.offline && !entry.isLocal && (error as? StreamError)?.botCheck != true &&
            now - (retried[entry.id] ?: -60_000L) >= 60_000
        if (isBuffering && !held && worth) {
            retried[entry.id] = now
            val generation = playGeneration
            scope.launch {
                delay(1_200)
                if (playGeneration != generation || !isBuffering) return@launch
                youtubeId(entry)?.let(PlayerBridge::forgetPlaybackUrl)
                load(playingIndex, position, fill = false, fresh = true)
            }
            return
        }
        lastError = tr("Couldn't play “%@” — %@", entry.title, message)
        if (!isBuffering) return
        state = PlaybackState.STOPPED
        loadedId = null
        gate.advance(playGeneration) { engine?.stop() }
        Focus.release()
        announce()
    }

    private fun setAside(entry: QueueEntry, error: Exception): Boolean {
        if (!NetworkState.connected || (error as? StreamError)?.botCheck == true) return false
        unplayable[entry.id] = System.currentTimeMillis() + 600_000
        return true
    }

    // ---- The buttons -------------------------------------------------------

    fun toggle() {
        interrupted = false
        hooks.intent()
        if (Cast.casting) return Cast.toggle()
        val song = current
        if (isBuffering) {
            holdAfterLoad = true
            pauseCause = PauseCause.User
            state = PlaybackState.PAUSED
            return announce()
        }
        if (holdAfterLoad && loadingGeneration == playGeneration) {
            holdAfterLoad = false
            state = PlaybackState.BUFFERING
            Focus.want()
            paceClock()
            return announce()
        }
        if (song == null) { if (queue.isNotEmpty()) load(playingIndex.coerceIn(queue.indices), fill = false); return }
        if (loadedId != song.id) {
            // It did not play and is asked for by hand: not from memory then.
            if (!lastError.isNullOrEmpty()) song.videoId?.let(PlayerBridge::askAnew)
            val at = restored?.takeIf { it.first == song.id }?.second ?: position
            restored = null
            return load(playingIndex, at, fill = false, fresh = needsFresh)
        }
        if (isPlaying) pause(PauseCause.User) else resume()
    }

    private fun resume() {
        val engine = engine ?: return
        if (!Focus.want()) return
        val generation = playGeneration
        val intent = ++resumeGeneration
        state = PlaybackState.PLAYING
        pauseCause = PauseCause.None
        Listening.resumed()
        paceClock()
        announce()
        dolby?.let { return it.play() }
        scope.launch {
            try {
                gate.perform(generation) {
                    if (resumeGeneration == intent) { engine.riseOnPlay(Sound.startFade); engine.play() }
                }
            } catch (e: Exception) {
                if (resumeGeneration == intent) { state = PlaybackState.PAUSED; lastError = tr("Audio output could not resume: %@", e.message ?: "$e"); announce() }
            }
        }
    }

    fun pause(cause: PauseCause = PauseCause.User) {
        // Headphones pulled out of the phone do not silence the television.
        if (Cast.casting) { if (cause == PauseCause.User || cause == PauseCause.SleepTimer) Cast.pause(); return }
        if (!isPlaying && !isBuffering) return
        val loading = isBuffering
        resumeGeneration++
        interrupted = cause == PauseCause.Interruption
        pauseCause = cause
        waitingForNetwork = null
        if (!loading) setPosition(now())
        state = PlaybackState.PAUSED
        dolby?.pause()
        runCatching { engine?.pause() }
        if (loading) {
            playGeneration++
            loadedId = null
            restored = current?.let { it.id to position }
            gate.advance(playGeneration) { engine?.stop() }
        }
        if (cause != PauseCause.Interruption) Focus.release()
        engine?.setSleepGain(1f)
        announce()
        save()
        Listening.save()
    }

    /** Another app took the sound for a moment and has given it back. */
    internal fun interruptionEnded() { if (interrupted && state == PlaybackState.PAUSED) { interrupted = false; toggle() } }

    /** A headset came: plays on if that is wished and the listener did not stop it themself. */
    internal fun bluetoothArrived() {
        if (Prefs.bool("autoplay_on_bluetooth") && state == PlaybackState.PAUSED && current != null && pauseCause == PauseCause.RouteLost) toggle()
    }

    fun next() { hooks.intent(); advance(byListener = true) }

    private fun advance(byListener: Boolean) {
        if (queue.isEmpty()) return
        val settling = byListener && skippedAgain()
        val target = nextPlayable(playingIndex) ?: when {
            byListener && playingIndex + 1 < queue.size -> playingIndex + 1
            repeat == RepeatMode.All -> 0
            else -> return
        }
        if (skipToArmed(target)) return Autoplay.fill(force = byListener)
        load(target, fill = byListener, settling = settling)
    }

    private fun skippedAgain(): Boolean {
        val now = SystemClock.elapsedRealtime()
        return (now - lastSkip < 700).also { lastSkip = now }
    }

    /** The next song stands ready in the engine: it starts without a gap. */
    private fun skipToArmed(target: Int): Boolean {
        val engine = engine ?: return false
        if (elsewhere) return false
        val entry = queue[target]
        if (!isPlaying || loadedId == null || loadedId != current?.id) return false
        val armed = engine.pendingTrack() ?: return false
        if (armed.title != entry.title || armed.artist != entry.artist) return false
        val info = runCatching { engine.skipToPending() }.getOrNull() ?: return false
        if (info.title != entry.title || info.artist != entry.artist) { load(target, fill = false); return true }
        playGeneration++
        resumeGeneration++
        gate.invalidate(playGeneration)
        runCatching { engine.play() }
        val headers = armedHeaders.remove(info.source).orEmpty()
        PlaybackTrackerBridge.onTrackChanged(position.toLong())
        endMix()
        plan = null; transitionWindow = null
        current = entry
        historyId = youtubeId(entry)
        songChanged(entry)
        loaded(entry, target, info, 0.0, headers)
        return true
    }

    fun previous() {
        hooks.intent()
        if (now() > 10) return seek(0.0)
        val settling = skippedAgain()
        when {
            playingIndex > 0 -> load(playingIndex - 1, settling = settling)
            contextId != null && contextBase > 0 -> {
                contextBase--
                queue = listOf(contextOrdered[contextBase]) + queue
                load(0, settling = settling)
            }
            repeat == RepeatMode.All && queue.size > 1 -> load(queue.size - 1, settling = settling)
            else -> seek(0.0)
        }
    }

    fun playAt(index: Int) {
        hooks.intent()
        if (index !in queue.indices) return
        if (!skipToArmed(index)) load(index)
    }

    fun seek(to: Double) {
        if (!to.isFinite()) return
        val seconds = to.coerceIn(0.0, if (duration > 0) duration else Double.MAX_VALUE)
        hooks.intent()
        if (Cast.casting) { Lyrics.sought(seconds); return Cast.seek(seconds) }
        if (loadedId == null || loadedId != current?.id) {
            current?.let { restored = it.id to seconds; setPosition(seconds) }
            return announce()
        }
        if (seconds <= 0.1 && position > 10 && isPlaying) historyId?.let { PlaybackTrackerBridge.onTrackChanged(position.toLong()); PlaybackTrackerBridge.onPlaying(it) }
        Lyrics.sought(seconds)
        dolby?.seek(seconds) ?: engine?.seek(seconds)
        setPosition(seconds)
        stillAt = -1.0
        announce()
        if (repeat == RepeatMode.One && Lyrics.loop == null) prepareNext()
    }

    fun cycleRepeat() {
        val was = repeat
        repeat = RepeatMode.entries[(was.ordinal + 1) % 3]
        if (repeat == RepeatMode.All) Autoplay.putAway() else if (was == RepeatMode.All) Autoplay.bringBack()
        announce()
        save()
        prepareNext()
        Autoplay.fill(force = true)
    }

    fun toggleShuffle() { shuffle = !shuffle; reorder(); announce() }

    fun reorder() {
        val behind = contextOrdered.drop(contextCursor)
        if (contextId != null && behind.isNotEmpty()) {
            // The part not queued yet is put in the same order as the part that is.
            val upcoming = QueuePolicy.upcoming(queue, playingIndex, QueuePolicy.Tier.Context)
            val rest = upcoming.map { queue[it] } + behind
            val ordered = QueuePolicy.order(rest, -1, sequencing, shuffle, tasteScores(rest))
            queue = QueuePolicy.replacing(queue, upcoming, ordered.take(upcoming.size))
            contextOrdered = contextOrdered.take(contextCursor) + ordered.drop(upcoming.size)
        } else queue = QueuePolicy.order(queue, playingIndex, sequencing, shuffle, tasteScores(queue))
        queueRevision++
        save()
        prepareNext()
        Autoplay.sequence()
    }

    fun changeAutoplay(on: Boolean) {
        autoplay = on
        Prefs.put("autoplay", on)
        if (on) Autoplay.fill(force = true) else setQueue(queue.filterIndexed { i, entry -> i <= playingIndex || !entry.fromAutoplay })
    }

    fun changeAutomix(on: Boolean) {
        automix = on
        Prefs.put("smart_fade_enabled", on)
        if (!on) { plan = null; transitionWindow = null }
        scope.launch { Models.load(); prepareNext(); Autoplay.sequence() }
    }

    fun changeSpeed(value: Double) {
        speed = value.coerceIn(0.5, 2.0)
        Prefs.put("playback_speed", speed.toFloat())
        runCatching { engine?.setPlaybackSpeed(speed.toFloat()) }
        dolby?.speed(speed.toFloat())
        announce()
    }

    fun changePitch(value: Float) {
        pitch = value.coerceIn(-12f, 12f)
        Prefs.put("pitch_semitones", pitch)
        runCatching { engine?.setPitchSemitones(pitch) }
    }

    fun changeMixesWithOthers(on: Boolean) {
        mixesWithOthers = on
        Prefs.put("session_mixes_with_others", on)
        if (isPlaying) Focus.want()
    }

    fun changeKaraoke(on: Boolean, vocals: Float = 0.2f, drums: Float = 1f, bass: Float = 1f, other: Float = 1f) {
        val engine = engine ?: return
        val was = karaoke
        karaoke = on
        runCatching { engine.setKaraoke(on, vocals, drums, bass, other) }.onFailure { lastError = it.message; karaoke = false }
        karaokeStatus = engine.karaokeStatus()
        if (was != karaoke) prepareNext()
    }
    fun pollKaraoke() { karaokeStatus = engine?.karaokeStatus() }

    fun sleep(afterMinutes: Int?) {
        sleepAfterTrack = false
        runCatching { engine?.holdTrackEnd(false) }
        engine?.setSleepGain(1f)
        sleepAt = afterMinutes?.let { System.currentTimeMillis() + it * 60_000L }
        prepareNext()
        paceClock()
    }

    fun sleepAfterThis() {
        sleepAt = null
        sleepAfterTrack = true
        runCatching { engine?.holdTrackEnd(true) }
        nextJob?.cancel()
    }

    // ---- The phone's volume ------------------------------------------------

    /** Without the phone's own volume behind it, the slider is this app's. */
    var volume by mutableStateOf(1f); private set
    private var ducked = false

    fun applyVolume() {
        volume = if (Look.on(PlayerSwitch.PhoneVolume)) 1f else PlatformSettings.getFloat("app_volume", 1f)
        gain()
    }
    fun changeVolume(value: Float) { volume = value.coerceIn(0f, 1f); Prefs.put("app_volume", volume); gain() }
    private fun gain() { val level = volume * volume * volume * if (ducked) 0.16f else 1f; engine?.setVolume(level); dolby?.volume(level) }

    internal fun duck(on: Boolean) {
        if (on == ducked) return
        val from = if (ducked) 0.16f else 1f
        ducked = on
        val to = if (on) 0.16f else 1f
        scope.launch {
            for (step in 1..20) { val level = volume * volume * volume * (from + (to - from) * step / 20); engine?.setVolume(level); dolby?.volume(level); delay(10) }
        }
    }

    // ---- On another device ---------------------------------------------------

    private var announced: String? = null
    private var refusals = 0

    /** The song leaves the phone: where it was, and whether it was playing. */
    internal fun handOverToReceiver(): Pair<Double, Boolean> {
        val playing = isPlaying || isBuffering && !holdAfterLoad
        val at = if (loadedId != null && loadedId == current?.id) now() else restored?.takeIf { it.first == current?.id }?.second ?: position
        letGoOfEngine()
        restored = null
        setPosition(at)
        state = if (playing) PlaybackState.BUFFERING else PlaybackState.PAUSED
        Focus.release()
        startEngine()
        paceClock()
        announce()
        return at to playing
    }

    internal fun returnFromReceiver(at: Double, playing: Boolean) {
        letGoOfEngine()
        setPosition(at)
        state = PlaybackState.PAUSED
        restored = current?.let { it.id to at }
        announce()
        save()
        if (playing) toggle()
    }

    private fun letGoOfEngine() {
        playGeneration++
        resumeGeneration++
        nextJob?.cancel()
        waitingForNetwork = null
        interrupted = false
        holdAfterLoad = false
        loadingGeneration = null
        endMix()
        plan = null; planReason = null; transitionWindow = null
        dolby?.stop(); dolby = null
        loadedId = null
        loadedPath = null
        nerd = null
        runCatching { engine?.pause() }
        gate.advance(playGeneration) { engine?.stop() }
    }

    private fun loadOnReceiver(index: Int, at: Double, fill: Boolean) {
        val entry = queue[index]
        if (historyId != null) PlaybackTrackerBridge.onTrackChanged(position.toLong())
        playingIndex = index
        current = entry
        historyId = youtubeId(entry)
        restored = null
        setPosition(at)
        duration = entry.durationSeconds
        lastError = null
        state = PlaybackState.BUFFERING
        scrobbled = false; resonated = false
        announced = null
        songChanged(entry)
        save()
        fillWindow()
        Autoplay.fill(force = fill)
        Cast.load(entry, at, true)
    }

    internal fun followReceiver(session: CastSession, loading: Boolean) {
        val next = when {
            loading || session.play == CastSession.Play.Loading -> PlaybackState.BUFFERING
            session.play == CastSession.Play.Playing -> PlaybackState.PLAYING
            else -> PlaybackState.PAUSED
        }
        if (!loading) {
            setPosition(session.position)
            if (session.duration > 0 && kotlin.math.abs(duration - session.duration) > 0.5) { duration = session.duration; Lyrics.durationKnown() }
        }
        if (state == next) return
        state = next
        val entry = current
        if (next == PlaybackState.PLAYING && entry != null && announced != entry.id) { announced = entry.id; refusals = 0; began(entry) }
        paceClock()
        announce()
    }

    internal fun receiverFinishedTrack() {
        if (historyId != null) PlaybackTrackerBridge.onPlaybackFinished(duration.toLong())
        current?.let { if (!resonated) { resonated = true; ScrobbleBridge.scrobbleResonance(it.artist, it.title, it.albumName, duration.toInt()) }; if (!scrobbled) { scrobbled = true; ScrobbleBridge.scrobble(it.artist, it.title, it.albumName, duration.toInt()) } }
        historyId = null
        when {
            sleepAfterTrack -> sleepAfterTrack = false
            repeat == RepeatMode.One -> return load(playingIndex, fill = false)
            nextPlayable(playingIndex) != null || repeat == RepeatMode.All -> return advance(byListener = false)
        }
        state = PlaybackState.PAUSED
        setPosition(0.0)
        announce()
    }

    internal fun receiverRefusedTrack(name: String) {
        val entry = current ?: return
        refusals++
        val message = tr("“%@” can’t be played on %@.", entry.title, name)
        val next = nextPlayable(playingIndex)
        if (refusals <= 3 && next != null) { load(next, fill = false); lastError = message; return }
        lastError = message
        refusals = 0
        state = PlaybackState.PAUSED
        announce()
    }

    // ---- What the engine says ----------------------------------------------

    private fun engineState(new: PlaybackState) {
        if (new == PlaybackState.STOPPED && isPlaying) { /* its end is told on its own */ }
    }

    val nextEntry: QueueEntry?
        get() = when {
            repeat == RepeatMode.One -> if (automix) current else null
            else -> nextPlayable(playingIndex)?.let { queue[it] } ?: if (repeat == RepeatMode.All) queue.firstOrNull() else null
        }

    private fun nextPlayable(after: Int): Int? {
        val now = System.currentTimeMillis()
        return queue.indices.firstOrNull { it > after && (unplayable[queue[it].id] ?: 0) <= now }
    }

    private fun handedOff(info: TrackInfoRec) {
        val song = current
        val target: Int
        if (repeat == RepeatMode.One) {
            if (info.title != song?.title || info.artist != song.artist) return
            target = playingIndex
        } else {
            val next = nextEntry
            if (next != null && info.title == next.title && info.artist == next.artist && info.source in armedHeaders) {
                target = nextPlayable(playingIndex) ?: 0
            } else {
                // The same song from a better file.
                if (song != null && info.title == song.title && info.artist == song.artist) {
                    loadedPath = info.source
                    armedHeaders.remove(info.source)?.let { loadedHeaders = it }
                    if (info.durationSeconds > 0) duration = info.durationSeconds
                }
                return
            }
        }
        val outgoing = position
        val entry = queue[target]
        val same = entry.id == song?.id
        playingIndex = target
        current = entry
        historyId = youtubeId(entry)
        recoveries = 0
        stillAt = -1.0
        duration = info.durationSeconds.takeIf { it > 0 } ?: entry.durationSeconds
        setPosition(engine?.positionSeconds() ?: 0.0)
        loadedId = entry.id
        loadedPath = info.source
        loadedHeaders = armedHeaders.remove(info.source).orEmpty()
        PlaybackTrackerBridge.onTrackChanged(outgoing.toLong())
        beginMix()
        nerd = engine?.nerdStats()
        if (!same) songChanged(entry) else announce()
        began(entry)
        save()
        fillWindow()
        prepareNext()
        Autoplay.sequence()
        Autoplay.fill(force = false)
        if (!same) Lyrics.audioReady()
        QualitySearch.look(entry)
    }

    private fun trackEnded(reason: TrackEndReason, source: String) {
        if (state == PlaybackState.PAUSED) return
        if (reason == TrackEndReason.ERROR) { recover(source, tr("The audio decoder stopped; requesting a fresh stream at the same position.")); return }
        if (reason != TrackEndReason.NATURAL) return
        if (source.isNotEmpty() && loadedPath != null && source != loadedPath) return
        val path = source.ifEmpty { loadedPath.orEmpty() }
        if (path.isNotEmpty() && (Streams.failed(path) || Streams.renditionChanged(path)) &&
            recover(path, tr("Playback was interrupted; requesting a fresh stream at the same position."))) return
        if (historyId != null) PlaybackTrackerBridge.onPlaybackFinished(position.toLong())
        if (sleepAfterTrack) { sleepAfterTrack = false; pause(PauseCause.SleepTimer); runCatching { engine?.holdTrackEnd(false) }; return }
        val song = current
        if (song != null && !resonated) { resonated = true; ScrobbleBridge.scrobbleResonance(song.artist, song.title, song.albumName, duration.toInt()) }
        if (song != null && !scrobbled) { scrobbled = true; ScrobbleBridge.scrobble(song.artist, song.title, song.albumName, duration.toInt()) }
        when (repeat) {
            RepeatMode.One -> load(playingIndex, fill = false, reuse = repeatable())
            RepeatMode.All -> advance(byListener = false)
            RepeatMode.Off -> {
                val next = nextPlayable(playingIndex)
                if (next != null) { automaticLoad = queue[next].id; load(next, fill = false); return }
                state = PlaybackState.STOPPED
                loadedId = null
                restored = null
                setPosition(0.0)
                Focus.release()
                announce()
            }
        }
    }

    /** The file playing now, if it can be played again as it is. */
    internal fun repeatable(): ResolvedSource? {
        val path = loadedPath?.takeIf { it.startsWith("/") && File(it).exists() && !Streams.failed(it) } ?: return null
        return ResolvedSource(path, loadedHeaders, nerd?.kbps?.toInt() ?: 0, codec = nerd?.codec, seconds = duration.toInt().takeIf { it > 0 },
            loudnessDb = current?.let { origins[it.id]?.loudnessDb }, origin = ResolvedSource.Origin.Cache, youtubeVideoId = historyId)
    }

    // ---- A stream that broke -----------------------------------------------

    private fun watchStream(engine: PlayerEngine, now: Long) {
        waitingForNetwork?.let { (id, at) ->
            if (!NetworkState.connected) return
            waitingForNetwork = null
            if (current?.id == id && isBuffering) { recoveries = 0; youtubeId(current!!)?.let(PlayerBridge::forgetPlaybackUrl); load(playingIndex, at, fill = false, fresh = true) }
            return
        }
        if (!isPlaying || !NetworkState.connected) return
        if (pathChanges != NetworkState.changes) { pathChanges = NetworkState.changes; stillAt = -1.0 }
        for (failure in engine.drainSourceErrors()) {
            if (failure.source == loadedPath && recover(failure.source, tr("The audio stream failed; requesting a fresh stream."))) return
        }
        val at = engine.positionSeconds()
        if (stillAt < 0 || kotlin.math.abs(at - stillAt) > 0.02) { stillAt = at; stillSince = now; return }
        if (!mixing && now - stillSince >= 12_000 && engine.outputHealth().bufferedFrames == 0uL) {
            stillAt = -1.0
            loadedPath?.let { if (!recover(it, tr("The stream stopped delivering audio; requesting a fresh stream."))) giveUp(it) }
        }
    }

    private fun recover(source: String, why: String): Boolean {
        val entry = current ?: return false
        if (source != loadedPath || loadedId != entry.id || entry.isLocal || mixing) return false
        val at = now()
        if (!NetworkState.connected) {
            waitingForNetwork = entry.id to at
            state = PlaybackState.BUFFERING
            lastError = tr("Waiting for the network to return.")
            return true
        }
        val changed = Streams.renditionChanged(source)
        if (!changed && (recoveries >= 2 || duration > 0 && at >= duration - 3)) return false
        if (!changed) recoveries++
        Streams.wake(source)
        Log.note(why, entry.id)
        if (!changed) youtubeId(entry)?.let(PlayerBridge::forgetPlaybackUrl)
        loadedId = null
        val kept = recoveries
        load(playingIndex, (at - 0.25).coerceAtLeast(0.0), fill = false, fresh = true)
        recoveries = kept
        return true
    }

    private fun giveUp(source: String) {
        val entry = current ?: return
        val at = now()
        Streams.wake(source)
        pause(PauseCause.User)
        loadedId = null
        restored = entry.id to at
        needsFresh = true
        lastError = tr("Playback could not be restored automatically. Press Play to retry.")
    }

    private fun scrobble(song: QueueEntry) {
        // Resonance counts a song at a share of its own.
        if (!resonated && duration > 0 && position * 1000 >= ResonanceManager.thresholdMs((duration * 1000).toLong(), PlatformSettings.getInt("resonance_threshold_percent", 45))) { resonated = true; ScrobbleBridge.scrobbleResonance(song.artist, song.title, song.albumName, duration.toInt()) }
        if (scrobbled || duration <= 0) return
        val least = PlatformSettings.getInt("scrobble_min_duration", 30).toDouble()
        val after = (duration * PlatformSettings.getFloat("scrobble_delay_percent", 0.5f)).coerceAtLeast(least)
            .coerceAtMost(PlatformSettings.getInt("scrobble_delay_seconds", 180).toDouble())
        if (position < after) return
        scrobbled = true
        ScrobbleBridge.scrobble(song.artist, song.title, song.albumName, duration.toInt())
    }

    // ---- The next song -----------------------------------------------------

    /** Finds the next song's stream, stands it ready, and studies the pair for a mix. */
    fun prepareNext() {
        nextJob?.cancel()
        if (sleepAfterTrack || loadedId == null || loadedId != current?.id || engine == null) return
        if (elsewhere) { if (!Cast.casting) nextEntry?.let { next -> warm(); if (next.id != current?.id) { Lyrics.ahead(next); nextJob = scope.launch(Dispatchers.IO) { delay(4_000); runCatching { Streams.resolve(next) } } } }; return }
        nextRevision++
        gate.revision = nextRevision
        NextSong.prepare(playGeneration, nextRevision)
        warm()
    }

    internal fun armed(source: ResolvedSource) { armedHeaders.clear(); armedHeaders[source.source] = source.headers }
    internal val loadedHeadersNow get() = loadedHeaders

    private fun warm() {
        if (!NetworkState.connected || NetworkState.offline || repeat == RepeatMode.One) return
        val ahead = queue.drop(playingIndex + 1).take(if (NetworkState.metered) 1 else 3)
        val key = ahead.joinToString("|") { it.id }
        if (key == warmedFor || ahead.isEmpty()) return
        warmedFor = key
        warmJob?.cancel()
        warmJob = scope.launch(Dispatchers.IO) { Streams.warm(ahead) }
    }

    internal fun setAsideNext(entry: QueueEntry, error: Exception) { if (setAside(entry, error)) prepareNext() }

    internal fun adopt(plan: TransitionPlanRec) {
        this.plan = plan
        planReason = plan.reason.removePrefix("safety:").trim().ifEmpty { null }
        showWindow()
    }

    fun isRealMix(plan: TransitionPlanRec) = plan.style != TransitionStyleRec.EQUAL_POWER && plan.style != TransitionStyleRec.GAPLESS || plan.fadeSeconds >= 1

    private fun showWindow() {
        val plan = plan
        if (!automix || plan == null || duration <= 0) { transitionWindow = null; return }
        val fade = if (plan.fadeSeconds > 0) plan.fadeSeconds else PlatformSettings.getInt("crossfade_seconds", 0).toDouble()
        if (fade <= 0 || !isRealMix(plan)) { transitionWindow = null; return }
        val end = if (plan.transitionEndSeconds.isFinite() && plan.transitionEndSeconds > 0) minOf(duration, plan.transitionEndSeconds) else duration
        val from = ((end - fade) / duration).coerceAtLeast(0.0)
        transitionWindow = if (end / duration > from) Window(from, (end / duration).coerceAtMost(1.0)) else null
    }

    private fun beginMix() {
        val plan = plan
        transitionWindow = null
        this.plan = null
        if (plan == null || !isRealMix(plan)) return endMix()
        mixing = true
        mixUntil = SystemClock.elapsedRealtime() + ((if (plan.fadeSeconds > 0) plan.fadeSeconds else 6.0) * 1000).toLong()
    }

    private fun endMix() { mixing = false; mixUntil = 0 }

    // ---- The queue by hand -------------------------------------------------

    class Undo(val queue: List<QueueEntry>, val index: Int, val message: String, val after: List<QueueEntry>)
    var undo by mutableStateOf<Undo?>(null); private set

    internal fun setQueue(new: List<QueueEntry>, index: Int = playingIndex) {
        queue = new
        playingIndex = index.coerceIn(0, maxOf(0, new.size - 1))
        queueRevision++
        save()
        announce()
        prepareNext()
    }

    fun playNext(entries: List<QueueEntry>) {
        if (entries.isEmpty()) return
        hooks.intent()
        val ready = entries.map { it.copy(contextOrder = null, fromAutoplay = false) }
        if (queue.isEmpty()) { queue = ready; return load(0) }
        val ids = ready.map { it.id }.toSet()
        val kept = queue.filterIndexed { i, entry -> i <= playingIndex || !entry.fromAutoplay || entry.id !in ids }
        setQueue(kept.take(playingIndex + 1) + ready + kept.drop(playingIndex + 1))
    }

    fun addToQueue(entries: List<QueueEntry>) {
        if (entries.isEmpty()) return
        hooks.intent()
        val ready = entries.map { it.copy(contextOrder = null, fromAutoplay = false) }
        if (queue.isEmpty()) { queue = ready; return load(0) }
        val ids = ready.map { it.id }.toSet()
        val kept = queue.filterIndexed { i, entry -> i <= playingIndex || !entry.fromAutoplay || entry.id !in ids }
        val at = kept.indices.firstOrNull { it > playingIndex && kept[it].fromAutoplay } ?: kept.size
        setQueue(kept.take(at) + ready + kept.drop(at))
    }

    fun move(from: Int, to: Int) {
        if (from == to || from <= playingIndex || to <= playingIndex || from !in queue.indices || to !in queue.indices) return
        hooks.intent()
        undo = null
        setQueue(queue.toMutableList().apply { add(to, removeAt(from)) })
    }

    fun removeAt(rows: Set<Int>) {
        val gone = rows.filter { it != playingIndex && it in queue.indices }.toSet()
        if (gone.isEmpty()) return
        hooks.intent()
        val before = queue
        val index = playingIndex
        val after = queue.filterIndexed { i, _ -> i !in gone }
        setQueue(after, index - gone.count { it < index })
        undo = Undo(before, index, if (gone.size == 1) tr("Removed %@", before[gone.first()].title) else tr("Removed %lld songs", gone.size), after)
    }

    fun clearUpcoming() {
        if (playingIndex + 1 >= queue.size) return
        hooks.intent()
        val before = queue
        val after = queue.take(playingIndex + 1)
        contextMore = null; contextOrdered = emptyList(); contextCursor = 0
        setQueue(after)
        undo = Undo(before, playingIndex, tr("Queue cleared"), after)
    }

    fun undoEdit() {
        val edit = undo ?: return
        undo = null
        if (queue != edit.after) return
        setQueue(edit.queue, edit.queue.indexOfFirst { it.id == current?.id }.takeIf { it >= 0 } ?: edit.index)
    }
    fun forgetUndo() { undo = null }

    // ---- The star ----------------------------------------------------------

    fun toggleLike(entry: QueueEntry? = current) {
        entry ?: return
        val like = !Likes.liked(entry)
        val was = LikedSongs.holds(entry)
        LikedSongs.set(entry, like)
        announce()
        val id = entry.videoId ?: return
        if (!Auth.signedIn || (Likes.of(id) == LikeStatus.LIKE) == like) return
        scope.launch {
            Likes.rate(id, if (like) LikeStatus.LIKE else LikeStatus.INDIFFERENT)?.let { why -> LikedSongs.set(entry, was); lastError = why }
            announce()
        }
    }

    fun dislike(entry: QueueEntry) {
        LikedSongs.set(entry, false)
        val id = entry.videoId ?: return
        val status = if (Likes.of(id) == LikeStatus.DISLIKE) LikeStatus.INDIFFERENT else LikeStatus.DISLIKE
        scope.launch {
            val why = Likes.rate(id, status)
            if (why != null) lastError = why
            else if (status == LikeStatus.DISLIKE) setQueue(queue.filterIndexed { i, row -> i <= playingIndex || !row.fromAutoplay || row.videoId != id })
            announce()
        }
    }

    // ---- Other copies of the song ------------------------------------------

    fun restart(keepPosition: Boolean = true) {
        if (playingIndex !in queue.indices) return
        val at = if (keepPosition) now() else 0.0
        loadedId = null
        load(playingIndex, at, fill = false, keepIntent = true)
    }

    fun useOriginal() {
        val id = current?.takeIf { it.source.startsWith("yt:") }?.videoId ?: return
        OriginalVersion.pin(id)
        scope.launch { StreamCache.forget(id); restart() }
    }

    fun lookForBetter() {
        val entry = current ?: return
        entry.videoId?.let(OriginalVersion::unpin)
        QualitySearch.look(entry, byHand = true)
    }

    /** A better file of the song playing now goes in under it. */
    internal suspend fun swapTo(entry: QueueEntry, source: ResolvedSource, at: Double, crossfade: Double): Boolean {
        val expected = loadedPath ?: return false
        val generation = playGeneration
        if (current?.id != entry.id || mixing) return false
        armedHeaders[source.source] = source.headers
        val info = try {
            gate.perform(generation) { engine!!.swapSourceIfCurrent(request(entry, source, at), crossfade, expected) }
        } catch (_: Exception) { null } ?: return false
        origins[entry.id] = source
        loadedPath = info.source
        nerd = engine?.nerdStats()
        announce()
        prepareNext()
        return true
    }

    // ---- From one day to the next ------------------------------------------

    @Serializable
    private data class Session(
        val tracks: List<QueueEntry>, val index: Int, val position: Double, val repeat: Int, val shuffle: Boolean, val title: String? = null,
        val listId: String? = null, val list: List<QueueEntry> = emptyList(), val cursor: Int = 0, val base: Int = 0,
    )

    private var saveJob: Job? = null

    private fun save() {
        if (queue.isEmpty()) return
        saveJob?.cancel()
        saveJob = scope.launch { delay(800); saveNow() }
    }

    fun saveNow() {
        if (playingIndex !in queue.indices) return
        val from = maxOf(0, playingIndex - 10)
        val rows = queue.subList(from, minOf(queue.size, from + 60)).toMutableList()
        if (duration > 0) rows[playingIndex - from] = rows[playingIndex - from].copy(durationText = QueueEntry.time(duration))
        Files.write("session.json", Session.serializer(), Session(rows, playingIndex - from, position, repeat.ordinal, shuffle, context, contextId, contextOrdered,
            contextCursor, contextBase + queue.take(from).count { it.contextOrder != null }))
        savePosition()
    }

    private fun savePosition() { current?.let { Prefs.put("last_position", "${it.id}\n$position") } }

    private fun restore() {
        val kept = Files.read("session.json", Session.serializer())?.takeIf { it.index in it.tracks.indices } ?: return
        queue = kept.tracks
        playingIndex = kept.index
        repeat = RepeatMode.entries.getOrElse(kept.repeat) { RepeatMode.Off }
        shuffle = kept.shuffle
        context = kept.title
        contextId = kept.listId
        contextOrdered = kept.list
        contextEntries = kept.list.sortedBy { it.contextOrder ?: 0 }
        contextCursor = kept.cursor.coerceIn(0, kept.list.size)
        contextBase = kept.base.coerceIn(0, kept.list.size)
        val song = queue[playingIndex]
        val last = Prefs.string("last_position").split('\n')
        val at = if (last.size == 2 && last[0] == song.id) last[1].toDoubleOrNull() ?: kept.position else kept.position
        current = song
        duration = song.durationSeconds
        setPosition(at)
        restored = song.id to at
        state = PlaybackState.PAUSED
        scope.launch { songChanged(song) }
    }
}
