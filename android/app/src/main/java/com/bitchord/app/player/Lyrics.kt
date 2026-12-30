package com.bitchord.app.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.bitchord.app.data.FeaturePlace
import com.bitchord.app.data.Files
import com.bitchord.app.data.Look
import com.bitchord.app.data.MusicLanguages
import com.bitchord.app.data.PlayerFeature
import com.bitchord.app.data.Prefs
import com.bitchord.app.ui.kit.tr
import com.bitchord.nativecore.PlaybackState
import com.bitchord.nativecore.AiException
import com.bitchord.nativecore.AiKind
import com.bitchord.nativecore.SongWriter
import com.music.bitchord.data.bestpart.BestPartBridge
import com.music.bitchord.data.lyrics.LyricFocus
import com.music.bitchord.data.lyrics.LyricLineDto
import com.music.bitchord.data.lyrics.WrittenLyricBreaks
import com.music.bitchord.data.lyrics.LyricsBridge
import com.music.bitchord.data.lyrics.LyricsBridge.LyricsProviderState
import com.music.bitchord.data.lyrics.LyricsTranslation
import com.music.bitchord.data.settings.LyricsOffset
import com.music.bitchord.data.settings.PlatformSettings
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

/** One line sung over and over, held with a long press. */
class LyricLoop private constructor(val song: String, val line: Int, val start: Double, val end: Double) {
    fun holds(seconds: Double) = seconds >= start - 0.05 && seconds < end

    companion object {
        fun of(song: String, line: Int, startMs: Long, endMs: Long, offsetMs: Long, duration: Double): LyricLoop? {
            val start = ((startMs + offsetMs) / 1000.0 - 0.12).coerceAtLeast(0.0)
            var end = if (endMs <= startMs) start + 6 else (endMs + offsetMs) / 1000.0 - 0.08
            if (duration > 0) end = minOf(end, duration - 0.5)
            return if (song.isEmpty() || end - start < 0.8) null else LyricLoop(song, line, start, end)
        }
    }
}

/** The words of the song playing, and those of the next, looked up before it begins. */
object Lyrics {
    var lines by mutableStateOf<List<LyricLineDto>>(emptyList()); private set
    /** Who wrote them down. */
    var source by mutableStateOf<String?>(null); private set
    /** The same as it is read: a service is known here by the name it has in the settings. */
    val credit: String? get() = source?.let { name -> com.music.bitchord.data.lyrics.LyricsSource.entries.firstOrNull { it.name == name }?.label ?: name }
    var loading by mutableStateOf(false); private set
    /** Everybody was asked. */
    var looked by mutableStateOf(false); private set
    val states = mutableStateMapOf<String, LyricsProviderState>()
    val results = mutableStateMapOf<String, List<LyricLineDto>>()
    var choice by mutableStateOf<String?>(null); private set
    var loop by mutableStateOf<LyricLoop?>(null); private set
    val synced: Boolean get() = LyricFocus.isSynced(lines)

