/*
 * BitChord Enhanced: what the listener made of the player. Everything it can do
 * besides playing has a place of their choosing: on the player, in the menu, or
 * nowhere. Clean, the way it comes, has nothing on it but what is needed.
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option)
 * any later version.
 */

package com.music.bitchord.ui.player

import androidx.compose.runtime.Immutable

enum class FeaturePlace { PLAYER, MENU, OFF }

private val PLAYER_ONLY = listOf(FeaturePlace.PLAYER, FeaturePlace.OFF)
private val MENU_ONLY = listOf(FeaturePlace.MENU, FeaturePlace.OFF)

/** In the order they are shown in. */
enum class PlayerFeature(
    val group: Group,
    val places: List<FeaturePlace>,
    /** Its place until the listener says otherwise. */
    val clean: FeaturePlace,
    /** Its place in the original BitChord. */
    val original: FeaturePlace,
) {
    TRANSLATE(Group.LYRICS, PLAYER_ONLY, FeaturePlace.OFF, FeaturePlace.PLAYER),
    ROMANIZE(Group.LYRICS, PLAYER_ONLY, FeaturePlace.OFF, FeaturePlace.PLAYER),
    LYRIC_STRIP(Group.LYRICS, PLAYER_ONLY, FeaturePlace.OFF, FeaturePlace.PLAYER),
    LYRICS_OFFSET(Group.LYRICS, MENU_ONLY, FeaturePlace.MENU, FeaturePlace.MENU),

    AUDIO_OUTPUT(Group.SOUND, FeaturePlace.entries, FeaturePlace.MENU, FeaturePlace.PLAYER),
    OUTPUT_NAME(Group.SOUND, PLAYER_ONLY, FeaturePlace.OFF, FeaturePlace.PLAYER),
    QUALITY(Group.SOUND, PLAYER_ONLY, FeaturePlace.OFF, FeaturePlace.PLAYER),
    CHANGE_QUALITY(Group.SOUND, MENU_ONLY, FeaturePlace.MENU, FeaturePlace.MENU),
    AUTOMIX_OVERVIEW(Group.SOUND, MENU_ONLY, FeaturePlace.OFF, FeaturePlace.MENU),

    PLAYING_FROM(Group.MORE, PLAYER_ONLY, FeaturePlace.OFF, FeaturePlace.PLAYER),
    BEST_PART(Group.MORE, PLAYER_ONLY, FeaturePlace.OFF, FeaturePlace.PLAYER),
    LISTEN_TOGETHER(Group.MORE, FeaturePlace.entries, FeaturePlace.OFF, FeaturePlace.OFF),
    SLEEP_TIMER(Group.MORE, MENU_ONLY, FeaturePlace.MENU, FeaturePlace.MENU),

    RATING(Group.SONG, MENU_ONLY, FeaturePlace.MENU, FeaturePlace.MENU),
    MUSIC_VIDEO(Group.SONG, MENU_ONLY, FeaturePlace.OFF, FeaturePlace.MENU),
    ADD_TO_PLAYLIST(Group.SONG, MENU_ONLY, FeaturePlace.MENU, FeaturePlace.MENU),
    RADIO(Group.SONG, MENU_ONLY, FeaturePlace.OFF, FeaturePlace.MENU),
    PLAY_NEXT(Group.SONG, MENU_ONLY, FeaturePlace.MENU, FeaturePlace.MENU),
    ADD_TO_QUEUE(Group.SONG, MENU_ONLY, FeaturePlace.MENU, FeaturePlace.MENU),
    DOWNLOAD(Group.SONG, MENU_ONLY, FeaturePlace.MENU, FeaturePlace.MENU),
    REMOVE_FROM_CACHE(Group.SONG, MENU_ONLY, FeaturePlace.OFF, FeaturePlace.MENU),
    OPEN_ALBUM(Group.SONG, MENU_ONLY, FeaturePlace.MENU, FeaturePlace.MENU),
    OPEN_ARTIST(Group.SONG, MENU_ONLY, FeaturePlace.MENU, FeaturePlace.MENU),
    SONG_INFO(Group.SONG, MENU_ONLY, FeaturePlace.OFF, FeaturePlace.MENU),
    TRACK_LOG(Group.SONG, MENU_ONLY, FeaturePlace.OFF, FeaturePlace.MENU),
    ;

    /** What the settings page keeps together. */
    enum class Group { LYRICS, SOUND, MORE, SONG }
}

/** The changes made to the original that are not a button, and the listener's own. */
enum class PlayerSwitch(val clean: Boolean, val original: Boolean) {
    /** Automix leaves and enters songs wherever they fit best, not only at their ends. */
    FREE_JOINS(true, true),

    /** Automix may play the next song a little faster to meet the beat. */
    SPEEDS_UP(false, true),

    /** Neither of these is a preset's to set. */
    KEEP_CONTROLS(false, false),
    EXPLORE_TAB(true, true),
    RADIO_TAB(true, true),
    ;

    val ofPresets: Boolean get() = this == FREE_JOINS || this == SPEEDS_UP
}

enum class PlayerPreset { CLEAN, EVERYTHING_IN_MENU, ORIGINAL }

@Immutable
data class PlayerLook(
    val places: Map<PlayerFeature, FeaturePlace> = PlayerFeature.entries.associateWith { it.clean },
    val switches: Map<PlayerSwitch, Boolean> = PlayerSwitch.entries.associateWith { it.clean },
) {
    fun place(feature: PlayerFeature): FeaturePlace = places[feature]?.takeIf { it in feature.places } ?: feature.clean
    fun on(item: PlayerSwitch): Boolean = switches[item] ?: item.clean
    fun onPlayer(feature: PlayerFeature) = place(feature) == FeaturePlace.PLAYER
    fun inMenu(feature: PlayerFeature) = place(feature) == FeaturePlace.MENU

    fun put(feature: PlayerFeature, place: FeaturePlace) = copy(places = places + (feature to place))
    fun set(item: PlayerSwitch, on: Boolean) = copy(switches = switches + (item to on))

    fun with(preset: PlayerPreset) = PlayerLook(
        places = PlayerFeature.entries.associateWith { it.inPreset(preset) },
        switches = PlayerSwitch.entries.associateWith { item ->
            when {
                !item.ofPresets -> on(item)
                preset == PlayerPreset.ORIGINAL -> item.original
                else -> item.clean
            }
        },
    )

    /** The preset everything is set to, if it is one. */
    val preset: PlayerPreset?
        get() = PlayerPreset.entries.firstOrNull { preset ->
            val whole = with(preset)
            PlayerFeature.entries.all { place(it) == whole.place(it) } && PlayerSwitch.entries.all { on(it) == whole.on(it) }
        }

    private fun PlayerFeature.inPreset(preset: PlayerPreset) = when (preset) {
        PlayerPreset.CLEAN -> clean
        PlayerPreset.EVERYTHING_IN_MENU -> if (FeaturePlace.MENU in places) FeaturePlace.MENU else FeaturePlace.OFF
        PlayerPreset.ORIGINAL -> original
    }
}
