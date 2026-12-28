/*
 * BitChord Enhanced: the settings the original does not have, in a store of
 * their own, so that what comes from upstream stays as it is there.
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option)
 * any later version.
 */

package com.music.bitchord.enhanced

import android.content.Context
import android.content.SharedPreferences
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.ui.haptics.HapticKind
import com.music.bitchord.ui.haptics.HapticsSettings
import com.music.bitchord.ui.player.FeaturePlace
import com.music.bitchord.ui.player.PlayerFeature
import com.music.bitchord.ui.player.PlayerLook
import com.music.bitchord.ui.player.PlayerPreset
import com.music.bitchord.ui.player.PlayerSwitch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class UpdateChannel { STABLE, BETA }

object EnhancedSettings {

    private const val STORE = "bitchord_enhanced"
    private const val PLACE = "place_"
    private const val SWITCH = "customize_"
    private const val HAPTIC = "haptic_"
    private const val HAPTIC_STRENGTH = "haptic_strength"
    private const val FADE_IN = "fade_in_seconds"
    private const val CHANNEL = "update_channel"
    private const val LANGUAGES = "music_languages"
    private const val HEADSET_TIMING = "headset_timing_"
    private const val CHOSEN = "look_chosen"

    /** Half a second eases a song in without holding it back. */
    const val USUAL_FADE_IN = 0.5f
    const val LONGEST_FADE_IN = 3f

    private var prefs: SharedPreferences? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _look = MutableStateFlow(PlayerLook())
    val look: StateFlow<PlayerLook> = _look

    val automixFreeJoins = MutableStateFlow(true)
    val automixMaySpeedUp = MutableStateFlow(false)

    /** How long a song takes to come up when it is started or gone on with; 0 for at once. */
    val fadeInSeconds = MutableStateFlow(USUAL_FADE_IN)
    val hapticStrength = MutableStateFlow(1f)
    val hapticKinds = MutableStateFlow(HapticKind.usual)
    val updateChannel = MutableStateFlow(UpdateChannel.STABLE)

    /** Two-letter codes, the first counting most; null until the listener has chosen. */
    val musicLanguages = MutableStateFlow<List<String>?>(null)