    private class Found(val lines: List<LyricLineDto>, val source: String, val states: Map<String, LyricsProviderState>, val results: Map<String, List<LyricLineDto>>, val seconds: Double, val settings: String)
    private val found = object : LinkedHashMap<String, Found>(24, 0.75f, true) { override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Found>) = size > 24 }
    private val asking = HashSet<String>()
    private var song: QueueEntry? = null
    private var generation = 0
    private var needsLength = false

    /** How far the phone is with the words' own times. */
    enum class Timing { Idle, Analyzing, Complete, Partial, NoMatch }
    var timing by mutableStateOf(Timing.Idle); private set
    /** The lyric as it was found, before any word was timed here. */
    private var untimed: List<LyricLineDto> = emptyList()
    private var aligning: Job? = null
    private var aheadOf: String? = null
    private var aheadJob: Job? = null

    fun start() { Player.hooks.songChanged += { entry -> songChanged(entry) } }

    private fun settings(id: String) = listOf("lyrics_sources", "lyrics_source_order").joinToString("|") { Prefs.string(it) } +
        "|" + Prefs.bool("prioritize_syllable_sync", true) + "|" + chosen(id).orEmpty()

    private fun chosen(id: String) = Prefs.string("lyrics_choice_$id").ifEmpty { null }

    private fun songChanged(entry: QueueEntry?) {
        if (entry?.id == song?.id) return
        song = entry
        hold(null)
        Translator.reset()
        BestPart.songChanged(entry)
        LyricWriting.songChanged(entry?.id)
        if (entry == null) { show(emptyList(), null); looked = false; return }
        fetch(entry)
    }

    /** Asks everybody again, for a song or its changed settings. */
    fun fetch(entry: QueueEntry? = song) {
        entry ?: return
        val now = ++generation
        states.clear(); results.clear()
        choice = chosen(entry.id)
        looked = false
        stopTiming()
        val length = if (Player.duration > 0) Player.duration else entry.durationSeconds
        needsLength = length <= 0
        if (!Prefs.bool("synced_lyrics", true) && !entry.isLocal) { show(emptyList(), null); loading = false; looked = true; return }
        // One written before its breaks were marked is timed again, with them.
        val done = LyricTimes.finished(entry.id, settings(entry.id))?.takeUnless { it.label == WrittenLyrics.LABEL && WrittenLyrics.isNewer(entry.id, it.lines) }
        if (done != null && WordTiming.wanted && (length <= 0 || kotlin.math.abs(done.seconds - length) <= 3)) {
            found[entry.id]?.let { states.putAll(it.states); results.putAll(it.results) }
            lines = done.lines; source = done.label; untimed = done.lines
            timing = if (done.timed == done.total) Timing.Complete else Timing.Partial
            sung.remove(entry.id)
            Translator.lyricChanged()
            loading = false; looked = true
            return
        }
        if (WordTiming.ready) Player.loadedPath?.takeIf { Player.loadedId == entry.id && length > 0 }?.let { path -> LyricListener.open(entry.id, length, Player.now(), decoder(path)) } ?: LyricListener.warm()
        val ready = found[entry.id]?.takeIf { it.settings == settings(entry.id) && (length <= 0 || kotlin.math.abs(it.seconds - length) <= 3) && it.lines.isNotEmpty() }
        if (ready != null) {
            states.putAll(ready.states); results.putAll(ready.results)
            show(ready.lines, ready.source); loading = false; looked = true
            return
        }
        show(emptyList(), null)
        loading = true
        ask(entry, length, live = { now == generation && song?.id == entry.id }) { answer ->
            if (now != generation || song?.id != entry.id) return@ask
            loading = false; looked = true
            if (answer.lines.isEmpty()) {
                val written = WrittenLyrics.lines(entry.id)
                if (written != null) show(written, WrittenLyrics.LABEL) else { show(emptyList(), null); LyricWriting.nothingFound(entry) }
            } else show(answer.lines, answer.source)
        }
    }

    private fun ask(entry: QueueEntry, length: Double, live: () -> Boolean, done: (Found) -> Unit) {
        val told = HashMap<String, LyricsProviderState>()
        val texts = HashMap<String, List<LyricLineDto>>()
        val settings = settings(entry.id)
        LyricsBridge.fetchWithSourceStates(
            entry.title, entry.artist, (length * 1000).toLong(), entry.albumName, entry.videoId, entry.source.takeIf { entry.isLocal && it.startsWith("/") }, LyricsSetAside.sources(entry.id),
            callback = { name, _, lines ->
                Player.scope.launch {
                    val wish = chosen(entry.id)?.let { wish -> texts[wish]?.takeIf { it.isNotEmpty() }?.let { wish to it } }
                    val answer = Found(wish?.second ?: lines, wish?.first ?: name, told, texts, length, settings)
                    if (answer.lines.isNotEmpty()) { found[entry.id] = answer; sung.remove(entry.id) }
                    done(answer)
                }
            },
            onSourceState = { name, _, state, lines ->
                Player.scope.launch {
                    told[name] = state
                    if (lines.isNotEmpty()) texts[name] = lines
                    if (live()) { states[name] = state; if (lines.isNotEmpty()) results[name] = lines }
                }
            },
        )
    }

    private fun show(new: List<LyricLineDto>, from: String?) {
        lines = new
        source = from?.ifEmpty { null }
        untimed = new
        stopTiming()
        Translator.lyricChanged()
        align()
    }

    // ---- When each word is sung --------------------------------------------

    private fun stopTiming() { aligning?.cancel(); aligning = null; timing = Timing.Idle }

    private fun decoder(path: String, soon: Boolean = true): LyricListener.Decode {
        val headers = Player.loadedHeadersNow
        return LyricListener.Decode { start, length, rate -> Player.engine?.decodeRegionPcm(path, start, length, headers, rate.toUInt(), soon) }
    }

    /** Listens for the words of the lyric that is shown, where the phone can and it is worth it. */
    private fun align(closely: Boolean = false, useKept: Boolean = true, attempt: Int = 0) {
        val entry = song ?: return
        val lyric = untimed
        val length = if (Player.duration > 0) Player.duration else entry.durationSeconds
        if (lyric.none { !it.isGap } || !WordTiming.ready || length <= 0) return
        val total = lyric.count(LyricFitter::needsWords)
        val key = LyricTimes.key(entry.id, source, length, lyric)
        if (useKept) LyricTimes.value(key)?.let { kept ->
            lines = kept
            timing = if (kept.none(LyricFitter::needsWords)) Timing.Complete else Timing.Partial
            sung.remove(entry.id)
            Translator.lyricChanged()
            return
        }
        lines = LyricFitter.filled(lyric, unheard = true)
        val path = Player.loadedPath?.takeIf { Player.loadedId == entry.id && it.isNotEmpty() } ?: return
        aligning?.cancel()
        timing = Timing.Analyzing
        val now = generation
        val label = source
        fun current() = song?.id == entry.id && generation == now && untimed === lyric
        aligning = Player.scope.launch {
            val done = LyricFitter.fit(lyric, entry.id, length, Player.now(), soon = true, closely = closely, decode = decoder(path), playhead = { Player.now() },
                early = { some -> if (current()) lines = LyricFitter.filled(some) })
            if (!current()) return@launch
            if (done == null || done.coverage.total > 0 && done.coverage.timed == 0 && !done.coverage.anotherSong) {
                Log.note("lyrics: ${done?.note ?: "not timed"}", entry.id)
                if (done == null && attempt < 3) { delay(8_000); if (current()) align(closely, useKept, attempt + 1); return@launch }
                timing = Timing.NoMatch
                return@launch
            }
            Log.note("lyrics: ${done.note}", entry.id)
            if (done.coverage.anotherSong && LyricsSetAside.add(lyric, label, entry.id)) { found.remove(entry.id); fetch(entry); return@launch }
            lines = done.lines
            timing = if (done.coverage.anotherSong) Timing.NoMatch else if (done.coverage.timed == done.coverage.total) Timing.Complete else Timing.Partial
            sung.remove(entry.id)
            Translator.lyricChanged()
            LyricTimes.insert(done.lines, key)
            finish(entry, label, length, done)
        }
    }

    private fun finish(entry: QueueEntry, label: String?, length: Double, done: LyricFitter.Outcome) {
        LyricTimes.finish(LyricTimes.Finished(label, length, done.coverage.timed, done.coverage.total, done.lines, entry.id, entry.title, entry.artist, entry.thumbnailUrl), settings(entry.id))
        Player.scope.launch(Dispatchers.IO) { HearingStore.remove(entry.id) }
    }

    val canRedoTiming: Boolean get() = WordTiming.ready && song != null && untimed.isNotEmpty() && !Player.loadedPath.isNullOrEmpty()

    /** Listens again, slower and closer, from the words as they were found. */
    fun redoTiming() {
        val entry = song ?: return
        if (!canRedoTiming) return
        LyricTimes.forget(entry.id, settings(entry.id))
        LyricListener.forget(entry.id)
        generation++
        stopTiming()
        val label = source
        fun again(lyric: List<LyricLineDto>, from: String?) { lines = lyric; source = from; untimed = lyric; align(closely = true, useKept = false) }
        val known = label?.let { results[it] } ?: found[entry.id]?.takeIf { it.source == label }?.lines
        if (!known.isNullOrEmpty()) return again(known, label)
        val now = generation
        ask(entry, Player.duration, live = { now == generation }) { answer -> if (now == generation && answer.lines.isNotEmpty()) again(answer.lines, answer.source.ifEmpty { null }) }
    }

    /** Word timing was switched on or off, or its model came or went. */
    fun timingChanged() {
        LyricListener.warm()
        aheadJob?.cancel(); aheadOf = null
        val entry = song ?: return
        if (WordTiming.ready && (timing == Timing.Idle || timing == Timing.NoMatch)) align()
        else if (!WordTiming.wanted) { found[entry.id]?.let { show(it.lines, it.source) } ?: fetch(entry) }
    }

    fun searchAgain() { song?.let { LyricTimes.forget(it.id, settings(it.id)); found.remove(it.id) }; fetch() }

    /** Who has words for a song whose lyric came from what was kept. */
    fun loadSources() {
        val entry = song ?: return
        if (states.isNotEmpty() || loading || entry.isLocal) return
        val now = generation
        LyricsBridge.fetchWithSourceStates(entry.title, entry.artist, (Player.duration * 1000).toLong(), entry.albumName, entry.videoId, null, emptyList(),
            callback = { _, _, _ -> }, onSourceState = { name, _, state, some -> Player.scope.launch { if (now == generation) { states[name] = state; if (some.isNotEmpty()) results[name] = some } } })
    }

    /** The next song's words are timed before it begins, when this one is about to end and the player is looked at. */
    fun timeAhead(entry: QueueEntry, path: String, length: Double) {
        if (!WordTiming.ready || length <= 0 || !path.startsWith("/") || aheadOf == entry.id || LyricTimes.finished(entry.id, settings(entry.id)) != null) return
        aheadJob?.cancel()
        aheadOf = entry.id
        aheadJob = Player.scope.launch {
            fun due() = Player.duration > 0 && Player.duration - Player.now() < 40 && Player.isPlaying && (com.bitchord.app.ui.root.Navigation.player || FloatingLyrics.on) && !Power.low && !Power.hot
            while (!due() || found[entry.id] == null) { delay(1_000); if (Player.nextEntry?.id != entry.id) { aheadOf = null; return@launch } }
            val lyric = found[entry.id] ?: return@launch
            if (lyric.lines.isEmpty() || !LyricFitter.prepare(lyric.lines, entry.id, length, decoder(path, false))) return@launch
            val done = LyricFitter.fit(lyric.lines, entry.id, length, soon = true, decode = decoder(path, false)) ?: return@launch
            Log.note("lyrics: ahead of time, ${done.note}", entry.id)
            if (!done.coverage.anotherSong && (done.coverage.timed > 0 || done.coverage.total == 0)) finish(entry, lyric.source.ifEmpty { null }, length, done)
        }
    }

    /** The next song's words are looked up before it begins. */
    fun ahead(entry: QueueEntry) {
        if (entry.id == song?.id || entry.isLocal || !Prefs.bool("synced_lyrics", true) || !NetworkState.connected || NetworkState.offline) return
        if (found[entry.id]?.settings == settings(entry.id) || !asking.add(entry.id)) return
        ask(entry, entry.durationSeconds, live = { false }) { asking.remove(entry.id) }
    }

    fun durationKnown() { if (needsLength && Player.duration > 0 && lines.isEmpty()) fetch() }
    fun audioReady() {
        if (looked && lines.isEmpty()) song?.let(LyricWriting::nothingFound)
        if (lines.isNotEmpty() && aligning?.isActive != true && timing == Timing.Idle) align()
    }

    fun choose(name: String) {
        val entry = song ?: return
        val text = if (name == WrittenLyrics.LABEL) WrittenLyrics.lines(entry.id) else results[name] ?: LyricsSetAside.lines(entry.id, name)
        if (text.isNullOrEmpty()) return
        choice = name
        Prefs.put("lyrics_choice_${entry.id}", name)
        found[entry.id] = Found(text, name, states.toMap(), results.toMap(), Player.duration, settings(entry.id))
        sung.remove(entry.id)
        show(text, name)
    }

    internal fun writing(id: String, text: List<LyricLineDto>) { if (song?.id == id && (lines.isEmpty() || source == WrittenLyrics.LABEL)) show(text, WrittenLyrics.LABEL) }

    // ---- When somebody sings, for the mix ----------------------------------

    private val sung = HashMap<String, List<Double>>()

    /** The words of a song, if somebody has looked them up lately. */
    fun known(id: String): List<LyricLineDto>? = LyricTimes.finished(id, settings(id))?.lines ?: found[id]?.lines ?: WrittenLyrics.lines(id)

    /** Beginning and end of each line, by turns; null for a lyric nobody has or that has no times. */
    fun sungLines(id: String): List<Double>? = sung[id] ?: known(id)?.let(::spans)?.also { sung[id] = it }

    internal fun spans(lines: List<LyricLineDto>): List<Double>? {
        val timed = lines.filter { it.text.isNotBlank() }
        if (timed.size < 2 || timed.count { it.timeMs > 0 } < timed.size / 2) return null
        return timed.flatMapIndexed { i, line ->
            val next = timed.getOrNull(i + 1)?.timeMs ?: Long.MAX_VALUE
            val end = if (line.hasKnownEnd) line.endMs else minOf(line.timeMs + 6_000, next)
            if (end > line.timeMs) listOf(line.timeMs / 1000.0, end / 1000.0) else emptyList()
        }
    }

    // ---- One line again and again ------------------------------------------

    private var looping: Job? = null

    fun hold(new: LyricLoop?) {
        looping?.cancel()
        val was = loop
        loop = null
        if (new == null || new.song != Player.current?.id) { if (was != null && Player.repeat == RepeatMode.One) Player.prepareNext(); return }
        loop = new
        if (!new.holds(Player.now())) Player.seek(new.start)
        looping = Player.scope.launch {
            var settling = System.currentTimeMillis() + 300
            while (loop === new) {
                if (Player.current?.id != new.song || Player.state == PlaybackState.STOPPED) return@launch hold(null)
                var wait = 0.25
                if (Player.isPlaying && System.currentTimeMillis() >= settling) {
                    val at = Player.now()
                    if (at >= new.end) { Player.seek(new.start); settling = System.currentTimeMillis() + 300 }
                    else { val left = (new.end - at) / Player.speed.coerceAtLeast(0.1); wait = (if (left > 0.06) left / 2 else left).coerceIn(0.015, 0.25) }
                }
                delay((wait * 1000).toLong())
            }
        }
    }

    internal fun sought(seconds: Double) { val now = loop ?: return; if (!now.holds(seconds) && seconds != now.start) hold(null) }
}

