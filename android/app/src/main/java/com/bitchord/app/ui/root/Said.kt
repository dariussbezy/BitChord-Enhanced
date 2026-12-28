package com.bitchord.app.ui.root

import com.bitchord.app.ui.kit.tr
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.UnknownHostException

/** What went wrong, in words for the listener. */
fun said(error: Throwable): String {
    var cause: Throwable? = error
    while (cause != null) {
        if (cause is UnknownHostException || cause is SocketException || cause is InterruptedIOException) return tr("Couldn’t reach YouTube Music. Check your connection and try again.")
        cause = cause.cause.takeIf { it !== cause }
    }
    return error.message ?: "$error"
}
