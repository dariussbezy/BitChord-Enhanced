package com.bitchord.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import android.content.res.Configuration
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import com.bitchord.app.data.AppIcon
import com.bitchord.app.player.FloatingLyrics
import com.bitchord.app.ui.player.LyricsWindow
import com.bitchord.app.ui.player.LyricsWindowFace
import com.bitchord.app.ui.player.VideoWindow
import com.bitchord.app.ui.player.VideoWindowFace
import com.bitchord.app.player.Player
import com.bitchord.app.ui.root.Navigation
import com.bitchord.app.ui.root.Root
import com.bitchord.app.ui.settings.Updates

/** The app's one window. Its icon on the home screen, `MainActivity` and the ones beside it, only leads here. */
class Screen : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        showBars(true)
        super.onCreate(savedInstanceState)
        setContent {
            if (VideoWindow.open) VideoWindowFace() else if (LyricsWindow.open) LyricsWindowFace() else Root()
            val wanted = FloatingLyrics.on && Player.isPlaying
            LaunchedEffect(wanted) { arrangeWindow() }
        }
        opened(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        opened(intent)
    }

    override fun onUserLeaveHint() { super.onUserLeaveHint(); LyricsWindow.leaving(this) }
    override fun onPictureInPictureModeChanged(open: Boolean, config: Configuration) { super.onPictureInPictureModeChanged(open, config); if (VideoWindow.open) { VideoWindow.open = open; if (!open) { arrangeWindow(); Navigation.openPlayer() }; return }; LyricsWindow.changed(open, closed = !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }

    private fun arrangeWindow() = LyricsWindow.arrange(this)

    override fun onStart() { super.onStart(); Player.away = false; Updates.look() }
    override fun onStop() { super.onStop(); Player.away = true; Player.saveNow(); AppIcon.settle(this) }

    private fun opened(intent: Intent?) {
        if (intent?.action == OPEN_PLAYER) Navigation.openPlayer()
        if (intent?.action == OPEN_UPDATE) { intent.action = null; Updates.open() }
    }

    /** The clock and the buttons of the system, light over a [dark] app whatever the phone's own theme is. */
    fun showBars(dark: Boolean) {
        val style = if (dark) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0)
        enableEdgeToEdge(style, style)
        if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
    }

    companion object { const val OPEN_PLAYER = "com.bitchord.app.PLAYER"; const val OPEN_UPDATE = "com.bitchord.app.UPDATE" }
}