/** How much earlier or later the words come, for this phone and for each headset. */
object LyricsTiming {
    const val MIN = LyricsOffset.MIN_MS
    const val MAX = LyricsOffset.MAX_MS
    const val STEP = LyricsOffset.STEP_MS
    private const val KEY = "lyrics_offset_ms"
    private var epoch by mutableIntStateOf(0)
    private val place: String get() = if (Route.bluetooth) "$KEY:${Route.key}" else KEY

    val ms: Int get() { epoch; return LyricsOffset.coerce(PlatformSettings.getInt(place, PlatformSettings.getInt(KEY, LyricsOffset.DEFAULT_MS))) }
    fun set(value: Int) { Prefs.put(place, LyricsOffset.coerce(value)); epoch++ }
    fun reset() = set(LyricsOffset.DEFAULT_MS)
}

/** The words in another language, or in Latin letters. */
object Translator {
    enum class Mode { Translate, Romanize }
    class Language(val code: String, val name: String)
    sealed interface Version {
        data object Idle : Version
        data object Working : Version
        class Ready(val lines: List<LyricLineDto>) : Version
        data object Same : Version
        data object Failed : Version
    }

    private val versions = mutableStateMapOf<Mode, Version>()
    var shown by mutableStateOf<Mode?>(null); private set
    var asked by mutableStateOf<Mode?>(null); private set
    /** What goes under each line that is not a gap; null where it would say the same. */
    var words by mutableStateOf<List<String?>?>(null); private set
    var targetName by mutableStateOf(""); private set
    private var generation = 0

