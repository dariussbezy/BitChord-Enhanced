/*
 * BitChord Enhanced: the engine shared with the iPhone app (native-core/),
 * asked by name with a JSON body. On Android it plans Automix and writes and
 * times lyrics; the sound itself goes through Media3.
 *
 * This program is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation, either version 3 of the License, or (at your option)
 * any later version.
 */

package com.music.bitchord.enhanced

import android.util.Log

object NativeCore {

    /** False only where the library is not in the APK, as in unit tests. Loaded on first use. */
    val available: Boolean by lazy {
        runCatching { System.loadLibrary("native_core") }
            .onFailure { Log.w("NativeCore", "The engine did not load", it) }
            .isSuccess
    }

    /** Blocking: never on the main thread. A refusal comes back as an exception. */
    fun ask(name: String, body: String = ""): String =
        call(name, body.toByteArray()).toString(Charsets.UTF_8)

    @JvmStatic
    private external fun call(name: String, body: ByteArray): ByteArray
}
