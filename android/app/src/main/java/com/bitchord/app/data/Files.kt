package com.bitchord.app.data

import com.bitchord.app.App
import java.io.File
import java.util.concurrent.Executors
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

/** Small documents the app keeps: read whole, written whole, one after the other. */
object Files {
    val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = false }
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "files").apply { priority = Thread.MIN_PRIORITY } }

    fun file(name: String) = File(App.instance.filesDir, name)

    fun <T> read(name: String, kind: KSerializer<T>): T? = read(file(name), kind)
    fun <T> read(file: File, kind: KSerializer<T>): T? =
        if (!file.exists()) null else runCatching { json.decodeFromString(kind, file.readText()) }.getOrNull()

    fun <T> write(name: String, kind: KSerializer<T>, value: T) = write(file(name), kind, value)
    fun <T> write(file: File, kind: KSerializer<T>, value: T) {
        writer.execute {
            runCatching {
                file.parentFile?.mkdirs()
                val beside = File(file.path + ".part")
                beside.writeText(json.encodeToString(kind, value))
                if (!beside.renameTo(file)) { file.delete(); beside.renameTo(file) }
            }
        }
    }
}