    fun version(mode: Mode): Version = versions[mode] ?: Version.Idle

    val languages: List<Language> by lazy {
        runCatching {
            Files.json.parseToJsonElement(LyricsBridge.languagesJson()).jsonObject["translate"]!!.jsonArray.map { it.jsonObject }.map {
                val code = it["code"]!!.jsonPrimitive.content
                val own = Locale.forLanguageTag(code)
                Language(code, own.getDisplayName(Locale.getDefault()).ifEmpty { it["name"]!!.jsonPrimitive.content }.replaceFirstChar(Char::uppercase))
            }
        }.getOrDefault(emptyList())
    }

    val target: Language?
        get() {
            val code = Prefs.string("translation_language").ifEmpty { Prefs.string("app_language") }.ifEmpty { Locale.getDefault().toLanguageTag() }
            fun base(tag: String) = tag.split('-', '_').first().lowercase()
            return languages.firstOrNull { it.code.equals(code, true) } ?: languages.firstOrNull { base(it.code) == base(code) } ?: languages.firstOrNull { base(it.code) == "en" }
        }

    fun canRomanize(lines: List<LyricLineDto>) = lines.any { line -> line.text.any { it.isLetter() && Character.UnicodeScript.of(it.code) != Character.UnicodeScript.LATIN } }

