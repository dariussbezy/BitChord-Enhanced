package com.bitchord.nativecore

import android.content.Context

/** Hands the engine what its sound output needs from Android, before anything calls it. */
object Android {
    private external fun start(context: Context)

    fun install(context: Context) {
        System.loadLibrary("native_core")
        start(context.applicationContext)
        uniffiEnsureInitialized()
    }
}
