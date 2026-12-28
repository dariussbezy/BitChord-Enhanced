/*
 * BitChord Enhanced: the button that has missing lyrics written, and the page
 * in Settings where they are kept and corrected.
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option)
 * any later version.
 */

package com.music.bitchord.enhanced.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.R
import com.music.bitchord.enhanced.LyricWriting
import com.music.bitchord.enhanced.NativeCore
import com.music.bitchord.enhanced.WriterModels
import com.music.bitchord.enhanced.WrittenLyrics
import com.music.bitchord.ui.icons.SfIcons
import com.music.bitchord.ui.screens.DestructiveRow
import com.music.bitchord.ui.screens.RowDivider
import com.music.bitchord.ui.screens.SettingsGroup
import com.music.bitchord.ui.screens.SettingsPageTitle
import com.music.bitchord.ui.screens.SettingsRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun megabytes(bytes: Long) = (bytes / 1_000_000).toInt()

/** Under "no lyrics" in the player. */
@Composable
fun LyricWritingOffer(trackKey: String, positionMs: () -> Long) {
    val playing by LyricWriting.playing.collectAsStateWithLifecycle()
    val now by LyricWriting.now.collectAsStateWithLifecycle()
    val models by WriterModels.state.collectAsStateWithLifecycle()
    val changes by WriterModels.changes.collectAsStateWithLifecycle()
    val song = playing?.takeIf { it.song.videoId == trackKey && it.durationMs > 5_000 } ?: return
    if (!NativeCore.available) return
    val ready = remember(changes) { LyricWriting.size != null }
    // The tap that began the download meant the song.
    var wanted by remember(trackKey) { mutableStateOf(false) }

    fun write() = LyricWriting.write(song.song, song.durationMs / 1000.0, positionMs() / 1000.0)
    LaunchedEffect(ready, wanted) {
        if (ready && wanted) {
            wanted = false
            write()
        }
    }

    val state = now.state.takeIf { now.songId == trackKey } ?: LyricWriting.State.Idle
    val downloading = models as? WriterModels.State.Downloading
    val status = when {
        downloading != null -> stringResource(R.string.writer_downloading, (downloading.fraction * 100).toInt())
        state is LyricWriting.State.Waiting -> stringResource(R.string.writer_waiting)
        state is LyricWriting.State.Writing -> stringResource(R.string.writer_writing, (state.progress * 100).toInt())
        state is LyricWriting.State.NothingSung -> stringResource(R.string.writer_nothing)
        state is LyricWriting.State.Failed || models is WriterModels.State.Failed -> stringResource(R.string.writer_failed)
        else -> null
    }
    val busy = downloading != null || state is LyricWriting.State.Waiting || state is LyricWriting.State.Writing

    Column(Modifier.padding(top = 18.dp, start = 24.dp, end = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (status != null) {
            Text(status, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.6f), textAlign = TextAlign.Center)
        }
        if (!busy && state !is LyricWriting.State.NothingSung) {
            if (status != null) Spacer(Modifier.height(12.dp))
            Text(
                stringResource(R.string.write_lyrics),
                style = MaterialTheme.typography.titleSmall,
                color = Color.White,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.16f))
                    .clickable {
                        if (ready) {
                            write()
                        } else {
                            wanted = true
                            WriterModels.download(WriterModels.Size.SMALL)
                        }
                    }
                    .padding(horizontal = 20.dp, vertical = 11.dp),
            )
            Spacer(Modifier.height(10.dp))
            Text(
                listOfNotNull(
                    stringResource(R.string.write_lyrics_detail),
                    if (ready) null else stringResource(R.string.write_lyrics_download, megabytes(WriterModels.Size.SMALL.bytes)),
                ).joinToString(" "),
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.5f),
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Settings: the sizes, and every lyric written here. */
@Composable
fun WrittenLyricsScreen(contentPadding: PaddingValues) {
    val changes by WrittenLyrics.changes.collectAsStateWithLifecycle()
    val songs by produceState<List<WrittenLyrics.Written>?>(null, changes) { value = withContext(Dispatchers.IO) { WrittenLyrics.all() } }
    var open by remember { mutableStateOf<String?>(null) }

    open?.let { id ->
        androidx.activity.compose.BackHandler { open = null }
        Corrections(id, contentPadding) { open = null }
        return
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(contentPadding)) {
        SettingsPageTitle(stringResource(R.string.writer_title))
        SettingsGroup(topSpacing = 0.dp, footer = stringResource(R.string.writer_footer)) {
            WriterModels.Size.entries.forEachIndexed { index, size ->
                if (index > 0) RowDivider()
                SizeRow(size)
            }
        }
        val written = songs.orEmpty()
        SettingsGroup(
            header = stringResource(R.string.writer_songs),
            footer = if (songs != null && written.isEmpty()) stringResource(R.string.writer_none) else null,
        ) {
            written.forEachIndexed { index, song ->
                if (index > 0) RowDivider()
                SettingsRow(icon = SfIcons.MusicNote, title = song.title, subtitle = song.artist, onClick = { open = song.id })
            }
        }
        Spacer(Modifier.height(32.dp))
    }
}

@Composable
private fun SizeRow(size: WriterModels.Size) {
    val state by WriterModels.state.collectAsStateWithLifecycle()
    val changes by WriterModels.changes.collectAsStateWithLifecycle()
    val ready = remember(changes) { WriterModels.isReady(size) }
    val downloading = (state as? WriterModels.State.Downloading)?.takeIf { it.size == size }
    val title = stringResource(if (size == WriterModels.Size.SMALL) R.string.writer_small else R.string.writer_large)
    SettingsRow(
        icon = if (ready) SfIcons.Downloaded else SfIcons.Download,
        title = title,
        subtitle = when {
            downloading != null -> stringResource(R.string.writer_downloading, (downloading.fraction * 100).toInt())
            (state as? WriterModels.State.Failed)?.size == size -> stringResource(R.string.writer_failed)
            else -> stringResource(R.string.megabytes, megabytes(size.bytes))
        },
        onClick = {
            when {
                downloading != null -> WriterModels.cancel()
                ready -> WriterModels.delete(size)
                else -> WriterModels.download(size)
            }
        },
        trailing = {
            Text(
                stringResource(if (downloading != null) R.string.cancel else if (ready) R.string.delete else R.string.download),
                color = if (ready) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.bodyLarge,
            )
        },
    )
}

/** The lines of one song, each a field of its own. An emptied line is left out. Kept on the way out. */
@Composable
private fun Corrections(id: String, contentPadding: PaddingValues, onClose: () -> Unit) {
    val song by produceState<WrittenLyrics.Written?>(null, id) { value = withContext(Dispatchers.IO) { WrittenLyrics.of(id) } }
    val now = song ?: return
    val texts = remember(now) { mutableStateListOf(*now.lines.map { it.text }.toTypedArray()) }
    var deleted by remember { mutableStateOf(false) }
    DisposableEffect(now) {
        onDispose {
            val lines = now.lines.zip(texts) { line, text -> line.copy(text = text.trim()) }.filter { it.text.isNotEmpty() }
            if (!deleted && lines != now.lines) {
                if (lines.isEmpty()) WrittenLyrics.remove(id) else WrittenLyrics.keep(now.copy(lines = lines))
            }
        }
    }
    LazyColumn(Modifier.fillMaxWidth().imePadding(), contentPadding = contentPadding) {
        item { SettingsPageTitle(now.title) }
        itemsIndexed(now.lines) { index, line ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 9.dp)) {
                Text(
                    "%d:%02d".format(line.start / 60_000, line.start / 1000 % 60),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(44.dp).padding(top = 3.dp),
                )
                BasicTextField(
                    value = texts[index],
                    onValueChange = { texts[index] = it },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onBackground),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.weight(1f),
                )
            }
        }
        item {
            SettingsGroup {
                DestructiveRow(stringResource(R.string.writer_delete_song)) {
                    deleted = true
                    WrittenLyrics.remove(id)
                    onClose()
                }
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}