    fun toggle(mode: Mode) {
        val lines = Lyrics.lines.filter { !it.isGap }
        asked = mode
        when (version(mode)) {
            is Version.Ready -> { shown = if (shown == mode) null else mode; update(lines) }
            Version.Working, Version.Same -> Unit
            else -> {
                if (mode == Mode.Romanize && !canRomanize(lines)) { versions[mode] = Version.Same; return }
                val target = target
                val song = Player.current?.id
                if (lines.isEmpty() || target == null || song == null) { versions[mode] = Version.Failed; return }
                if (mode == Mode.Translate) targetName = target.name
                versions[mode] = Version.Working
                val now = generation
                Player.scope.launch {
                    val result: Version = withContext(Dispatchers.Default) {
                        runCatching {
                            if (mode == Mode.Translate) when (val answer = LyricsTranslation.translate(song, lines, target.code)) {
                                is LyricsTranslation.Result.Translated -> Version.Ready(answer.lines)
                                is LyricsTranslation.Result.SameLanguage -> Version.Same
                                else -> Version.Failed
                            } else when (val answer = LyricsTranslation.romanize(song, lines, target.code)) {
                                is LyricsTranslation.RomanizationResult.Romanized -> Version.Ready(answer.lines)
                                LyricsTranslation.RomanizationResult.AlreadyRomanized -> Version.Same
                                else -> Version.Failed
                            }
                        }.getOrDefault(Version.Failed)
                    }
                    if (generation != now) return@launch
                    versions[mode] = if (result is Version.Ready && result.lines.size != lines.size) Version.Failed else result
                    if (versions[mode] is Version.Ready && asked == mode) shown = mode
                    update(lines)
                }
            }
        }
    }

