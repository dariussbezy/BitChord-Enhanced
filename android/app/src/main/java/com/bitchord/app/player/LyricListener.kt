package com.bitchord.app.player

import android.os.Build
import android.os.PowerManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.bitchord.app.App
import com.bitchord.app.data.Prefs
import com.bitchord.app.ui.root.Navigation
import com.bitchord.nativecore.DecodedPcm
import com.bitchord.nativecore.LyricEar
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Whether word timing is switched on and its model is here. */
object WordTiming {
    var wanted: Boolean
        get() = Prefs.bool("lyric_word_timing")
        set(value) { Prefs.put("lyric_word_timing", value); Lyrics.timingChanged() }
    val ready: Boolean get() = wanted && Models.installed(Models.Model.Lyrics)
}

/**
 * Listens to a song for the letters of its lyric, half a minute at a time: first
 * where the listener is, then onward, then what came before. Only while the
 * player is looked at, and gently for whatever is not needed yet.
 *
 * All of its own state is kept to the main thread; the work is done elsewhere.
 */
object LyricListener {
    /** Songs are heard a little fast: the model misses nothing by it, and there is less to do. */
    class Ear(val speed: Double, val step: Int, val context: Double) {
        val rate = (16_000 / speed).roundToInt()
        val framesPerSecond = (50 / speed).roundToInt()
        val frameMs = 20 * speed
        val skipped = (context * framesPerSecond).roundToInt()
        fun window(start: Double, seconds: Int) = min((seconds + step - 1) / step - 1, max(0, start.toInt() / step))
        fun frames(window: Int, seconds: Int) = min(step, seconds - window * step) * framesPerSecond
        fun opening(second: Int) = second - context
    }
    val QUICK = Ear(1.25, 32, 2.75)
    val CLOSE = Ear(1.0, 26, 2.0)
    private const val WINDOW = 480_080

    class Hearing(val values: ByteArray, val columns: Int, val frameMs: Double)
    fun interface Decode { fun region(start: Double, length: Double, rate: Int): DecodedPcm? }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var ear: LyricEar? = null
    private var opened: String? = null
    private var opens: Deferred<LyricEar?>? = null
    private var alphabet: LyricAlphabet? = null
    private var latin: List<List<Int>> = emptyList()
    private var release: Job? = null

    suspend fun letters(): LyricAlphabet? = if (load() == null) null else alphabet
    fun warm() { scope.launch { load() } }

    private suspend fun load(): LyricEar? {
        val path = if (WordTiming.wanted) Models.path(Models.Model.Lyrics) else null
        if (path == null) { letGo(); return null }
        keep()
        if (opened == path) ear?.let { return it }
        val began = System.currentTimeMillis()
        val job = opens ?: scope.async(Dispatchers.IO) { runCatching { LyricEar.open(path) }.onFailure { Log.note("lyrics: the word timing model did not load: ${it.message}") }.getOrNull() }.also { opens = it }
        val made = job.await()
        if (opens === job) {
            opens = null
            ear = made; opened = path
            if (made != null && alphabet == null) {
                alphabet = withContext(Dispatchers.Default) { LyricAlphabet(made.alphabet()) }
                latin = ('a'..'z').flatMap { alphabet!!.letters("$it") }
                Log.note("lyrics: word timing model ready in %.1f s".format((System.currentTimeMillis() - began) / 1000.0))
            }
        }
        return made
    }

    private fun keep() { release?.cancel(); release = scope.launch { delay(45_000); letGo() } }
    private fun letGo() { ear = null; opened = null }

    // ---- When ---------------------------------------------------------------

    private val inFront: Boolean get() = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    private val looked: Boolean get() = inFront && (Navigation.player || FloatingLyrics.on)
    private suspend fun waitToBeSeen() { while (!looked) delay(400) }

    private val heat: Int get() = if (Build.VERSION.SDK_INT >= 29) App.instance.getSystemService(PowerManager::class.java)?.currentThermalStatus ?: 0 else 0
    private val warmPhone: Boolean get() = Power.low || heat >= 2
    private val hotPhone: Boolean get() = heat >= 3

    // ---- The song about to play ---------------------------------------------

    private class Opening(val song: String, val window: Int, val columns: List<List<Int>>, val heard: Deferred<ByteArray?>)
    private var opening: Opening? = null

