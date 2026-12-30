package com.bitchord.app

import com.bitchord.app.ui.settings.Updates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What is taken for an update, out of everything this app's page on GitHub has. */
@RunWith(RobolectricTestRunner::class)
@Config(application = ScreensApp::class, sdk = [34])
class UpdatesTest {
    private fun release(tag: String, vararg files: String, prerelease: Boolean = false, draft: Boolean = false) =
        """{"tag_name":"$tag","draft":$draft,"prerelease":$prerelease,"body":"Notes","published_at":"2026-12-30T15:00:00Z","html_url":"${Updates.PAGE}/releases/tag/$tag","assets":[""" +
            files.joinToString(",") { """{"name":"$it","size":5,"digest":"sha256:${"a".repeat(64)}","browser_download_url":"${Updates.PAGE}/releases/download/$tag/$it"}""" } + "]}"
    private val models = release("lyrics-writer-v1", "lyric-ear.rten", prerelease = true) + "," + release("models-v1", "lyric_timing.aar", prerelease = true)

    @Test fun theModelsAreNoUpdate() { assertNull(Updates.pick("[$models]", false)); assertNull(Updates.pick("[$models]", true)) }

    @Test fun bothPhonesInOneRelease() {
        val found = Updates.pick("[${release("v1.0.0", "BitChord-1.0.0-build28-ios-unsigned.ipa", "BitChord-Enhanced-1.0.0-emulator.apk", "BitChord-Enhanced-1.0.0.apk", "release.json")},$models]", false)!!
        assertEquals("1.0.0", found.version)
        assertTrue(found.apk!!.endsWith("/v1.0.0/BitChord-Enhanced-1.0.0.apk")); assertEquals(64, found.sha256!!.length); assertTrue(found.at > 0)
    }

    @Test fun oneForTheIPhoneAloneIsPassedOver() =
        assertEquals("1.0.0", Updates.pick("[${release("v1.0.1", "BitChord-1.0.1-build29-ios-unsigned.ipa")},${release("v1.0.0", "BitChord-Enhanced-1.0.0.apk")}]", false)!!.version)

    @Test fun betasAreForThoseWhoAsked() {
        val all = "[${release("v2.0.0", "a.apk", draft = true)},${release("beta-v1.1.0", "a.apk", prerelease = true)},${release("v1.0.0", "a.apk")}]"
        assertEquals("1.0.0", Updates.pick(all, false)!!.version); assertEquals("1.1.0", Updates.pick(all, true)!!.version)
    }

    @Test fun newerIsByNumber() { assertTrue(Updates.compare("1.0.10", "1.0.9") > 0); assertTrue(Updates.compare("1.1.0", "1.0.0") > 0); assertEquals(0, Updates.compare("1.0", "1.0.0")) }
}