    private fun update(original: List<LyricLineDto>) {
        val ready = shown?.let { version(it) } as? Version.Ready
        words = ready?.takeIf { it.lines.size == original.size }?.lines?.zip(original) { new, old -> new.text.trim().takeIf { it.isNotEmpty() && !it.equals(old.text, true) } }
    }

    val status: String?
        get() {
            val mode = asked ?: return null
            val translating = mode == Mode.Translate
            return when (version(mode)) {
                Version.Working -> if (translating) tr("Translating to %@…", targetName) else tr("Romanizing…")
                Version.Same -> if (translating) tr("Already in %@", targetName) else tr("Already in Latin script")
                Version.Failed -> if (translating) tr("Couldn't translate these lyrics") else tr("Couldn't romanize these lyrics")
                else -> null
            }
        }

    internal fun lyricChanged() { generation++; versions.clear(); shown = null; words = null; asked = null }
    fun reset() = lyricChanged()
}

/** The most replayed moment of a song. */
object BestPart {
    var ms by mutableStateOf<Long?>(null); private set
    private val heard = HashSet<String>()
    private val known = HashMap<String, Long?>()

    val offered: Boolean get() = ms != null && Look.place(PlayerFeature.BestPart) == FeaturePlace.Player && !Player.mixing

    internal fun songChanged(entry: QueueEntry?) {
        ms = null
        val id = entry?.videoId ?: return
        if (Look.place(PlayerFeature.BestPart) == FeaturePlace.Off || id in heard) return
        if (id in known) { ms = known[id]; return }
        Player.scope.launch {
            delay(2_500)
            if (Player.current?.id != entry.id) return@launch
            BestPartBridge.fetch(id, (entry.durationSeconds * 1000).toLong(), Lyrics.lines.map { it.timeMs }, emptyList()) { json, message ->
                Player.scope.launch {
                    val at = json?.let { runCatching { Files.json.parseToJsonElement(it).jsonObject["startMillis"]?.jsonPrimitive?.longOrNull }.getOrNull() }
                    if (at != null || message == null) known[id] = at
                    if (Player.current?.id == entry.id && at != null && Player.now() * 1000 < at) ms = at
                }
            }
        }
    }

