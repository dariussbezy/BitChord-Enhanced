package com.music.bitchord.data.innertube

import com.music.bitchord.data.files.AppFolders
import com.music.bitchord.data.files.keepNewest
import com.music.bitchord.data.files.replaceText
import java.io.File

/** One file per preprocessed player; a missing file only means the next solve makes it again. */
internal actual object PreprocessedPlayerStore {
    private const val MAX_ENTRIES = 3
    private const val MAX_BYTES = 16L * 1024 * 1024

    /** The library's key is a hex SHA-1; anything else is never a file name. */
    private val KEY = Regex("^[0-9a-f]{40}$")

    private val directory get() = File(AppFolders.caches, "cipher-preprocessed").apply { mkdirs() }

    private fun entry(key: String): File? = if (KEY.matches(key)) File(directory, "$key.js") else null

    actual fun read(key: String): String? {
        val file = entry(key)?.takeIf { it.isFile } ?: return null
        if (file.length() !in 1..MAX_BYTES) {
            file.delete()
            return null
        }
        return runCatching { file.readText() }.getOrNull()
    }

    actual fun write(key: String, value: String?) {
        val file = entry(key) ?: return
        if (value == null) {
            file.delete()
            return
        }
        file.replaceText(value)
        directory.keepNewest(MAX_ENTRIES)
    }
}
