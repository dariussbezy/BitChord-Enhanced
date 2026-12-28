package com.music.bitchord.data.files

import java.io.File

/** Where this installation keeps its files. The app sets both before anything else runs. */
object AppFolders {
    @Volatile var caches: File = File(System.getProperty("java.io.tmpdir") ?: ".")
    /** Songs on their way in; the system may empty it. */
    @Volatile var temporary: File = File(System.getProperty("java.io.tmpdir") ?: ".")
}

/** Writes whole or not at all: beside the file first, then over it. */
internal fun File.replaceText(text: String): Boolean = runCatching {
    parentFile?.mkdirs()
    val beside = File(parentFile, "$name.part")
    beside.writeText(text)
    beside.renameTo(this) || run { delete(); beside.renameTo(this) }
}.getOrDefault(false)

/** Keeps the [count] files written last. */
internal fun File.keepNewest(count: Int) {
    val files = listFiles() ?: return
    if (files.size > count) files.sortedBy { it.lastModified() }.take(files.size - count).forEach { it.delete() }
}
