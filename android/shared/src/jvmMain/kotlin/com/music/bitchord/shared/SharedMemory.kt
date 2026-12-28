package com.music.bitchord.shared

/** The iPhone tends its Kotlin heap by hand. Android's runtime does that itself. */
object SharedMemory {
    fun start() = Unit
    fun trim() = Unit
    fun liveBytes(): Long = Runtime.getRuntime().run { totalMemory() - freeMemory() }
}
