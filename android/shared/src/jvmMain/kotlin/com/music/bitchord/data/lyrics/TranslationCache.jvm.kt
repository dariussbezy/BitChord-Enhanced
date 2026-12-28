package com.music.bitchord.data.lyrics

import com.music.bitchord.data.files.AppFolders
import com.music.bitchord.data.files.keepNewest
import com.music.bitchord.data.files.replaceText
import java.io.File

/** The translation cache on disk: one file per translation, where the system may reclaim it. */
private const val MAX_ENTRIES = 200

private val directory get() = File(AppFolders.caches, "lyrics-translation").apply { mkdirs() }

private fun entry(key: String) = File(directory, "${key.stableHash()}.json")

internal actual fun read(key: String): String? =
    entry(key).takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }

internal actual fun write(key: String, document: String) {
    entry(key).replaceText(document)
    directory.keepNewest(MAX_ENTRIES)
}

internal actual fun removeAll() {
    directory.listFiles()?.forEach { it.delete() }
}

/** FNV-1a: the same name for the same key at every launch, and safe in a file name. */
internal fun String.stableHash(): String {
    var hash = -0x340d631b7bdddcdbL
    for (ch in this) {
        hash = hash xor ch.code.toLong()
        hash *= 0x100000001b3L
    }
    return hash.toULong().toString(16).padStart(16, '0')
}
