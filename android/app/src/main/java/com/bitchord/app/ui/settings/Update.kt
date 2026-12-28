package com.bitchord.app.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.bitchord.app.App
import com.bitchord.app.BuildConfig
import com.bitchord.app.data.Haptic
import com.bitchord.app.data.Haptics
import com.bitchord.app.data.Prefs
import com.bitchord.app.player.Player
import com.bitchord.app.ui.kit.CapsuleButton
import com.bitchord.app.ui.kit.Detent
import com.bitchord.app.ui.kit.Pressable
import com.bitchord.app.ui.kit.Sheets
import com.bitchord.app.ui.kit.Spinner
import com.bitchord.app.ui.kit.SymbolIcon
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Toast
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.colors
import com.bitchord.app.ui.kit.rounded
import com.bitchord.app.ui.kit.semibold
import com.bitchord.app.ui.kit.tap
import com.bitchord.app.ui.kit.tr
import com.bitchord.app.ui.pages.Ring
import com.bitchord.app.ui.root.Actions
import com.music.bitchord.data.http.Http
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray

/** New versions, from this app's own releases on GitHub. */
object Updates {
    const val PAGE = "https://github.com/dariussbezy/BitChord-Enhanced"
    private const val API = "https://api.github.com/repos/dariussbezy/BitChord-Enhanced/releases?per_page=50"
    class Release(val version: String, val notes: String, val at: Long, val page: String, val apk: String?, val bytes: Long, val sha256: String?, val sample: Boolean = false)

    val version: String get() = BuildConfig.VERSION_NAME.substringBefore('-')
    var beta: Boolean get() = Prefs.string("update_channel") == "beta"; set(value) { Prefs.put("update_channel", if (value) "beta" else "stable"); latest = null; Player.scope.launch { check() } }
    var latest by mutableStateOf<Release?>(null); private set
    var checking by mutableStateOf(false); private set
    var problem by mutableStateOf<String?>(null); private set
    var coming by mutableStateOf<Float?>(null); private set
    private var none by mutableStateOf(false)
    private var hidden by mutableStateOf(Prefs.string("hidden_update"))
    private var job: Job? = null

    val newer: Release? get() = latest?.takeIf { it.sample || compare(it.version, version) > 0 }
    /** What the card on Home is about. */
    val offered: Release? get() = newer?.takeIf { it.sample || it.version != hidden }
    fun hide() { val now = offered ?: return; if (now.sample) latest = null else { hidden = now.version; Prefs.put("hidden_update", now.version) } }
    fun sample() { val parts = version.split('.'); latest = Release("${parts[0]}.${(parts.getOrNull(1)?.toIntOrNull() ?: 0) + 1}.0", tr("This is only a test. A real update has its notes here."), System.currentTimeMillis(), "$PAGE/releases", null, 0, null, true) }

    val summary: String get() {
        val last = (Prefs.get("update_checked") as? Long)?.let { DateUtils.getRelativeTimeSpanString(it).toString() }
        return if (checking) tr("Checking…") else problem ?: newer?.let { tr("BitChord Enhanced %@ is ready to install.", it.version) } ?: if (none) tr("No release has been published yet.") else if (last == null) tr("Not checked yet") else tr("Up to date · checked %@", last)
    }

    /** Looks when the app opens, but no more than every six hours. */
    fun look() { if (latest == null && System.currentTimeMillis() - ((Prefs.get("update_asked") as? Long) ?: 0L) > 6 * 3_600_000L || latest == null && newer == null && Prefs.string("update_known").isNotEmpty()) Player.scope.launch { check() } }

    suspend fun check(): Release? {
        if (checking) return newer
        checking = true; problem = null; none = false
        try {
            Prefs.put("update_asked", System.currentTimeMillis())
            val all = JSONArray(Http.getText(API, mapOf("Accept" to "application/vnd.github+json", "User-Agent" to "BitChord updater")))
            val found = (0 until all.length()).map(all::getJSONObject).filter { !it.optBoolean("draft") }.firstNotNullOfOrNull { one ->
                val tag = one.getString("tag_name")
                val fits = if (beta) one.optBoolean("prerelease") && tag.startsWith("beta-v") || !one.optBoolean("prerelease") && tag.matches(Regex("[vV]?\\d.*")) else !one.optBoolean("prerelease") && tag.matches(Regex("[vV]?\\d.*"))
                val assets = one.optJSONArray("assets"); val apk = assets?.let { list -> (0 until list.length()).map(list::getJSONObject).firstOrNull { it.optString("name").endsWith(".apk", true) && it.optString("browser_download_url").startsWith("$PAGE/releases/download/") } }
                if (!fits || apk == null) null else Release(tag.removePrefix("beta-").trimStart('v', 'V'), one.optString("body"), runCatching { Instant.parse(one.optString("published_at")).toEpochMilli() }.getOrDefault(0), one.optString("html_url"), apk.getString("browser_download_url"), apk.optLong("size"), apk.optString("digest").removePrefix("sha256:").takeIf { it.length == 64 })
            }
            none = found == null; latest = found
            Prefs.put("update_checked", System.currentTimeMillis()); Prefs.put("update_known", newer?.version.orEmpty())
        } catch (e: CancellationException) { throw e } catch (_: Exception) { problem = tr("Couldn’t check GitHub. Try again.") } finally { checking = false }
        return newer
    }

