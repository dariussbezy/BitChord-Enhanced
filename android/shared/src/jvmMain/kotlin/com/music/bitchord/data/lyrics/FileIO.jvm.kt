package com.music.bitchord.data.lyrics

import com.music.bitchord.data.files.replaceText
import java.io.File

internal actual fun readFileHead(path: String, maxBytes: Int): ByteArray? {
    val file = File(path)
    if (!file.isFile) return null
    return runCatching {
        file.inputStream().use { input ->
            val bytes = ByteArray(maxBytes)
            var size = 0
            while (size < maxBytes) {
                val read = input.read(bytes, size, maxBytes - size)
                if (read < 0) break
                size += read
            }
            if (size == maxBytes) bytes else bytes.copyOf(size)
        }
    }.getOrNull()
}

internal actual fun writeUtf8File(path: String, text: String): Boolean = File(path).replaceText(text)
