/*
 * BitChord Enhanced: Lyrics Timing is remembered for each pair of Bluetooth
 * headphones. How late one of them plays says nothing about the next.
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option)
 * any later version.
 */

package com.music.bitchord.enhanced

import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.playback.AudioOutputStatus
import com.music.bitchord.playback.AudioRouting
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

object HeadsetTiming {

    /** Everything that is not Bluetooth: the phone, a cable, a DAC. */
    private const val PHONE = "phone"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var listeningOn = PHONE

    /** The change made here and not by the listener, still to come back round. */
    private var given: Int? = null

    fun start() {
        scope.launch {
            AudioOutputStatus.current
                .map { if (it.routeKind == AudioRouting.Kind.BLUETOOTH) it.deviceName else PHONE }
                .distinctUntilChanged()
                .collect(::move)
        }
        scope.launch {
            AppSettings.lyricsOffsetMs.drop(1).collect { if (it != given) EnhancedSettings.setTimingFor(listeningOn, it) else given = null }
        }
    }

    private fun move(output: String) {
        if (output == listeningOn) return
        if (EnhancedSettings.timingFor(PHONE) == null) EnhancedSettings.setTimingFor(PHONE, AppSettings.lyricsOffsetMs.value)
        listeningOn = output
        // One never heard before starts like the phone.
        val timing = EnhancedSettings.timingFor(output) ?: EnhancedSettings.timingFor(PHONE) ?: 0
        given = timing.takeIf { it != AppSettings.lyricsOffsetMs.value }
        AppSettings.setLyricsOffsetMs(timing)
    }
}