    fun compare(a: String, b: String): Int {
        fun parts(text: String) = text.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val x = parts(a); val y = parts(b)
        for (i in 0 until maxOf(x.size, y.size)) (x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }).let { if (it != 0) return it }
        return 0
    }

    /** Brings the file, checks it is the one GitHub has, and hands it to Android's installer. */
    fun install(release: Release) {
        if (release.sample) return Toast.show(tr("This is only a test: there is nothing to install."), Toast.Kind.Info)
        val from = release.apk ?: return Actions.open(release.page)
        if (!App.instance.packageManager.canRequestPackageInstalls()) { Toast.show(tr("Allow BitChord to install updates, then try again."), Toast.Kind.Info); App.instance.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${App.instance.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return }
        if (job?.isActive == true) return
        job = Player.scope.launch {
            coming = 0f
            try {
                val file = File(App.instance.cacheDir, "shared").apply { mkdirs() }.resolve("update.apk")
                withContext(Dispatchers.IO) {
                    val sum = MessageDigest.getInstance("SHA-256"); val client = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
                    client.newCall(Request.Builder().url(from).build()).execute().use { answer ->
                        if (!answer.isSuccessful) error("HTTP ${answer.code}")
                        val whole = answer.body.contentLength().takeIf { it > 0 } ?: release.bytes; var got = 0L; val part = ByteArray(1 shl 16)
                        file.outputStream().use { out -> answer.body.byteStream().use { input -> while (true) { ensureActive(); val n = input.read(part); if (n < 0) break; out.write(part, 0, n); sum.update(part, 0, n); got += n; if (whole > 0) coming = got.toFloat() / whole } } }
                    }
                    val is256 = sum.digest().joinToString("") { "%02x".format(it) }
                    if (release.sha256 != null && !is256.equals(release.sha256, true)) { file.delete(); error(tr("The file is not the one that was published.")) }
                }
                App.instance.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(FileProvider.getUriForFile(App.instance, "${App.instance.packageName}.files", file), "application/vnd.android.package-archive").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
            } catch (e: CancellationException) { throw e } catch (e: Exception) { Toast.failure(tr("The update could not be downloaded. %@", e.message.orEmpty())) } finally { coming = null }
        }
    }
    fun stop() { job?.cancel() }
}

/** On Home, when there is a new version. */
@Composable
fun UpdateCard(modifier: Modifier) {
    val release = Updates.offered ?: return
    Row(modifier.fillMaxWidth().background(colors.accent.copy(alpha = 0.14f), rounded(18.dp)).tap { show(release) }.padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        SymbolIcon("arrow.down.app.fill", 26.dp, tint = colors.accent)
        Column(Modifier.weight(1f)) { Text(tr("BitChord Enhanced %@", release.version), Type.headline, lines = 1); Text(tr(if (release.sample) "A test update" else "Ready to install"), Type.footnote, colors.secondary) }
        Text(tr("View"), Type.subheadline.semibold, colors.accent)
        Pressable({ Updates.hide() }, Modifier.size(36.dp), label = tr("Hide")) { SymbolIcon("xmark", 12.dp, tint = colors.secondary) }
    }
}

private fun show(release: Updates.Release) = Sheets.show(Detent.Medium, Detent.Large) {
    FormSheet(tr("Release Details")) {
        Section(tr("Version")) { ValueRow(tr("Installed"), Updates.version); ValueRow(tr("Published"), release.version); if (release.at > 0) ValueRow(tr("Published on"), DateUtils.formatDateTime(App.instance, release.at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR)); if (release.bytes > 0) ValueRow(tr("Size"), sizeOf(release.bytes)) }
        if (release.notes.isNotBlank()) Section(tr("What’s New")) { Column(Modifier.padding(16.dp), Arrangement.spacedBy(6.dp)) { for (line in release.notes.lines()) if (line.isNotBlank()) { val head = line.startsWith("#"); Text(line.trimStart('#', ' ').replace(Regex("^[*-] "), "• ").replace("**", "").replace("`", ""), if (head) Type.headline else Type.subheadline) } } }
        val coming = Updates.coming
        if (coming != null) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) { Ring(coming, 26.dp); Text(tr("Downloading…"), Type.body); Text(tr("Cancel"), Type.body, colors.accent, Modifier.tap { Updates.stop() }) }
        else CapsuleButton(tr("Install"), Modifier.fillMaxWidth(), "arrow.down.circle") { Updates.install(release) }
        Section { LinkRow(tr("Open Release Page")) { Actions.open(release.page) } }
    }
}

@Composable
fun UpdateRow() {
    val newer = Updates.newer
    RowBase(tr(if (newer == null) "Check for Updates" else "Update Available"), Updates.summary, if (newer == null) "arrow.triangle.2.circlepath" else "arrow.down.app.fill", onTap = { Haptics.play(Haptic.Tap); if (newer != null) show(newer) else Player.scope.launch { Updates.check()?.let(::show) } }) { if (Updates.checking) Spinner(18.dp) }
}

@Composable
fun UpdatesPage() = SettingsForm(tr("Software Update")) {
    Prefs.epoch; val newer = Updates.newer
    Section(footer = tr("BitChord Enhanced looks for an update when it opens and leaves a card on Home. Android asks before anything is installed. The test shows all of that for an update that does not exist.")) {
        RowBase(tr("BitChord Enhanced %@", newer?.version ?: Updates.version), Updates.summary)
        if (newer != null) ButtonRow(tr("What’s New")) { show(newer) }
        ButtonRow(tr("Check for Updates"), enabled = !Updates.checking) { Player.scope.launch { Updates.check() } }
        ButtonRow(tr("Show a Test Update")) { Updates.sample() }
    }
    Section(footer = tr(if (Updates.beta) "New features early, with less testing." else "Finished releases only.")) { ChoiceRow(tr("Update Channel"), listOf(false to tr("Stable"), true to tr("Beta")), Updates.beta) { Updates.beta = it } }
    Section(tr("This Build")) { ValueRow(tr("Version"), "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"); LinkRow(tr("All Releases")) { Actions.open("${Updates.PAGE}/releases") } }
}