    /** Listens to the part a song begins with while its lyric is still being looked for. */
    fun open(song: String, seconds: Double, from: Double, decode: Decode) {
        scope.launch {
            val whole = ceil(seconds).toInt()
            if (whole <= 0 || hotPhone && !Navigation.player || load() == null) return@launch
            val window = QUICK.window(from, whole)
            if (opening?.let { it.song == song && it.window == window } == true) return@launch
            recall(song, whole, QUICK)
            if (heard.any { it.song == song && it.seconds == whole && it.ear === QUICK && window in it.parts } || !looked) return@launch
            opening?.heard?.cancel()
            // The words are not known yet, so every Latin letter is asked for, and the marks between words.
            val columns = listOf(listOf(LyricAlphabet.SILENCE), alphabet!!.gap) + latin
            val made = Opening(song, window, columns, scope.async {
                val sound = sound(QUICK.opening(window * QUICK.step), seconds, QUICK, decode) ?: return@async null
                if (inFront) predict(sound, columns, QUICK.frames(window, whole), QUICK, gently = false, ahead = false) else null
            })
            opening = made
            launch { delay(30_000); if (opening === made) opening = null }
        }
    }

    // ---- A whole song -------------------------------------------------------

    suspend fun hear(
        columns: List<List<Int>>, song: String?, length: Double, from: Double = 0.0, whole: Boolean = false, soon: Boolean, ear: Ear = QUICK,
        silent: (IntRange) -> Boolean = { false }, decode: Decode, playhead: (suspend () -> Double)? = null, soFar: suspend (Hearing, IntRange) -> Boolean = { _, _ -> true },
    ): Hearing? = withContext(Dispatchers.Main.immediate) {
        val seconds = ceil(length).toInt()
        val step = ear.step
        val count = (seconds + step - 1) / step
        if (count <= 0) return@withContext null
        if (song != null) recall(song, seconds, ear)
        var first = if (whole) 0 else ear.window(from, seconds)
        if (ear === QUICK && opening?.let { it.song == song && it.window == first - 1 } == true) first--
        var queue = ((first until count) + (0 until first)).toMutableList()
        val parts = arrayOfNulls<ByteArray>(count)
        // What the listener has words for, and what was tried and did not do.
        var given = IntRange.EMPTY; var refused = IntRange.EMPTY; var refusals = 0
        suspend fun give(some: Hearing, range: IntRange) { if (soFar(some, range)) given = range else { refused = range; given = IntRange.EMPTY; refusals++ } }
        fun until(range: IntRange) = if (range.isEmpty()) 0 else range.last + 1
        fun served(now: Double) = if (whole) now + 8 < until(given) else now + 2 >= given.first && now + 6 < until(given)
        fun range(window: Int) = window * step until min(seconds, (window + 1) * step)
        fun joined(from: Int, to: Int) = Hearing(parts.slice(from..to).fold(ByteArray(0)) { all, one -> all + one!! }, columns.size, ear.frameMs)
        var reading: Pair<Int, Deferred<ByteArray?>>? = null
        var failures = 0
        try {
            while (queue.isNotEmpty()) {
                waitToBeSeen()
                val now = playhead?.invoke() ?: from
                val here = ear.window(now, seconds)
                val kept = queue[0] == here - 1 && !needsSound(queue[0], columns, song, seconds, ear)
                if (!whole && here != queue[0] && !kept && here in queue) {
                    queue = (queue.filter { it >= here }.sorted() + queue.filter { it < here }.sorted()).toMutableList()
                    first = here
                }
                if (!whole && playhead != null && !served(now) && parts[here] != null) {
                    var low = here; var high = here
                    while (low > 0 && parts[low - 1] != null) low--
                    while (high + 1 < count && parts[high + 1] != null) high++
                    val known = low * step until min(seconds, (high + 1) * step)
                    if (known != given && known != refused) { first = low; give(joined(low, high), known); continue }
                }
                if (!whole && playhead != null && !served(now) && now.toInt() - here * step >= 6 && failures == 0 && now.toInt() !in refused && seconds - now.toInt() > 8 &&
                    !silent(max(0, now.toInt() - 3) until min(seconds, now.toInt() - 3 + step)) && needsSound(here, columns, song, seconds, ear)) {
                    // Come in late in a part: listened to from here, not from where the part begins.
                    val start = now.toInt() - 3
                    val part = sound(ear.opening(start), length, ear, decode)?.let { listened(it, columns, min(step, seconds - start) * ear.framesPerSecond, ear, soon = true, gently = false, ahead = false) }
                    if (part == null) { failures++; continue }
                    give(Hearing(part, columns.size, ear.frameMs), start until min(seconds, start + step))
                    continue
                }
                val left = until(given) - now
                if (playhead != null && warmPhone && (queue[0] > here + 1 || queue[0] > here && left > 24)) { delay(2_000); continue }
                if (playhead != null && !whole && warmPhone && queue[0] < here - 1) { delay(4_000); continue }
                val window = queue.removeAt(0)
                val range = range(window)
                val current = reading?.takeIf { it.first == window }?.second
                if (current == null) reading?.second?.cancel()
                reading = null
                queue.firstOrNull()?.let { next ->
                    if (!silent(range(next)) && needsSound(next, columns, song, seconds, ear)) reading = next to scope.async { current?.join(); sound(ear.opening(next * step), length, ear, decode) }
                }
                val made = if (silent(range)) { current?.cancel(); silence(range.count() * ear.framesPerSecond, columns.size) }
                    else part(window, columns, song, length, ear, soon, gently = playhead == null || served(now) && left > 12 || refusals > 0 || hotPhone || warmPhone && window != here, playhead == null, decode, current)
                if (made == null) {
                    if (++failures > 6) return@withContext null
                    Log.note("lyrics: a part of the song was not heard, trying again")
                    queue.add(0, window)
                    delay(failures * 2_000L)
                    continue
                }
                failures = 0
                parts[window] = made
                if (window < first || queue.isEmpty() || (first..window).any { parts[it] == null }) continue
                val reached = range.last + 1
                val at = playhead?.invoke() ?: from
                if ((reached > until(given) || !served(at)) && reached > at && (given.isEmpty() || at + step > until(given))) give(joined(first, window), first * step until reached)
            }
            joined(0, count - 1)
        } finally { reading?.second?.cancel() }
    }

