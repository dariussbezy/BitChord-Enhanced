package com.metrolist.innertubex.models

import java.util.Locale

internal actual fun defaultYouTubeLocale(): YouTubeLocale {
    val current = Locale.getDefault()
    return YouTubeLocale(gl = current.country.uppercase(Locale.ROOT), hl = current.toLanguageTag())
}
