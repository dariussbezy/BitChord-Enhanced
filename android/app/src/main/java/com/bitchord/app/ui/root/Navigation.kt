package com.bitchord.app.ui.root

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Where the listener is. */
object Navigation {
    var player by mutableStateOf(false)
    fun openPlayer() { player = true }
}
