package com.bitchord.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.bitchord.app.data.Auth
import com.bitchord.app.data.Downloads
import com.bitchord.app.data.YouTube
import com.bitchord.app.player.Player
import com.bitchord.app.player.QueueEntry
import com.bitchord.app.ui.kit.Cover
import com.bitchord.app.ui.kit.LocalCloseSheet
import com.bitchord.app.ui.kit.Sheets
import com.bitchord.app.ui.kit.Spinner
import com.bitchord.app.ui.kit.SymbolIcon
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Toast
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.colors
import com.bitchord.app.ui.kit.tr
import com.music.bitchord.data.`import`.SpotifyImportBridge
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject

/** A public Spotify playlist, song by song found again on YouTube Music. */
object SpotifyImport {
    private class Row(val title: String, val artists: String, val ms: Long) { var state by mutableStateOf("WAITING"); var found by mutableStateOf<QueueEntry?>(null) }
    fun show() = Sheets.show { Sheet() }

    private suspend fun ask(run: (SpotifyImportBridge.ResultCallback) -> Unit): JSONObject = suspendCancellableCoroutine { wait -> run { json, why -> if (wait.isActive) wait.resumeWith(if (json != null) runCatching { JSONObject(json) } else Result.failure(IllegalStateException(why ?: "no answer"))) } }

    @Composable
    private fun Sheet() {
        val close = LocalCloseSheet.current; val scope = rememberCoroutineScope(); var link by remember { mutableStateOf("") }; var name by remember { mutableStateOf("") }; var error by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }; var creating by remember { mutableStateOf(false) }
        val rows = remember { mutableStateListOf<Row>() }; var job by remember { mutableStateOf<Job?>(null) }
        fun load() { job?.cancel(); job = scope.launch {
            busy = true; error = null; rows.clear()
            try {
                val list = ask { SpotifyImportBridge.playlist(link.trim(), it) }; name = list.getString("name"); val tracks = list.getJSONArray("tracks")
                for (i in 0 until tracks.length()) tracks.getJSONObject(i).let { rows += Row(it.optString("title"), it.optString("artists"), it.optLong("durationMs")) }
                val gate = Semaphore(3)
                rows.toList().map { row -> async { gate.withPermit {
                    val match = try { ask { SpotifyImportBridge.match(row.title, row.artists, row.ms, null, it) } } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                    val id = match?.optString("videoId")?.takeIf { it.isNotEmpty() && it != "null" }
                    if (match?.optString("status") == "MATCHED" && id != null) row.found = QueueEntry.youtube(id, match.optString("title", row.title), match.optString("artist", row.artists), match.optString("thumbnailUrl").takeIf { it.startsWith("http") }, match.optString("durationText").takeIf { it != "null" })
                    row.state = match?.optString("status") ?: "MISSING"
                } } }.awaitAll()
            } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.message }
            busy = false
        } }
        val found = rows.mapNotNull { it.found }; val done = rows.count { it.state != "WAITING" }
        FormSheet(tr("Import from Spotify")) {
            Section(footer = tr("Paste a public share link.")) { FieldRow("", link, tr("Paste a Spotify playlist link"), options = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false)) { link = it }; ButtonRow(tr("Load Playlist"), enabled = link.isNotBlank() && !busy) { load() } }
            error?.let { Text(it, Type.footnote, colors.red, Modifier.padding(horizontal = 16.dp)) }
            if (busy && rows.isEmpty()) Row(Modifier.fillMaxWidth(), Arrangement.Center) { Spinner() }
            if (rows.isNotEmpty()) {
                if (found.isNotEmpty() && !busy) Section(footer = if (found.size < rows.size) tr("%@ of %@ tracks will be imported. The rest are shown as a choice or missing and are left out.", found.size, rows.size) else null) {
                    if (Auth.signedIn) ButtonRow(tr(if (creating) "Creating…" else "Create Playlist"), enabled = !creating) { creating = true; Player.scope.launch { val why = YouTube.create(name, "PRIVATE", found.mapNotNull { it.videoId }); creating = false; if (why == null) { Toast.show(tr("Imported “%@” with %@ of %@ tracks", name, found.size, rows.size)); close() } else Toast.failure(why) } }
                    else ButtonRow(tr("Sign in to create the playlist")) { close(); Auth.loginPresented = true }
                    ButtonRow(tr("Play")) { Player.play(found, 0, name) }
                    ButtonRow(tr("Download All")) { found.forEach { Downloads.ask(it) } }
                }
                Section(if (busy) tr("%@ · %@ of %@", name, done, rows.size) else name) { for (row in rows) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 7.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Cover(row.found?.thumbnailUrl, 40.dp, radius = 6.dp); Column(Modifier.weight(1f)) { Text(row.title, Type.body, lines = 1); Text(row.artists, Type.footnote, colors.secondary, lines = 1) }
                    when (row.state) { "WAITING" -> Spinner(16.dp); "MATCHED" -> SymbolIcon("checkmark.circle.fill", 17.dp, tint = colors.green); "AMBIGUOUS" -> SymbolIcon("questionmark.circle", 17.dp, tint = colors.orange); else -> SymbolIcon("xmark.circle", 17.dp, tint = colors.tertiary) }
                } }
            }
        }
    }
}
