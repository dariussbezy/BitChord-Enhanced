package com.bitchord.app.ui.root

import com.bitchord.app.ui.kit.tr
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.UnknownHostException

private val unreachable = Regex("unable to resolve host|failed to connect|connection (reset|refused|closed|abort)|time(d )?-?out|network is unreachable", RegexOption.IGNORE_CASE)

/** What went wrong, in words for the listener. */
fun said(error: Throwable): String {
    var cause: Throwable? = error
    while (cause != null) {
        if (cause is UnknownHostException || cause is SocketException || cause is InterruptedIOException) return tr("Couldn’t reach YouTube Music. Check your connection and try again.")
        cause = cause.cause.takeIf { it !== cause }
    }
    val words = error.message ?: return "$error"
    // Some layers pass on only the words of what the connection said.
    return if (unreachable.containsMatchIn(words)) tr("Couldn’t reach YouTube Music. Check your connection and try again.") else words
}
