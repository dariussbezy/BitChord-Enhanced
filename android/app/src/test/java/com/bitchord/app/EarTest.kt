package com.bitchord.app

import android.os.Looper
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ProcessLifecycleOwner
import com.bitchord.app.data.Prefs
import com.bitchord.app.player.LyricFitter
import com.bitchord.app.player.LyricListener
import com.bitchord.app.player.Models
import com.bitchord.app.ui.root.Navigation
import com.bitchord.nativecore.DecodedPcm
import com.music.bitchord.data.lyrics.LyricLineDto
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import org.json.JSONArray
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Words timed by the app's own code with the real model:
 * `-Dear=<folder> -Duniffi.component.native_core.libraryOverride=<the engine for this computer>`. The folder has
 * `lyric-ear.rten`, `song.m4a` and `words.json`: lines of `[word, milliseconds]`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = ScreensApp::class, sdk = [34])
class EarTest {
    @Test fun words() {
        val folder = System.getProperty("ear").orEmpty(); assumeTrue(folder.isNotEmpty())
        val app = App.instance; val name = Models.Model.Lyrics.file
        File(app.filesDir, "models").mkdirs(); java.nio.file.Files.createSymbolicLink(File(app.filesDir, "models/$name").toPath(), File(folder, name).toPath())
        Prefs.put("lyric_word_timing", true); Navigation.player = true
        (ProcessLifecycleOwner.get().lifecycle as LifecycleRegistry).currentState = Lifecycle.State.RESUMED
        val sung = JSONArray(File(folder, "words.json").readText()).let { all -> (0 until all.length()).map { l -> all.getJSONArray(l).let { line -> (0 until line.length()).map { line.getJSONArray(it).let { word -> word.getString(0).trim() to word.getLong(1) } } } } }
        val lines = sung.map { line -> LyricLineDto(line[0].second / 1000 * 1000, line.joinToString(" ") { it.first }) }
        val decode = LyricListener.Decode { start, length, rate ->
            val run = ProcessBuilder("ffmpeg", "-loglevel", "error", "-ss", "$start", "-t", "$length", "-i", "$folder/song.m4a", "-ac", "1", "-ar", "$rate", "-f", "f32le", "-").start()
            val pcm = run.inputStream.readBytes(); run.waitFor(20, TimeUnit.SECONDS)
            DecodedPcm(pcm, rate.toUInt(), start)
        }
        val job = CoroutineScope(Dispatchers.Default).async { LyricFitter.fit(lines, "test", 78.0, 0.0, soon = true, decode = decode) }
        val end = System.currentTimeMillis() + 100_000
        while (!job.isCompleted) { shadowOf(Looper.getMainLooper()).idleFor(50, TimeUnit.MILLISECONDS); Thread.sleep(10); assertTrue("too long", System.currentTimeMillis() < end) }
        val done = job.getCompleted()!!
        val off = done.lines.filter { !it.isGap }.zip(sung).flatMap { (line, words) -> line.words.map { it.startMs }.zip(words.map { it.second }) }.map { (a, b) -> a - b }.sorted()
        val middle = off[off.size / 2]; val far = off.map { abs(it - middle) }.sorted()
        println("EAR ${done.note}; ${off.size} of ${sung.sumOf { it.size }} words, shifted $middle ms, half within ${far[far.size / 2]} ms, 90% within ${far[far.size * 9 / 10]} ms")
        assertTrue(off.size >= sung.sumOf { it.size } * 0.9); assertTrue(far[far.size / 2] <= 80); assertTrue(far[far.size * 9 / 10] <= 400)
    }
}
