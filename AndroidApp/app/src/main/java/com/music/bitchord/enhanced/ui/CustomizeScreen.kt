/*
 * BitChord Enhanced: Settings, Customize. Everything the player can do has a
 * place of the listener's choosing, and every change to the original a switch.
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option)
 * any later version.
 */

package com.music.bitchord.enhanced.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.R
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.enhanced.EnhancedSettings
import com.music.bitchord.ui.components.IosSwitch
import com.music.bitchord.ui.icons.SfIcons
import com.music.bitchord.ui.player.FeaturePlace
import com.music.bitchord.ui.player.PlayerFeature
import com.music.bitchord.ui.player.PlayerPreset
import com.music.bitchord.ui.player.PlayerSwitch
import com.music.bitchord.ui.screens.RowDivider
import com.music.bitchord.ui.screens.SegmentedControl
import com.music.bitchord.ui.screens.SettingsGroup
import com.music.bitchord.ui.screens.SettingsPageTitle
import com.music.bitchord.ui.screens.SettingsRow

@Composable
fun CustomizeScreen(contentPadding: PaddingValues) {
    val look by EnhancedSettings.look.collectAsStateWithLifecycle()
    val automix by AppSettings.smartFadeEnabled.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(contentPadding)) {
        SettingsPageTitle(stringResource(R.string.customize))

        SettingsGroup(topSpacing = 0.dp, footer = stringResource(R.string.customize_start_from_footer)) {
            val chosen = look.preset
            PlayerPreset.entries.forEachIndexed { index, preset ->
                if (index > 0) RowDivider()
                SettingsRow(
                    icon = preset.icon,
                    title = stringResource(preset.title),
                    subtitle = stringResource(preset.detail),
                    onClick = { EnhancedSettings.apply(preset) },
                    trailing = {
                        if (chosen == preset) {
                            Icon(SfIcons.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        }
                    },
                )
            }
        }

        for (group in PlayerFeature.Group.entries) {
            SettingsGroup(header = stringResource(group.title)) {
                PlayerFeature.entries.filter { it.group == group }.forEachIndexed { index, feature ->
                    if (index > 0) TextDivider()
                    PlaceRow(feature, look.place(feature))
                }
            }
        }

        SettingsGroup(header = stringResource(R.string.customize_tabs)) {
            SwitchRow(PlayerSwitch.EXPLORE_TAB, look.on(PlayerSwitch.EXPLORE_TAB), stringResource(R.string.explore), null)
            TextDivider()
            SwitchRow(PlayerSwitch.RADIO_TAB, look.on(PlayerSwitch.RADIO_TAB), stringResource(R.string.radio), null)
        }

        SettingsGroup(header = stringResource(R.string.customize_behavior)) {
            SwitchRow(
                PlayerSwitch.KEEP_CONTROLS,
                look.on(PlayerSwitch.KEEP_CONTROLS),
                stringResource(R.string.keep_controls),
                stringResource(R.string.keep_controls_detail),
            )
            if (automix) {
                TextDivider()
                SwitchRow(
                    PlayerSwitch.FREE_JOINS,
                    look.on(PlayerSwitch.FREE_JOINS),
                    stringResource(R.string.free_joins),
                    stringResource(R.string.free_joins_detail),
                )
                TextDivider()
                SwitchRow(
                    PlayerSwitch.SPEEDS_UP,
                    look.on(PlayerSwitch.SPEEDS_UP),
                    stringResource(R.string.speeds_up),
                    stringResource(R.string.speeds_up_detail),
                )
            }
        }
        Spacer(Modifier.height(32.dp))
    }
}

/** [RowDivider] for rows without an icon. */
@Composable
private fun TextDivider() =
    HorizontalDivider(Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline)

/** A feature and its place: on the player, in the menu, or nowhere. */
@Composable
private fun PlaceRow(feature: PlayerFeature, place: FeaturePlace) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(feature.title),
                style = MaterialTheme.typography.bodyLarge,
                color = if (place == FeaturePlace.OFF) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onBackground,
            )
            feature.detail?.let {
                Text(stringResource(it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.width(12.dp))
        SegmentedControl(
            options = feature.places.map { stringResource(it.title) },
            selectedIndex = feature.places.indexOf(place),
            onSelect = { EnhancedSettings.put(feature, feature.places[it]) },
            modifier = Modifier.width((feature.places.size * 62).dp),
        )
    }
}

