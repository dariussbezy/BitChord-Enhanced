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
import com.bitchord.app.ui.root.Root
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Everything but the engine, which is built for phones. */
class ScreensApp : App() {
    override fun startEngine() = Unit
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
