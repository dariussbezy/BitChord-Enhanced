package com.music.bitchord

import com.music.bitchord.data.AppUpdateChecker
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateAssetSelectionTest {

    private val release = Json.parseToJsonElement(
        """
        {"assets":[
          {"name":"BitChord-v1.9.1.apk","browser_download_url":"https://x/universal","state":"uploaded","digest":"sha256:${"a".repeat(64)}","size":100},
          {"name":"BitChord-v1.9.1_arm64-v8a.apk","browser_download_url":"https://x/arm64","state":"uploaded","digest":"sha256:${"b".repeat(64)}","size":70},
          {"name":"BitChord-v1.9.1_armeabi-v7a.apk","browser_download_url":"https://x/arm","state":"uploaded","digest":"sha256:${"c".repeat(64)}","size":60},
          {"name":"BitChordTV-v1.9.1.apk","browser_download_url":"https://x/tv","state":"uploaded","digest":"sha256:${"d".repeat(64)}","size":90}
        ]}
        """.trimIndent(),
    ).jsonObject

    @Test
    fun `the device ABI split wins over the universal APK`() {
        val asset = AppUpdateChecker.selectUpdateApk(release, listOf("arm64-v8a", "armeabi-v7a"), "BitChord-")
        assertEquals("BitChord-v1.9.1_arm64-v8a.apk", asset?.name)
        assertEquals("https://x/arm64", asset?.url)
        assertEquals("b".repeat(64), asset?.sha256)
        assertEquals(70L, asset?.size)
    }

    @Test
    fun `the universal APK is the fallback when no ABI matches`() {
        val asset = AppUpdateChecker.selectUpdateApk(release, listOf("x86_64"), "BitChord-")
        assertEquals("BitChord-v1.9.1.apk", asset?.name)
    }

    @Test
    fun `the TV APK is never selected by the phone prefix`() {
        val asset = AppUpdateChecker.selectUpdateApk(release, listOf("arm64-v8a"), "BitChord-")
        assertEquals("BitChord-v1.9.1_arm64-v8a.apk", asset?.name)
        assertNull(AppUpdateChecker.selectUpdateApk(release, emptyList(), "NoSuchPrefix-"))
    }

    @Test
    fun `a different or unreadable package is refused, never thrown`() {
        assertEquals(true, AppUpdateChecker.isExpectedPackage("com.music.bitchord", "com.music.bitchord"))
        // A dev build offered the release APK.
        assertEquals(false, AppUpdateChecker.isExpectedPackage("com.music.bitchord", "com.dev.bitchord"))
        assertEquals(false, AppUpdateChecker.isExpectedPackage(null, "com.music.bitchord"))
    }

    private fun apk(name: String) =
        """{"name":"$name","browser_download_url":"https://x/$name","state":"uploaded"}"""

    private fun releases(vararg assetNames: List<String>) = Json.parseToJsonElement(
        assetNames.joinToString(",", "[", "]") { names -> """{"assets":[${names.joinToString(",") { apk(it) }}]}""" },
    ).jsonArray

    @Test
    fun `releases of the iPhone app and of the models are passed over`() {
        val update = AppUpdateChecker.findUpdate(
            releases(listOf("BitChord-1.4.0.ipa", "writer-small-encoder.rten"), listOf("BitChord-Enhanced-v1.1_arm64-v8a.apk")),
            listOf("arm64-v8a"),
            "BitChord-Enhanced-",
        )
        assertEquals("1.1", update?.version)
        assertEquals("BitChord-Enhanced-v1.1_arm64-v8a.apk", update?.asset?.name)
    }

    @Test
    fun `the version comes from the file name, not the release order`() {
        val update = AppUpdateChecker.findUpdate(
            releases(listOf("BitChord-Enhanced-v1.9.apk"), listOf("BitChord-Enhanced-v1.10.1_arm64-v8a.apk")),
            listOf("arm64-v8a"),
            "BitChord-Enhanced-",
        )
        assertEquals("1.10.1", update?.version)
    }

    @Test
    fun `a beta is offered on the Beta channel only, the later of two`() {
        fun beta(name: String) = """{"prerelease":true,"assets":[${apk(name)}]}"""
        val all = Json.parseToJsonElement(
            "[${beta("BitChord-Enhanced-v1.2-beta2.apk")},${beta("BitChord-Enhanced-v1.2-beta1.apk")}," +
                """{"assets":[${apk("BitChord-Enhanced-v1.1.apk")}]}]""",
        ).jsonArray
        fun version(beta: Boolean) = AppUpdateChecker.findUpdate(all, listOf("arm64-v8a"), "BitChord-Enhanced-", beta)?.version
        assertEquals("1.1", version(beta = false))
        assertEquals("1.2-beta2", version(beta = true))
    }

    @Test
    fun `there is nothing to offer when no release has an APK`() {
        assertNull(AppUpdateChecker.findUpdate(releases(listOf("BitChord-1.4.0.ipa")), emptyList(), "BitChord-Enhanced-"))
    }
}
