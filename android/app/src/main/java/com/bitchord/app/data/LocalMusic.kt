package com.bitchord.app.data

import android.Manifest
import android.content.ContentUris
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.bitchord.app.App
import com.bitchord.app.player.QueueEntry
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The music files already on the phone, as the system has them listed. */
object LocalMusic {
    class Track(val entry: QueueEntry, val albumArtist: String, val added: Long, val number: Int)
    var tracks by mutableStateOf<List<Track>>(emptyList()); private set
    var scanned by mutableStateOf(false); private set

    val permission: String get() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
    val allowed: Boolean get() = App.instance.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    suspend fun scan() {
        if (!allowed) { scanned = false; tracks = emptyList(); return }
        tracks = withContext(Dispatchers.IO) { runCatching { read() }.getOrDefault(emptyList()) }
        scanned = true
    }

    @Suppress("DEPRECATION")
    private fun read(): List<Track> {
        val a = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val columns = arrayOf(MediaStore.Audio.Media.DATA, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.ALBUM_ID, MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.DATE_ADDED, MediaStore.Audio.Media.TRACK)
        val own = App.instance.filesDir.path
        val out = ArrayList<Track>()
        App.instance.contentResolver.query(a, columns, "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} > 20000", null, "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE")?.use { rows ->
            while (rows.moveToNext()) {
                val path = rows.getString(0) ?: continue
                if (path.startsWith(own) || !File(path).canRead()) continue
                val seconds = rows.getLong(5) / 1000; val artist = rows.getString(2).orEmpty().takeIf { it != "<unknown>" }.orEmpty(); val album = rows.getString(3)?.takeIf { it != "<unknown>" }
                out += Track(QueueEntry(path, rows.getString(1) ?: File(path).nameWithoutExtension, artist, path, ContentUris.withAppendedId(Uri.parse("content://media/external/audio/albumart"), rows.getLong(4)).toString(), "%d:%02d".format(seconds / 60, seconds % 60), album, isLocal = true), artist, rows.getLong(6), rows.getInt(7))
            }
        }
        return out
    }
}