    /** After [AppSettings.init]: a few places are its own switches. */
    fun init(context: Context) {
        val store = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)
        prefs = store
        // The way it comes, once. What the listener makes of it later stays.
        if (!store.getBoolean(CHOSEN, false)) {
            store.edit().putBoolean(CHOSEN, true).apply()
            carryOut(PlayerLook())
        }
        read(store)
        followOriginals()
    }

    private fun read(store: SharedPreferences) {
        _look.value = PlayerLook(
            places = PlayerFeature.entries.associateWith { feature ->
                store.getString(PLACE + feature.name, null)
                    ?.let { stored -> FeaturePlace.entries.firstOrNull { it.name == stored } }
                    ?.takeIf { it in feature.places } ?: feature.clean
            } + originals(),
            switches = PlayerSwitch.entries.associateWith { store.getBoolean(SWITCH + it.name, it.clean) },
        )
        fadeInSeconds.value = store.getFloat(FADE_IN, USUAL_FADE_IN).coerceIn(0f, LONGEST_FADE_IN)
        hapticStrength.value = store.getFloat(HAPTIC_STRENGTH, 1f).coerceIn(HapticsSettings.WEAKEST, HapticsSettings.STRONGEST)
        hapticKinds.value = HapticKind.entries.filter { store.getBoolean(HAPTIC + it.name, it in HapticKind.usual) }.toSet()
        updateChannel.value = UpdateChannel.entries.firstOrNull { it.name == store.getString(CHANNEL, null) } ?: UpdateChannel.STABLE
        musicLanguages.value = store.getString(LANGUAGES, null)?.split(',')?.filter { it.isNotBlank() }
        applied()
    }

    /** The places that are the original's own switches, read from there. */
    private fun originals(): Map<PlayerFeature, FeaturePlace> {
        fun shown(on: Boolean) = if (on) FeaturePlace.PLAYER else FeaturePlace.OFF
        val party = if (AppSettings.showListenTogetherButton.value) FeaturePlace.PLAYER else null
        return buildMap {
            put(PlayerFeature.BEST_PART, shown(AppSettings.showBestPart.value))
            put(PlayerFeature.PLAYING_FROM, shown(!AppSettings.hideSongStatus.value))
            put(PlayerFeature.LYRIC_STRIP, shown(!AppSettings.hideLyricsPreview.value))
            party?.let { put(PlayerFeature.LISTEN_TOGETHER, it) }
        }
    }

    /** Appearance has the same switches: both pages say the same, whichever is used. */
    private fun followOriginals() {
        val flows = listOf(AppSettings.showBestPart, AppSettings.hideSongStatus, AppSettings.hideLyricsPreview, AppSettings.showListenTogetherButton)
        for (flow in flows) {
            scope.launch {
                flow.drop(1).collect {
                    _look.update { look ->
                        var next = look.copy(places = look.places + originals())
                        if (!AppSettings.showListenTogetherButton.value && next.onPlayer(PlayerFeature.LISTEN_TOGETHER)) {
                            next = next.put(PlayerFeature.LISTEN_TOGETHER, FeaturePlace.OFF)
                        }
                        next
                    }
                }
            }
        }
    }

    private fun carryOut(look: PlayerLook) {
        AppSettings.setShowBestPart(look.onPlayer(PlayerFeature.BEST_PART))
        AppSettings.setHideSongStatus(!look.onPlayer(PlayerFeature.PLAYING_FROM))
        AppSettings.setHideLyricsPreview(!look.onPlayer(PlayerFeature.LYRIC_STRIP))
        AppSettings.setShowListenTogetherButton(look.onPlayer(PlayerFeature.LISTEN_TOGETHER))
    }

    private fun applied() {
        automixFreeJoins.value = look.value.on(PlayerSwitch.FREE_JOINS)
        automixMaySpeedUp.value = look.value.on(PlayerSwitch.SPEEDS_UP)
        HapticsSettings.strength = hapticStrength.value
        HapticsSettings.kinds = hapticKinds.value
    }

    private fun use(look: PlayerLook) {
        _look.value = look
        prefs?.edit()?.apply {
            for (feature in PlayerFeature.entries) putString(PLACE + feature.name, look.place(feature).name)
            for (item in PlayerSwitch.entries) putBoolean(SWITCH + item.name, look.on(item))
        }?.apply()
        carryOut(look)
        applied()
    }

    fun put(feature: PlayerFeature, place: FeaturePlace) = use(look.value.put(feature, place))
    fun set(item: PlayerSwitch, on: Boolean) = use(look.value.set(item, on))
    fun apply(preset: PlayerPreset) = use(look.value.with(preset))

    fun setFadeInSeconds(value: Float) {
        fadeInSeconds.value = value.coerceIn(0f, LONGEST_FADE_IN)
        prefs?.edit()?.putFloat(FADE_IN, fadeInSeconds.value)?.apply()
    }

    fun setHapticStrength(value: Float) {
        hapticStrength.value = value.coerceIn(HapticsSettings.WEAKEST, HapticsSettings.STRONGEST)
        prefs?.edit()?.putFloat(HAPTIC_STRENGTH, hapticStrength.value)?.apply()
        applied()
    }

    fun setHaptic(kind: HapticKind, on: Boolean) {
        hapticKinds.value = if (on) hapticKinds.value + kind else hapticKinds.value - kind
        prefs?.edit()?.putBoolean(HAPTIC + kind.name, on)?.apply()
        applied()
    }

    fun setUpdateChannel(value: UpdateChannel) {
        updateChannel.value = value
        prefs?.edit()?.putString(CHANNEL, value.name)?.apply()
    }

    fun setMusicLanguages(value: List<String>) {
        musicLanguages.value = value
        prefs?.edit()?.putString(LANGUAGES, value.joinToString(","))?.apply()
    }

    // ---- Backups ---------------------------------------------------------------

    /** What these are called in a backup, beside the original's own. */
    private const val EXPORTED = "enhanced:"

    fun owns(key: String) = key.startsWith(EXPORTED)

    /** Without the headphones: their names are nobody else's business. */
    fun exported(): Map<String, Any?> = prefs?.all.orEmpty()
        .filterKeys { !it.startsWith(HEADSET_TIMING) }
        .mapKeys { EXPORTED + it.key }

    /** After the original's settings are back. A backup from it leaves these as they are. */
    fun restore(values: Map<String, Any?>) {
        val store = prefs ?: return
        val own = values.filterKeys(::owns).mapKeys { it.key.removePrefix(EXPORTED) }
        if (own.isNotEmpty()) {
            store.edit().apply {
                for ((key, value) in own) {
                    when (value) {
                        is Boolean -> putBoolean(key, value)
                        is Int -> putInt(key, value)
                        is Float -> putFloat(key, value)
                        is Number -> putFloat(key, value.toFloat())
                        is String -> putString(key, value)
                    }
                }
            }.apply()
        }
        read(store)
    }

    /** Lyrics Timing is kept for each pair of headphones: what one needs, another does not. */
    fun timingFor(headset: String): Int? = prefs?.let { store ->
        val key = HEADSET_TIMING + headset
        if (store.contains(key)) store.getInt(key, 0) else null
    }

    fun setTimingFor(headset: String, offsetMs: Int) {
        prefs?.edit()?.putInt(HEADSET_TIMING + headset, offsetMs)?.apply()
    }
}
