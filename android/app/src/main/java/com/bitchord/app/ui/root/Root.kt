package com.bitchord.app.ui.root

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.bitchord.app.data.Prefs
import com.bitchord.app.player.Models
import com.bitchord.app.player.Player
import com.bitchord.app.ui.kit.AlertHost
import com.bitchord.app.ui.kit.ColorScheme
import com.bitchord.app.ui.kit.GlassStage
import com.bitchord.app.ui.kit.LocalReduceMotion
import com.bitchord.app.ui.kit.LocalReduceTransparency
import com.bitchord.app.ui.kit.MenuHost
import com.bitchord.app.ui.kit.SheetHost
import com.bitchord.app.ui.kit.Toast
import com.bitchord.app.ui.kit.ToastHost
import com.bitchord.app.ui.kit.colors
import com.bitchord.app.ui.kit.rememberReduceMotion
import com.bitchord.app.ui.kit.systemBottom
import com.bitchord.app.ui.player.PlayerOverlay
import com.bitchord.app.ui.welcome.ModelsOffer
import com.bitchord.app.ui.welcome.Welcome
import kotlinx.coroutines.delay

/** How the app looks, as chosen in Settings; read again when something there changes. */
object Appearance {
    var epoch by mutableStateOf(0)
    val dark: Boolean? get() { epoch; return when (Prefs.string("theme_mode", "dark").lowercase()) { "dark" -> true; "light" -> false; else -> null } }
    val calm: Boolean get() { epoch; return Prefs.bool("reduce_animation") }
    val plain: Boolean get() { epoch; return Prefs.bool("reduce_dynamic_blur") }
}

@Composable
fun Root() {
    val dark = Appearance.dark ?: isSystemInDarkTheme()
    ColorScheme(dark) {
        CompositionLocalProvider(LocalReduceMotion provides (rememberReduceMotion() || Appearance.calm), LocalReduceTransparency provides Appearance.plain) {
            var welcomed by remember { mutableStateOf(Prefs.bool("onboarding_done")) }
            LaunchedEffect(Unit) { Models.clearOld() }
            val screen = LocalContext.current as? com.bitchord.app.Screen
            val night = dark || !welcomed || Navigation.player
            LaunchedEffect(night, LocalConfiguration.current) { screen?.showBars(night) }
            // The one question asked before the app has been used: after the welcome, and after Customize where that was wanted.
            LaunchedEffect(welcomed, Navigation.settings, Navigation.player) { if (welcomed && !Navigation.settings && !Navigation.player) { delay(900); ModelsOffer.ifNeeded() } }
            LaunchedEffect(Player.lastError) { Player.lastError?.takeIf { it.isNotEmpty() && !Navigation.player }?.let(Toast::failure) }
            Box(Modifier.fillMaxSize().background(colors.background)) {
                GlassStage(Modifier.fillMaxSize(), page = {
                    GlassStage(Modifier.fillMaxSize(), page = {
                        GlassStage(Modifier.fillMaxSize(), page = { CompositionLocalProvider(LocalFoot provides barsFoot()) { Tabs() } }) { BottomBars() }
                        com.bitchord.app.ui.settings.SettingsOver()
                        com.bitchord.app.ui.pages.RecapStoryHost()
                        com.bitchord.app.ui.pages.SignInHost()
                        PlayerOverlay()
                        com.bitchord.app.ui.player.VideoTheater()
                    }) { SheetHost() }
                }) {
                    // The player's foot is all buttons: over it a notice comes in at the head.
                    if (Navigation.player && com.bitchord.app.ui.kit.Sheets.open.isEmpty()) ToastHost(Modifier.align(Alignment.TopCenter).padding(top = com.bitchord.app.ui.kit.systemTop() + 8.dp), fromTop = true)
                    else ToastHost(Modifier.align(Alignment.BottomCenter).padding(bottom = androidx.compose.animation.core.animateDpAsState(noticeFoot(), com.bitchord.app.ui.kit.Motion.smooth(0.25), label = "notice").value))
                    MenuHost()
                    AlertHost()
                }
                AnimatedVisibility(!welcomed, exit = fadeOut()) { Welcome { customize ->
                    welcomed = true; Prefs.put("onboarding_done", true)
                    if (customize) { Navigation.settings = true; Navigation.settingsStack.push { com.bitchord.app.ui.settings.CustomizePage() } }
                } }
            }
        }
    }
}

@Composable
private fun Tabs() = key(Navigation.tab) {
    val tab = Navigation.tab
    StackView(Navigation.stacks.getValue(tab), !Navigation.settings) { FirstPage(tab) }
}

@Composable private fun FirstPage(tab: Tab) = when (tab) {
    Tab.Home -> com.bitchord.app.ui.pages.HomePage(); Tab.Explore -> com.bitchord.app.ui.pages.ExplorePage(); Tab.Radio -> com.bitchord.app.ui.pages.RadioPage()
    Tab.Library -> com.bitchord.app.ui.pages.LibraryPage(); Tab.Search -> com.bitchord.app.ui.pages.SearchPage()
}
