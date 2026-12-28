package com.bitchord.app.ui.root

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.bitchord.app.data.Prefs
import com.bitchord.app.ui.kit.ColorScheme
import com.bitchord.app.ui.kit.LocalReduceMotion
import com.bitchord.app.ui.kit.colors
import com.bitchord.app.ui.kit.rememberReduceMotion
import com.bitchord.app.ui.welcome.Welcome

@Composable
fun Root() {
    val dark = isSystemInDarkTheme()
    ColorScheme(dark) {
        CompositionLocalProvider(LocalReduceMotion provides rememberReduceMotion()) {
            Box(Modifier.fillMaxSize().background(colors.background)) {
                var welcomed by remember { mutableStateOf(Prefs.bool("onboarding_done")) }
                if (!welcomed) Welcome { welcomed = true; Prefs.put("onboarding_done", true) }
            }
        }
    }
}