    /** One part of a song by itself. */
    suspend fun hear(columns: List<List<Int>>, song: String?, window: Int, length: Double, soon: Boolean, gently: Boolean, decode: Decode): Hearing? = withContext(Dispatchers.Main.immediate) {
        if (song != null) recall(song, ceil(length).toInt(), QUICK)
        part(window, columns, song, length, QUICK, soon, gently, gently, decode)?.let { Hearing(it, columns.size, QUICK.frameMs) }
    }

    private fun silence(frames: Int, columns: Int): ByteArray {
        val out = ByteBuffer.allocate(frames * columns * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (frame in 0 until frames) for (column in 0 until columns) out.putFloat(if (column == 0) 0f else -20f)
        return out.array()
    }

    // ---- What was heard before ----------------------------------------------

    private class Heard(val song: String, val seconds: Int, val ear: Ear, val columns: List<List<Int>>, val parts: HashMap<Int, ByteArray> = HashMap())
    private val heard = ArrayList<Heard>()

    private suspend fun recall(song: String, seconds: Int, ear: Ear) {
        if (heard.any { it.song == song && it.seconds == seconds && it.ear === ear }) return
        val kept = withContext(Dispatchers.IO) { HearingStore.read(song, seconds, ear) }
        if (kept.isEmpty() || heard.any { it.song == song && it.seconds == seconds && it.ear === ear }) return
        kept.forEach { (columns, parts) -> heard += Heard(song, seconds, ear, columns, HashMap(parts)) }
        while (heard.size > 4) heard.removeAt(0)
        Log.note("lyrics: ${kept.values.sumOf { it.size }} parts of the song known from before", song)
    }

    fun forget(song: String) {
        heard.removeAll { it.song == song }
        if (opening?.song == song) { opening?.heard?.cancel(); opening = null }
        scope.launch(Dispatchers.IO) { HearingStore.remove(song) }
    }

    private fun known(window: Int, columns: List<List<Int>>, song: String?, seconds: Int, ear: Ear): ByteArray? =
        heard.filter { it.song == song && it.seconds == seconds && it.ear === ear }.firstNotNullOfOrNull { entry -> entry.parts[window]?.let { choose(columns, it, entry.columns) } }

    /** With the whole Latin alphabet asked for, another source's words need no second listening. */
    private fun widened(columns: List<List<Int>>): List<List<Int>> { val asked = columns.toSet(); return if (latin.none { it in asked }) columns else columns + latin.filter { it !in asked } }

    private fun choose(columns: List<List<Int>>, part: ByteArray, had: List<List<Int>>): ByteArray? {
        if (columns == had) return part
        val places = HashMap<List<Int>, Int>().apply { had.forEachIndexed { i, one -> putIfAbsent(one, i) } }
        val from = columns.map { places[it] ?: return null }
        val rows = part.size / 4 / had.size
        val out = ByteArray(rows * columns.size * 4)
        for (row in 0 until rows) from.forEachIndexed { index, column -> System.arraycopy(part, (row * had.size + column) * 4, out, (row * columns.size + index) * 4, 4) }
        return out
    }

    private fun remember(part: ByteArray, window: Int, columns: List<List<Int>>, song: String?, seconds: Int, ear: Ear) {
        song ?: return
        val entry = heard.firstOrNull { it.song == song && it.seconds == seconds && it.ear === ear && it.columns == columns }?.also { heard.remove(it) } ?: Heard(song, seconds, ear, columns)
        entry.parts[window] = part
        heard += entry
        while (heard.size > 4) heard.removeAt(0)
        scope.launch(Dispatchers.IO) { HearingStore.write(part, window, columns, song, seconds, ear) }
    }

    private fun opens(window: Int, columns: List<List<Int>>, song: String?, ear: Ear) =
        opening?.takeIf { ear === QUICK && it.song == song && it.window == window && it.columns.containsAll(columns) }

    private fun needsSound(window: Int, columns: List<List<Int>>, song: String?, seconds: Int, ear: Ear) =
        opens(window, columns, song, ear) == null && known(window, columns, song, seconds, ear) == null

    private suspend fun part(window: Int, columns: List<List<Int>>, song: String?, length: Double, ear: Ear, soon: Boolean, gently: Boolean, ahead: Boolean, decode: Decode, reading: Deferred<ByteArray?>? = null): ByteArray? {
        val seconds = ceil(length).toInt()
        val frames = ear.frames(window, seconds)
        if (frames <= 0) return null
        known(window, columns, song, seconds, ear)?.let { return it }
        opens(window, columns, song, ear)?.let { opened ->
            val made = opened.heard.await()
            if (opening === opened) opening = null
            if (made != null && made.size == frames * opened.columns.size * 4) { remember(made, window, opened.columns, song, seconds, ear); return choose(columns, made, opened.columns) }
        }
        val wide = if (song == null) columns else widened(columns)
        val sound = (if (reading != null) reading.await() else sound(ear.opening(window * ear.step), length, ear, decode)) ?: return null
        val part = listened(sound, wide, frames, ear, soon, gently, ahead) ?: return null
        remember(part, window, wide, song, seconds, ear)
        return choose(columns, part, wide)
    }

    // ---- The listening itself -----------------------------------------------

    private suspend fun listened(sound: ByteArray, columns: List<List<Int>>, frames: Int, ear: Ear, soon: Boolean, gently: Boolean, ahead: Boolean): ByteArray? {
        waitToBeSeen()
        return if (soon) predict(sound, columns, frames, ear, gently, ahead) else NextSong.turns.withLock { predict(sound, columns, frames, ear, gently, ahead) }
    }

    /** One piece is heard at a time: the song playing and the one after it are listened to in the same minutes. */
    private val turn = Mutex()
    /** Pieces of the song playing that wait for theirs. It goes first. */
    private var now = 0

    private suspend fun predict(sound: ByteArray, columns: List<List<Int>>, frames: Int, ear: Ear, gently: Boolean, ahead: Boolean): ByteArray? {
        if (!ahead) now++
        try {
            while (ahead && now > 0) delay(100)
            return turn.withLock {
                val model = load() ?: return null
                val asked = columns.map { same -> same.map { it.toUInt() } }
                val work = scope.async(Dispatchers.Default) { runCatching { model.hear(sound, asked, ear.skipped.toUInt(), frames.toUInt(), gently) }.getOrNull() }
                // Stopped with the turn still held: given back first, it was the other song's piece that broke off.
                try { work.await().also { keep() } } catch (e: CancellationException) { model.stop(); withContext(NonCancellable) { work.join() }; throw e }
            }
        } finally { if (!ahead) now-- }
    }

    /** A window of the song at the rate it is heard at, waiting for a file that is still arriving. */
    private suspend fun sound(start: Double, length: Double, ear: Ear, decode: Decode): ByteArray? = withContext(Dispatchers.Default) {
        val rate = ear.rate
        val from = max(0.0, start)
        val until = min(length, start + WINDOW / rate.toDouble())
        val out = ByteArray(WINDOW * 4)
        if (until <= from) return@withContext out
        var had = 0; var stuck = 0
        for (attempt in 0 until 72) {
            currentCoroutineContext().ensureActive()
            val region = runCatching { decode.region(from, until - from, rate) }.getOrNull()
            val count = (region?.pcm?.size ?: 0) / 4
            stuck = if (count == had) stuck + 1 else 0
            had = count
            val ended = stuck >= 29 && until >= length
            if (ended && count == 0) return@withContext out
            if (region != null && region.sampleRate.toInt() == rate && (ended || count / rate.toDouble() >= until - from - 1.5)) {
                val offset = ((region.startSeconds - start) * rate).roundToInt()
                val low = max(0, -offset); val high = min(count, WINDOW - offset)
                if (high > low) System.arraycopy(region.pcm, low * 4, out, (low + offset) * 4, (high - low) * 4)
                return@withContext out
            }
            delay(if (attempt < 12) 250 else 1_000)
        }
        null
    }
}

/** What was heard of a song and not finished, so that an app opened again goes on from there. */
internal object HearingStore {
    private const val VERSION = 1
    private const val STEPS = 8f
    private const val KEPT = 120
    private val root by lazy { File(App.instance.cacheDir, "lyric-heard") }
    private fun folder(song: String) = File(root, MessageDigest.getInstance("SHA-256").digest(song.toByteArray()).joinToString("") { "%02x".format(it) })
    private fun prefix(seconds: Int, ear: LyricListener.Ear) = "$seconds-${ear.rate}-"

