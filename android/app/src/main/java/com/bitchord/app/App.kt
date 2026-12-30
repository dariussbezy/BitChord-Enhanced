package com.bitchord.app

import android.app.Application
import com.bitchord.app.data.Auth
import com.bitchord.app.data.Downloads
import com.bitchord.app.data.LikedSongs
import com.bitchord.app.data.Likes
import com.bitchord.app.data.Listening
import com.bitchord.app.data.Look
import com.bitchord.app.data.PlayerSwitch
import com.bitchord.app.data.Prefs
import com.bitchord.app.data.Secrets
import com.bitchord.app.player.Focus
import com.bitchord.app.player.Lyrics
import com.bitchord.app.player.NetworkState
import com.bitchord.app.player.PhoneVolume
import com.bitchord.app.player.Player
import com.bitchord.app.player.Route
import com.bitchord.app.player.SystemPlayer
import com.bitchord.app.player.YouTubeWeb
import com.bitchord.app.ui.kit.Strings
import com.bitchord.app.ui.kit.Symbols
import com.bitchord.nativecore.Android
import com.bitchord.nativecore.PlayerEngine
import com.music.bitchord.data.files.AppFolders
import java.io.File

open class App : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
        AppFolders.caches = cacheDir
        AppFolders.temporary = File(cacheDir, "streams").apply { mkdirs() }
        Prefs.install(this)
        Secrets.install(this)
        com.bitchord.app.ui.kit.Pictures.install()
        Strings.load(this, Prefs.string("app_language"))
        Symbols.load(this)
        Look.load()
        com.bitchord.app.ui.root.Navigation.load()
        LikedSongs.load()
        Likes.start()
        Downloads.load()
        Listening.load()
        NetworkState.start(this)
        Route.start(this)
        Focus.start(this)
        PhoneVolume.start(this)
        YouTubeWeb.install(this)
        Lyrics.start()
        com.bitchord.app.player.Sources.tell()
        Player.install(startEngine())
        Look.onSwitch = { item ->
            when (item) {
                PlayerSwitch.FreeJoins, PlayerSwitch.SpeedsUp -> { Player.applyWishes(); Player.prepareNext() }
                PlayerSwitch.PhoneVolume -> Player.applyVolume()
                else -> Unit
            }
        }
        com.bitchord.app.player.MovingCovers.start()
        com.bitchord.app.player.MusicVideo.start()
        com.bitchord.app.player.Discord.start()
        com.bitchord.app.player.Dolby.start()
        SystemPlayer.start(this)
        com.bitchord.app.ui.settings.Updates.start()
        com.bitchord.app.ui.pages.LibraryModel.start()
        com.bitchord.app.player.Party.install()
        Auth.start()
    }

    /** Null where there is no engine to start: in the tests that draw the screens. */
    protected open fun startEngine(): PlayerEngine? { Android.install(this); return PlayerEngine() }

    companion object {
        lateinit var instance: App
            private set
    }
}