    internal fun passed(seconds: Double) { val at = ms ?: return; if (seconds * 1000 >= at) { Player.current?.videoId?.let(heard::add); ms = null } }

    fun jump() { val at = ms ?: return; Player.current?.videoId?.let(heard::add); ms = null; Player.seek(at / 1000.0) }
}

/** Lyrics that were written from a song: a file each. */
object WrittenLyrics {
    const val LABEL = "BitChord"
    @Serializable data class Line(val start: Long, val end: Long, val text: String)
    @Serializable data class Song(val id: String, val title: String, val artist: String, val art: String? = null, val lines: List<Line>, val at: Long)

    var epoch by mutableIntStateOf(0); private set
    private fun name(id: String) = "written/" + MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).take(16).joinToString("") { "%02x".format(it) } + ".json"

    fun song(id: String): Song? { epoch; return Files.read(name(id), Song.serializer()) }
    fun all(): List<Song> { epoch; return Files.file("written").listFiles { f -> f.name.endsWith(".json") }.orEmpty().mapNotNull { Files.read(it, Song.serializer()) }.sortedByDescending { it.at } }
    fun lines(id: String): List<LyricLineDto>? = song(id)?.let { lyric(it.lines) }?.takeIf { it.isNotEmpty() }
    /** With the breaks nobody sings in, which are three dots like in any other lyric, and second voices under the lines they answer. */
    fun lyric(lines: List<Line>) = WrittenLyricBreaks.marked(lines.filter { it.text.isNotBlank() }.sortedBy { it.start }.map { LyricLineDto(maxOf(1, it.start), it.text.trim(), sungUntilMs = it.end) })

    /** Whether the lyric of [id] has breaks, second voices or words that [lines], kept from an earlier time, do not. */
    fun isNewer(id: String, lines: List<LyricLineDto>): Boolean = WrittenLyricBreaks.outdated(lines, lines(id) ?: lines)

    fun keep(song: Song) {
        val file = Files.file(name(song.id))
        file.parentFile?.mkdirs()
        file.writeText(Files.json.encodeToString(Song.serializer(), song))
        epoch++
        Lyrics.writing(song.id, lyric(song.lines))
    }
    fun remove(id: String) { Files.file(name(id)).delete(); epoch++; Lyrics.writing(id, emptyList()) }
}

/**
 * Has what is sung in a song nobody has the words of written down, by a service in the cloud the
 * listener has a key for. Only when it is asked to: the song is sent there, and it is their bill.
 */
object LyricWriting {
    sealed interface State {
        data object Idle : State
        class Writing(val progress: Float, val reading: Boolean = false) : State
        data object NothingSung : State
        class Failed(val reason: String) : State
    }

    private const val WRITER = "lyric_writer_by"
    private const val READER = "lyric_writer_checked_by"

