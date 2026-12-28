package com.bitchord.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.bitchord.app.player.Player
import com.bitchord.app.ui.root.Navigation
import com.bitchord.app.ui.root.Root

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.auto(0, 0), SystemBarStyle.auto(0, 0))
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        setContent { Root() }
        opened(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        opened(intent)
    }

    override fun onStart() { super.onStart(); Player.away = false }
    override fun onStop() { super.onStop(); Player.away = true; Player.saveNow() }

    private fun opened(intent: Intent?) {
        if (intent?.action == OPEN_PLAYER) Navigation.openPlayer()
    }

    companion object { const val OPEN_PLAYER = "com.bitchord.app.PLAYER" }
}
