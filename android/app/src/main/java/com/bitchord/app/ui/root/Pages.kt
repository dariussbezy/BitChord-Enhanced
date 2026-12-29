package com.bitchord.app.ui.root

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.bitchord.app.data.Auth
import com.bitchord.app.data.YouTube
import com.bitchord.app.player.Player
import com.bitchord.app.player.QueueEntry
import com.bitchord.app.ui.kit.Alerts
import com.bitchord.app.ui.kit.Cover
import com.bitchord.app.ui.kit.Detent
import com.bitchord.app.ui.kit.EmptyState
import com.bitchord.app.ui.kit.Field
import com.bitchord.app.ui.kit.LocalCloseSheet
import com.bitchord.app.ui.kit.RoundButton
import com.bitchord.app.ui.kit.SheetBar
import com.bitchord.app.ui.kit.Sheets
import com.bitchord.app.ui.kit.SkeletonRow
import com.bitchord.app.ui.kit.SymbolIcon
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Toast
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.colors
import com.bitchord.app.ui.kit.keyed
import com.bitchord.app.ui.kit.rounded
import com.bitchord.app.ui.kit.tap
import com.bitchord.app.ui.kit.tr
import com.bitchord.app.ui.pages.DetailView
import com.music.bitchord.data.model.UserPlaylist
import androidx.compose.foundation.background
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** The way to every page. */
object Pages {
    fun browse(id: String, title: String) { if (id.isNotEmpty()) Navigation.push { DetailView(id, title) } }

    /** An artist without a page of their own in the song is looked for by name. */
    fun artist(name: String, id: String?) {
        if (id != null && id.startsWith("UC")) return browse(id, name)
        Player.scope.launch {
            val found = try { YouTube.search(name, "artists").hits.filter { it.browseId?.startsWith("UC") == true }.let { all -> all.firstOrNull { it.title.equals(name, true) } ?: all.firstOrNull() } } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            if (found != null) browse(found.browseId!!, found.title) else Toast.failure(tr("Couldn't load %@", name))
        }
    }
}

object PlaylistSheets {
    /** Asks for a line of text. */
    fun ask(title: String, text: String, action: String, hint: String = tr("Title"), message: String? = null, act: (String) -> Unit) {
        var value by mutableStateOf(text)
        Alerts.show(title, message, Alerts.Button(tr("Cancel"), cancel = true), Alerts.Button(action) { if (value.isNotBlank()) act(value.trim()) }) {
            Field(value, { value = it }, hint, Modifier.fillMaxWidth().background(colors.fill, rounded(12.dp)).padding(14.dp, 12.dp))
        }
    }
    fun rename(id: String, title: String) = ask(tr("Rename Playlist"), title, tr("Save")) { name -> Player.scope.launch { YouTube.rename(id, name)?.let(Toast::failure) ?: Toast.show(tr("Renamed to %@", name)) } }
    fun create(ids: List<String> = emptyList(), done: () -> Unit = {}) = ask(tr("New Playlist"), "", tr("Create")) { name -> Player.scope.launch { YouTube.create(name, "PRIVATE", ids)?.let(Toast::failure) ?: run { Toast.show(tr("Created %@", name)); done() } } }

    fun pick(videoIds: List<String>, title: String) {
        if (!Auth.signedIn) { Auth.loginPresented = true; return }
        Sheets.show(Detent.Medium, Detent.Large) { Picker(videoIds, title) }
    }

    @Composable
    private fun Picker(ids: List<String>, title: String) {
        val close = LocalCloseSheet.current
        var lists by remember { mutableStateOf<List<UserPlaylist>?>(null) }
        var error by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(Unit) { try { lists = YouTube.playlists() } catch (e: CancellationException) { throw e } catch (e: Exception) { error = said(e) } }
        Column {
            SheetBar(tr("Add to Playlist"), trailing = { RoundButton("xmark", tr("Close"), close) })
            Text(title, Type.subheadline, colors.secondary, Modifier.padding(horizontal = 20.dp), lines = 1)
            LazyColumn(Modifier.weight(1f, false), contentPadding = PaddingValues(16.dp)) {
                item { Line({ PlaylistSheets.create(ids, close) }) { Box(Modifier.size(48.dp).background(colors.fill, rounded(8.dp)), contentAlignment = Alignment.Center) { SymbolIcon("plus", 20.dp, tint = colors.accent) }; Text(tr("New Playlist…"), Type.body, colors.accent) } }
                val all = lists
                if (error != null) item { EmptyState("music.note.list", tr("Couldn't load"), error!!) } else if (all == null) items(5) { SkeletonRow() }
                else items(all.keyed { it.playlistId }, key = { it.first }) { (_, list) ->
                    Line({ close(); Player.scope.launch { YouTube.add(list.playlistId, ids)?.let { Toast.failure(tr("Couldn't add it — %@", it)) } ?: Toast.show(tr("Added to %@", list.title)) } }) {
                        Cover(list.thumbnailUrl, 48.dp, radius = 8.dp)
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { Text(list.title, Type.body, lines = 1); if (list.subtitle.isNotEmpty()) Text(list.subtitle, Type.footnote, colors.secondary, lines = 1) }
                    }
                }
            }
        }
    }

    @Composable
    private fun Line(onTap: () -> Unit, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) = Row(Modifier.fillMaxWidth().tap(onTap = onTap).padding(vertical = 6.dp, horizontal = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically, content)
}

object SongSheets {
    fun info(entry: QueueEntry) = com.bitchord.app.ui.pages.SongInfo.show(entry)
    fun log(entry: QueueEntry) = com.bitchord.app.ui.pages.SongInfo.log(entry)
}
