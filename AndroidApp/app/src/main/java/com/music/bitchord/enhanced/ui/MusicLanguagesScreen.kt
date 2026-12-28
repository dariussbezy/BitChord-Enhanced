/*
 * BitChord Enhanced: which languages the listener hears music in, for the order
 * of a search.
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option)
 * any later version.
 */

package com.music.bitchord.enhanced.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.R
import com.music.bitchord.enhanced.EnhancedSettings
import com.music.bitchord.enhanced.MusicLanguages
import com.music.bitchord.ui.icons.SfIcons
import com.music.bitchord.ui.screens.RowDivider
import com.music.bitchord.ui.screens.SettingsGroup
import com.music.bitchord.ui.screens.SettingsPageTitle
import com.music.bitchord.ui.screens.SettingsRow

@Composable
fun MusicLanguagesScreen(contentPadding: PaddingValues) {
    val stored by EnhancedSettings.musicLanguages.collectAsStateWithLifecycle()
    val chosen = stored ?: MusicLanguages.native
    val own = remember { MusicLanguages.native }
    val rest = remember { MusicLanguages.known.filter { it !in own }.sortedBy { MusicLanguages.name(it, inIts = false) } }

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(contentPadding)) {
        SettingsPageTitle(stringResource(R.string.music_languages))
        Languages(own, chosen, stringResource(R.string.music_languages_yours), stringResource(R.string.music_languages_footer))
        Languages(rest, chosen, stringResource(R.string.music_languages_more), null)
        Spacer(Modifier.height(32.dp))
    }
}

@Composable
private fun Languages(codes: List<String>, chosen: List<String>, header: String, footer: String?) {
    if (codes.isEmpty()) return
    SettingsGroup(header = header, footer = footer) {
        codes.forEachIndexed { index, code ->
            if (index > 0) RowDivider()
            val name = MusicLanguages.name(code)
            SettingsRow(
                title = name,
                subtitle = MusicLanguages.name(code, inIts = false).takeIf { !it.equals(name, ignoreCase = true) },
                onClick = { EnhancedSettings.setMusicLanguages(if (code in chosen) chosen - code else chosen + code) },
                trailing = {
                    if (code in chosen) {
                        Icon(SfIcons.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    }
                },
            )
        }
    }
}