@Composable
private fun SwitchRow(item: PlayerSwitch, on: Boolean, title: String, detail: String?) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onBackground)
            detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Spacer(Modifier.width(12.dp))
        IosSwitch(checked = on, onCheckedChange = { EnhancedSettings.set(item, it) })
    }
}

private val FeaturePlace.title: Int
    @StringRes get() = when (this) {
        FeaturePlace.PLAYER -> R.string.place_player
        FeaturePlace.MENU -> R.string.place_menu
        FeaturePlace.OFF -> R.string.place_off
    }

private val PlayerPreset.title: Int
    @StringRes get() = when (this) {
        PlayerPreset.CLEAN -> R.string.preset_clean
        PlayerPreset.EVERYTHING_IN_MENU -> R.string.preset_menu
        PlayerPreset.ORIGINAL -> R.string.preset_original
    }

private val PlayerPreset.detail: Int
    @StringRes get() = when (this) {
        PlayerPreset.CLEAN -> R.string.preset_clean_detail
        PlayerPreset.EVERYTHING_IN_MENU -> R.string.preset_menu_detail
        PlayerPreset.ORIGINAL -> R.string.preset_original_detail
    }

private val PlayerPreset.icon
    get() = when (this) {
        PlayerPreset.CLEAN -> SfIcons.AutoAwesome
        PlayerPreset.EVERYTHING_IN_MENU -> SfIcons.Notes
        PlayerPreset.ORIGINAL -> SfIcons.History
    }

private val PlayerFeature.Group.title: Int
    @StringRes get() = when (this) {
        PlayerFeature.Group.LYRICS -> R.string.customize_lyrics
        PlayerFeature.Group.SOUND -> R.string.customize_sound
        PlayerFeature.Group.MORE -> R.string.customize_more
        PlayerFeature.Group.SONG -> R.string.customize_song
    }

private val PlayerFeature.title: Int
    @StringRes get() = when (this) {
        PlayerFeature.TRANSLATE -> R.string.feature_translate
        PlayerFeature.ROMANIZE -> R.string.feature_romanize
        PlayerFeature.LYRIC_STRIP -> R.string.feature_lyric_strip
        PlayerFeature.LYRICS_OFFSET -> R.string.feature_lyrics_timing
        PlayerFeature.AUDIO_OUTPUT -> R.string.audio_output
        PlayerFeature.OUTPUT_NAME -> R.string.feature_output_name
        PlayerFeature.QUALITY -> R.string.feature_quality
        PlayerFeature.CHANGE_QUALITY -> R.string.feature_change_quality
        PlayerFeature.AUTOMIX_OVERVIEW -> R.string.automix_overview
        PlayerFeature.PLAYING_FROM -> R.string.feature_playing_from
        PlayerFeature.BEST_PART -> R.string.feature_best_part
        PlayerFeature.LISTEN_TOGETHER -> R.string.listen_together
        PlayerFeature.SLEEP_TIMER -> R.string.sleep_timer
        PlayerFeature.RATING -> R.string.feature_rating
        PlayerFeature.MUSIC_VIDEO -> R.string.feature_music_video
        PlayerFeature.ADD_TO_PLAYLIST -> R.string.add_to_playlist
        PlayerFeature.RADIO -> R.string.start_radio
        PlayerFeature.PLAY_NEXT -> R.string.play_next
        PlayerFeature.ADD_TO_QUEUE -> R.string.add_to_queue
        PlayerFeature.DOWNLOAD -> R.string.download
        PlayerFeature.REMOVE_FROM_CACHE -> R.string.remove_from_cache
        PlayerFeature.OPEN_ALBUM -> R.string.open_album
        PlayerFeature.OPEN_ARTIST -> R.string.open_artist
        PlayerFeature.SONG_INFO -> R.string.song_info
        PlayerFeature.TRACK_LOG -> R.string.feature_track_log
    }

/** A line for the ones whose name does not say it all. */
private val PlayerFeature.detail: Int?
    get() = when (this) {
        PlayerFeature.ROMANIZE -> R.string.feature_romanize_detail
        PlayerFeature.LYRIC_STRIP -> R.string.feature_lyric_strip_detail
        PlayerFeature.OUTPUT_NAME -> R.string.feature_output_name_detail
        PlayerFeature.QUALITY -> R.string.feature_quality_detail
        PlayerFeature.PLAYING_FROM -> R.string.feature_playing_from_detail
        PlayerFeature.BEST_PART -> R.string.feature_best_part_detail
        PlayerFeature.LISTEN_TOGETHER -> R.string.feature_listen_together_detail
        else -> null
    }
