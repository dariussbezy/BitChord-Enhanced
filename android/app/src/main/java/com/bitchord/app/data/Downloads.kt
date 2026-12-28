package com.bitchord.app.data

import com.bitchord.app.player.QueueEntry
import com.bitchord.app.player.ResolvedSource

/** Songs kept for good. */
object Downloads {
    suspend fun playable(entry: QueueEntry, onlyOriginal: Boolean): ResolvedSource? = null
}