    fun read(song: String, seconds: Int, ear: LyricListener.Ear): Map<List<List<Int>>, Map<Int, ByteArray>> {
        val folder = folder(song); val prefix = prefix(seconds, ear)
        val found = HashMap<List<List<Int>>, HashMap<Int, ByteArray>>()
        for (file in folder.listFiles().orEmpty()) {
            if (!file.name.startsWith(prefix)) continue
            val window = file.name.drop(prefix.length).takeWhile { it.isDigit() }.toIntOrNull() ?: continue
            val (columns, part) = runCatching { unpack(file.readBytes()) }.getOrNull() ?: continue
            found.getOrPut(columns) { HashMap() }[window] = part
        }
        if (found.isNotEmpty()) folder.setLastModified(System.currentTimeMillis())
        return found
    }

    fun write(part: ByteArray, window: Int, columns: List<List<Int>>, song: String, seconds: Int, ear: LyricListener.Ear) {
        val folder = folder(song)
        val new = folder.mkdirs()
        val target = File(folder, "${prefix(seconds, ear)}$window-${columns.hashCode().toUInt()}.bin")
        runCatching { val made = File("$target.new"); made.writeBytes(pack(part, columns)); made.renameTo(target) }
        if (new) root.listFiles().orEmpty().let { all -> if (all.size > KEPT) all.sortedBy { it.lastModified() }.take(all.size - KEPT).forEach { it.deleteRecursively() } }
    }

