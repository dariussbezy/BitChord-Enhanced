package com.bitchord.app.ui.pages

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.bitchord.app.data.YouTube
import com.bitchord.app.player.Log
import com.bitchord.app.player.QueueEntry
import com.bitchord.app.ui.kit.Detent
import com.bitchord.app.ui.kit.RoundButton
import com.bitchord.app.ui.kit.Sheets
import com.bitchord.app.ui.kit.Spinner
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.colors
import com.bitchord.app.ui.kit.tr
import com.bitchord.app.ui.root.Actions
import com.bitchord.app.ui.settings.FormSheet
import com.bitchord.app.ui.settings.RowBase
import com.bitchord.app.ui.settings.Section
import com.bitchord.app.ui.settings.ValueRow
import com.music.bitchord.data.http.Http
import com.music.bitchord.data.innertube.PageWords
import java.text.NumberFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Who made a song, when it came out, and what this app did to play it. */
object SongInfo {
    private class Info(val album: String?, val released: String?, val views: String?, val likes: String?, val comments: String?, val credits: List<Pair<String, String>>, val failed: Boolean)

    fun show(entry: QueueEntry) = Sheets.show(Detent.Medium, Detent.Large) { Sheet(entry) }
    fun log(entry: QueueEntry) = Sheets.show(Detent.Large) {
        val text = remember { Log.text(entry.id) }
        FormSheet(tr("Track Log"), leading = { RoundButton("square.and.arrow.up", tr("Share"), { Actions.share("${entry.title} — ${entry.artist}\n\n$text") }) }) { SelectionContainer { Text(text.ifEmpty { tr("Nothing here yet.") }, Type.caption, colors.secondary) } }
    }

    @Composable
    private fun Sheet(entry: QueueEntry) {
        var info by remember { mutableStateOf<Info?>(null) }
        LaunchedEffect(Unit) { info = load(entry) }
        FormSheet(tr("Song Info")) {
            Section { ValueRow(tr("Title"), entry.title); if (entry.artist.isNotEmpty()) ValueRow(tr("Artist"), entry.artist) }
            val now = info
            if (now == null) Column(Modifier.align(Alignment.CenterHorizontally).padding(20.dp)) { Spinner() }
            else {
                Section(tr("Release")) { ValueRow(tr("Album"), now.album ?: "—"); now.released?.let { ValueRow(tr("Released"), it) } }
                if (now.views != null || now.likes != null || now.comments != null) Section(tr("This upload")) { now.views?.let { ValueRow(tr("Views"), it) }; now.likes?.let { ValueRow(tr("Likes"), it) }; now.comments?.let { ValueRow(tr("Comments"), it) } }
                if (now.credits.isNotEmpty()) Section(tr("Credits")) { for ((role, names) in now.credits) RowBase(role, names) }
                if (now.failed) Text(tr("Some of this information could not be loaded."), Type.footnote, colors.secondary)
            }
        }
    }

    private suspend fun load(entry: QueueEntry): Info = coroutineScope {
        val id = entry.videoId?.takeIf { !entry.isLocal && it.matches(Regex("[A-Za-z0-9_-]{11}")) } ?: return@coroutineScope Info(entry.albumName, null, null, null, null, emptyList(), false)
        val album = async { entry.albumId?.let { runCatching { YouTube.page(it) }.getOrNull() } }
        val page = try { Http.getText("https://www.youtube.com/watch?v=$id", mapOf("User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36", "Cookie" to "SOCS=CAI")) } catch (e: CancellationException) { throw e } catch (_: Exception) { "" }
        val found = withContext(Dispatchers.Default) { runCatching { read(page, id) }.getOrNull() }
        val release = album.await()
        Info(release?.title?.ifEmpty { null } ?: entry.albumName, found?.released ?: release?.subtitle?.split('•', '·')?.map { it.trim() }?.firstOrNull { PageWords.isYear(it) }, found?.views, found?.likes, found?.comments, found?.credits.orEmpty(), found == null)
    }

    private fun read(html: String, id: String): Info? {
        val details = cut(html, "ytInitialPlayerResponse")?.optJSONObject("videoDetails")?.takeIf { it.optString("videoId") == id } ?: return null
        val data = cut(html, "ytInitialData")
        fun counted(text: String?) = text?.takeIf { it.any(Char::isDigit) }
        val likes = data?.let { all(it, "videoPrimaryInfoRenderer").firstOrNull() }?.let { first -> all(first, "likeButtonViewModel").firstNotNullOfOrNull { all(it, "buttonViewModel").firstOrNull()?.optString("title") } }
        val comments = data?.let { text(all(it, "commentsHeaderRenderer").firstOrNull()?.opt("countText")) ?: text(all(it, "commentsEntryPointHeaderRenderer").firstOrNull()?.opt("commentCount")) }
        val credits = data?.let { all(it, "videoDescriptionMusicSectionRenderer") }.orEmpty().flatMap { part -> listOf("infoRowRenderer", "metadataRowRenderer", "premiumMetadataRowRenderer").flatMap { all(part, it) } }.mapNotNull { row ->
            val role = text(row.opt("title"))?.ifEmpty { null } ?: return@mapNotNull null
            val names = listOf("defaultMetadata", "expandedMetadata", "contents", "content").mapNotNull { text(row.opt(it)) }.joinToString("").replace('\n', ' ').trim()
            if (names.isEmpty()) null else role to names
        }.distinctBy { (role, names) -> role.lowercase() to names.lowercase() }
        val released = Regex("(?im)^\\s*released on:\\s*(\\d{4}-\\d{2}-\\d{2})").find(details.optString("shortDescription"))?.groupValues?.get(1)
        return Info(null, released, details.optString("viewCount").toLongOrNull()?.let { NumberFormat.getInstance().format(it) }, counted(likes), counted(comments), credits, false)
    }
    private fun cut(html: String, name: String): JSONObject? {
        val at = Regex("(?:var\\s+)?$name\\s*=\\s*\\{").find(html)?.range?.last ?: return null
        return runCatching { org.json.JSONTokener(html.substring(at)).nextValue() as? JSONObject }.getOrNull()
    }
    private fun all(node: Any?, name: String, out: MutableList<JSONObject> = ArrayList()): List<JSONObject> {
        when (node) { is JSONObject -> for (key in node.keys()) { val value = node.opt(key); if (key == name && value is JSONObject) out += value; all(value, name, out) }; is JSONArray -> for (i in 0 until node.length()) all(node.opt(i), name, out) }
        return out
    }
    private fun text(node: Any?): String? = when (node) { is String -> node; is JSONObject -> node.optJSONArray("runs")?.let { runs -> (0 until runs.length()).joinToString("") { runs.getJSONObject(it).optString("text") } } ?: node.optString("simpleText").ifEmpty { node.optString("content") }.ifEmpty { null }; is JSONArray -> (0 until node.length()).mapNotNull { text(node.opt(it)) }.joinToString(", "); else -> null }
}