    /** Those that listen, and have a key. */
    val writers: List<AiKind> get() = AiKeys.everyone.filter { it.hears && AiKeys.has(it) }
    /** The one that was chosen, or else the first there is. */
    var writer: AiKind?
        get() { Prefs.epoch; val all = writers; return all.firstOrNull { it.id == Prefs.string(WRITER) } ?: all.firstOrNull() }
        set(value) = Prefs.put(WRITER, value?.id.orEmpty())
    val readers: List<AiKind> get() = listOf(AiKind.GEMINI, AiKind.CLAUDE, AiKind.OPEN_AI, AiKind.GROQ).filter(AiKeys::has)
    /** Who reads over what a service heard. Nobody, if the listener wants it so. */
    var reader: AiKind?
        get() { Prefs.epoch; val chosen = Prefs.string(READER); val all = readers; return if (chosen == "nobody") null else all.firstOrNull { it.id == chosen } ?: all.firstOrNull() }
        set(value) = Prefs.put(READER, value?.id ?: "nobody")
    val ready: Boolean get() = writers.isNotEmpty()
    var automatic: Boolean get() = Prefs.bool("write_missing_lyrics"); set(value) = Prefs.put("write_missing_lyrics", value)

    private var song by mutableStateOf<String?>(null)
    private var state by mutableStateOf<State>(State.Idle)
    private var work: SongWriter? = null
    private var job: Job? = null
    private var unasked = false
    /** A key that is not taken, or a limit, is the same for every song after. */
    private var halted = false

    fun state(id: String?): State = if (id != null && id == song) state else State.Idle

    internal fun nothingFound(entry: QueueEntry) {
        if (automatic && ready && !halted && state(entry.id) == State.Idle && song != entry.id && Player.loadedId == entry.id) write(entry, unasked = true)
    }
    internal fun songChanged(id: String?) { if (unasked && song != id) stop() }
    internal fun keysChanged() { halted = false }

    fun write(entry: QueueEntry, unasked: Boolean = false) {
        val source = Player.loadedPath ?: return
        val kind = writer ?: return
        val hears = AiKeys.service(kind) ?: return
        val reads = reader?.let(AiKeys::service)
        stop()
        val seconds = if (Player.duration > 0) Player.duration else entry.durationSeconds
        if (seconds <= 5) return
        val headers = Player.loadedHeadersNow
        val work = SongWriter()
        this.work = work
        this.unasked = unasked
        song = entry.id
        state = State.Writing(0f)
        job = Player.scope.launch {
            for (second in 0 until 150) { if (Streams.settled(source)) break; delay(1_000) }
            val watch = launch {
                var shown = 0
                while (true) {
                    delay(700)
                    state = State.Writing(work.progress().toFloat(), work.reading())
                    val soFar = work.soFar()
                    if (soFar.size != shown) { shown = soFar.size; Lyrics.writing(entry.id, WrittenLyrics.lyric(soFar.map { WrittenLyrics.Line(it.startMs, it.endMs, it.text) })) }
                }
            }
            val result = withContext(Dispatchers.IO) { runCatching { work.write(hears, reads, entry.title, entry.artist, source, headers, seconds) } }
            watch.cancel()
            if (this@LyricWriting.work !== work) return@launch
            this@LyricWriting.work = null
            result.onSuccess { lines ->
                state = if (lines.isEmpty()) State.NothingSung else State.Idle
                if (lines.isNotEmpty()) WrittenLyrics.keep(WrittenLyrics.Song(entry.id, entry.title, entry.artist, entry.thumbnailUrl,
                    lines.map { WrittenLyrics.Line(it.startMs, it.endMs, it.text) }, System.currentTimeMillis()))
            }.onFailure {
                val why = (it as? AiException)?.said(kind) ?: it.message ?: "$it"
                state = State.Failed(why)
                if (unasked && (it as? AiException)?.lasts == true) halted = true
                Log.note("lyrics not written: $why", entry.id)
            }
        }
    }

    fun stop() {
        work?.stop()
        work = null
        job?.cancel()
        job = null
        if (state is State.Writing) state = State.Idle
        song = null
    }
}

/** The line being sung, over other apps. */
object FloatingLyrics {
    var on by mutableStateOf(Prefs.bool("lyrics_window")); private set
    fun toggle() { on = !on; Prefs.put("lyrics_window", on) }
    fun close() { if (on) toggle() }
}
