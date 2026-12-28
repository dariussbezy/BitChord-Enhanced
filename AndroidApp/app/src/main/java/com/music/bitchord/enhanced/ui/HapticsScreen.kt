/*
 * BitChord Enhanced: which touches are answered with a tap of the phone, and
 * how hard.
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.R
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.enhanced.EnhancedSettings
import com.music.bitchord.ui.components.IosSwitch
import com.music.bitchord.ui.haptics.Haptic
import com.music.bitchord.ui.haptics.HapticKind
import com.music.bitchord.ui.haptics.HapticsSettings
import com.music.bitchord.ui.haptics.rememberHaptics
import com.music.bitchord.ui.icons.SfIcons
import com.music.bitchord.ui.screens.RowDivider
import com.music.bitchord.ui.screens.SettingsGroup
import com.music.bitchord.ui.screens.SettingsPageTitle
import com.music.bitchord.ui.screens.SettingsRow
import com.music.bitchord.ui.screens.SliderRow
import kotlin.math.roundToInt

@Composable
fun HapticsScreen(contentPadding: PaddingValues) {
    val on by AppSettings.hapticFeedbackEnabled.collectAsStateWithLifecycle()
    val strength by EnhancedSettings.hapticStrength.collectAsStateWithLifecycle()
    val kinds by EnhancedSettings.hapticKinds.collectAsStateWithLifecycle()
    val haptics = rememberHaptics()

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(contentPadding)) {
        SettingsPageTitle(stringResource(R.string.haptic_feedback))
        SettingsGroup(topSpacing = 0.dp, footer = stringResource(R.string.haptics_footer)) {
            SettingsRow(
                icon = SfIcons.SmartButton,
                title = stringResource(R.string.haptic_feedback),
                trailing = { IosSwitch(checked = on, onCheckedChange = AppSettings::setHapticFeedbackEnabled) },
                onClick = { AppSettings.setHapticFeedbackEnabled(!on) },
            )
        }
        if (on) {
            SettingsGroup {
                SliderRow(
                    icon = SfIcons.Waves,
                    title = stringResource(R.string.haptics_strength),
                    value = "${(strength * 100).roundToInt()}%",
                    sliderValue = strength,
                    onSliderValue = {
                        val step = (it * 10).roundToInt() / 10f
                        if (step != strength) {
                            EnhancedSettings.setHapticStrength(step)
                            haptics.play(Haptic.Resume)
                        }
                    },
                    valueRange = HapticsSettings.WEAKEST..HapticsSettings.STRONGEST,
                    steps = 11,
                )
                RowDivider()
                SettingsRow(title = stringResource(R.string.haptics_try), onClick = { haptics.play(Haptic.Resume) }, trailing = {})
            }
            SettingsGroup(header = stringResource(R.string.haptics_for)) {
                HapticKind.entries.forEachIndexed { index, kind ->
                    if (index > 0) RowDivider()
                    val set = { answered: Boolean ->
                        EnhancedSettings.setHaptic(kind, answered)
                        if (answered) haptics.play(kind.example)
                    }
                    SettingsRow(
                        title = stringResource(kind.title),
                        subtitle = stringResource(kind.detail),
                        trailing = { IosSwitch(checked = kind in kinds, onCheckedChange = set) },
                        onClick = { set(kind !in kinds) },
                    )
                }
            }
        }
        Spacer(Modifier.height(32.dp))
    }
}

private val HapticKind.example: Haptic
    get() = when (this) {
        HapticKind.BUTTONS -> Haptic.Tap
        HapticKind.CHOICES -> Haptic.Select
        HapticKind.PLAYBACK -> Haptic.Resume
        HapticKind.OUTSIDE -> Haptic.TrackChange
    }

private val HapticKind.title: Int
    @StringRes get() = when (this) {
        HapticKind.BUTTONS -> R.string.haptics_buttons
        HapticKind.CHOICES -> R.string.haptics_choices
        HapticKind.PLAYBACK -> R.string.haptics_playback
        HapticKind.OUTSIDE -> R.string.haptics_outside
    }

private val HapticKind.detail: Int
    @StringRes get() = when (this) {
        HapticKind.BUTTONS -> R.string.haptics_buttons_detail
        HapticKind.CHOICES -> R.string.haptics_choices_detail
        HapticKind.PLAYBACK -> R.string.haptics_playback_detail
        HapticKind.OUTSIDE -> R.string.haptics_outside_detail
    }
