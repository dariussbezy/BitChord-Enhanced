package com.bitchord.app

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onNodeWithContentDescription
import com.bitchord.app.data.Prefs
import com.bitchord.app.player.Lyrics
import com.bitchord.app.player.Player
import com.bitchord.app.player.QueueEntry
import com.bitchord.app.ui.root.Navigation
import com.bitchord.app.ui.root.Root
import com.bitchord.nativecore.PlaybackState
import com.music.bitchord.data.lyrics.LyricLineDto
import com.music.bitchord.data.lyrics.LyricWordDto
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Everything but the engine, which is built for phones. */
class ScreensApp : App() {
    override fun startEngine(): com.bitchord.nativecore.PlayerEngine? = null
}

/**
 * The app's screens as pictures, without a phone:
 * `./gradlew :app:testDebugUnitTest --tests '*Screens.welcome' -Dscreens=<folder>`.
 */
@RunWith(RobolectricTestRunner::class)
class Screens {
    @get:Rule val rule = createComposeRule()
    private val folder = System.getProperty("screens").orEmpty()

    private fun show(content: @Composable () -> Unit) {
        assumeTrue("Only when pictures are asked for", folder.isNotEmpty())
        rule.mainClock.autoAdvance = false
        rule.setContent(content)
    }

    private fun after(milliseconds: Long) = rule.mainClock.advanceTimeBy(milliseconds)

    private fun shoot(name: String) {
        val picture = rule.onRoot().captureToImage().asAndroidBitmap()
        File(folder).mkdirs()
        File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    // ---- A song playing, without one ---------------------------------------

    private val covers = System.getProperty("covers").orEmpty()
    private fun <T> put(on: Any, field: String, value: T) {
        val state = on.javaClass.getDeclaredField("$field\$delegate").apply { isAccessible = true }.get(on)
        @Suppress("UNCHECKED_CAST")
        when (state) {
            is androidx.compose.runtime.MutableIntState -> state.intValue = value as Int
            is androidx.compose.runtime.MutableDoubleState -> state.doubleValue = value as Double
            is androidx.compose.runtime.MutableState<*> -> (state as androidx.compose.runtime.MutableState<T>).value = value
        }
    }

    private fun song(n: Int, title: String, artist: String, auto: Boolean = false) =
        QueueEntry.youtube("id$n", title, artist, "$covers/$n.jpg", "3:4$n").copy(fromAutoplay = auto, contextOrder = if (auto) null else n)

    private val songs = listOf(song(0, "Neon Harbour", "Lena Vale & The Tides"), song(1, "Slow Morning", "Oren Park"), song(2, "Violet Hour", "Mira Sol"), song(3, "Paper Trains", "Ada Finch"),
        song(4, "Golden Static", "Kite Theory", true), song(5, "Low Tide", "Lena Vale", true))

    private fun playing() {
        Prefs.put("onboarding_done", true)
        put(Player, "queue", songs); put(Player, "current", songs[0]); put(Player, "playingIndex", 0); put(Player, "context", "Late Night Drive")
        put(Player, "duration", 221.0); put(Player, "positionSecond", 74.0); put(Player, "state", PlaybackState.PLAYING)
        Player.javaClass.getDeclaredField("position").apply { isAccessible = true }.set(Player, 74.0)
        fun line(at: Long, text: String, behind: String? = null): LyricLineDto {
            val words = text.split(' '); val each = 3_200L / words.size
            return LyricLineDto(at, text, words.mapIndexed { i, w -> LyricWordDto(at + i * each, at + (i + 1) * each, w) }, background = behind?.let { b -> LyricLineDto(at + 1500, b, b.split(' ').mapIndexed { i, w -> LyricWordDto(at + 1500 + i * 400, at + 1900 + i * 400, w) }) })
        }
        put(Lyrics, "lines", listOf(line(60_000, "The harbour lights are calling out my name"), line(64_500, "And every wave remembers what we said"), line(68_500, "Hold on, hold on to me", "hold on to me"),
            line(72_500, "We are running where the neon never sleeps"), line(77_000, "So let the city drown us in its glow"), line(81_000, "I will find you in the undertow"), line(85_000, "Hold on, hold on to me"), LyricLineDto(89_000, ""), line(99_000, "Morning comes and paints the water gold")))
        put(Lyrics, "looked", true); put(Lyrics, "loading", false)
    }

    @Test fun player() {
        assumeTrue(folder.isNotEmpty())
        playing()
        show { Root() }
        after(600); Thread.sleep(1500); after(600); shoot("shell")
        Navigation.openPlayer("Main")
        after(120); shoot("player0")
        after(1200); Thread.sleep(2500); after(1500); Thread.sleep(500); after(800); shoot("player1")
        Navigation.pane = null
        rule.onNodeWithContentDescription("Lyrics").performClick(); after(1800); Thread.sleep(300); after(400); shoot("player2")
        rule.onNodeWithContentDescription("Up Next").performClick(); after(1500); Thread.sleep(500); after(300); shoot("player3")
        rule.onNodeWithContentDescription("More").performClick(); after(900); shoot("player4")
    }

    @Test fun welcome() {
        show { Root() }
        after(200)
        Thread.sleep(9_000)
        after(4_000)
        shoot("welcome1")
        rule.onNodeWithText("Skip").performClick()
        after(2_000)
        shoot("welcome2")
        rule.onNodeWithText("Continue as Guest").performClick()
        after(2_000)
        shoot("welcome3")
    }
}