    fun remove(song: String) { folder(song).deleteRecursively() }
    fun removeAll() { root.deleteRecursively() }

    internal fun pack(part: ByteArray, columns: List<List<Int>>): ByteArray {
        val values = ByteBuffer.wrap(part).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val width = columns.size; val rows = values.limit() / width
        val out = ByteBuffer.allocate(12 + columns.sumOf { 4 + it.size * 4 } + rows * (width + 4)).order(ByteOrder.LITTLE_ENDIAN)
        out.putInt(VERSION).putInt(width).putInt(rows)
        for (same in columns) { out.putInt(same.size); same.forEach(out::putInt) }
        for (row in 0 until rows) {
            var top = Float.NEGATIVE_INFINITY
            for (column in 0 until width) top = max(top, values[row * width + column])
            if (!top.isFinite()) top = 0f
            out.putFloat(top)
            for (column in 0 until width) { val below = (top - values[row * width + column]) * STEPS; out.put((if (below.isFinite()) below.roundToInt().coerceIn(0, 255) else 255).toByte()) }
        }
        return out.array()
    }

    internal fun unpack(data: ByteArray): Pair<List<List<Int>>, ByteArray>? {
        val from = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        if (from.int != VERSION) return null
        val width = from.int; val rows = from.int
        if (width !in 1 until 4_000 || rows !in 0 until 100_000) return null
        val columns = List(width) { List(from.int.also { if (it !in 0 until 4_000) return null }) { from.int } }
        if (from.remaining() != rows * (width + 4)) return null
        val out = ByteBuffer.allocate(rows * width * 4).order(ByteOrder.LITTLE_ENDIAN)
        repeat(rows) { val top = from.float; repeat(width) { out.putFloat(top - (from.get().toInt() and 0xFF) / STEPS) } }
        return columns to out.array()
    }
}
