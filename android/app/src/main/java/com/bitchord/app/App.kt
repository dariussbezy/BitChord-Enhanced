package com.bitchord.app

import android.app.Application
import com.bitchord.app.data.Auth
import com.bitchord.app.data.Prefs
import com.bitchord.app.data.Secrets
import com.bitchord.app.ui.kit.Strings
import com.bitchord.app.ui.kit.Symbols
import com.bitchord.nativecore.Android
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
        Strings.load(this, Prefs.string("app_language"))
        Symbols.load(this)
        startEngine()
        Auth.start()
    }

    protected open fun startEngine() = Android.install(this)

    companion object {
        lateinit var instance: App
            private set
    }
}
