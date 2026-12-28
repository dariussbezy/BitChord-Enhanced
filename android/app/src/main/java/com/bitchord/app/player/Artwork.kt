package com.bitchord.app.player

/** Addresses of covers in the size they are drawn in. */
object Artwork {
    private val google = Regex("=w\\d+-h\\d+[^?]*|=s\\d+[^?]*")
    private val apple = Regex("/\\d+x\\d+(bb|cc)?(-\\d+)?\\.(jpg|png|webp)$")
    /** Only so many sizes: the same cover is not fetched once for each screen. */
    private val steps = intArrayOf(120, 226, 544, 1200)

    fun sized(url: String?, pixels: Int): String? {
        if (url.isNullOrEmpty()) return null
        val size = steps.firstOrNull { it >= pixels } ?: steps.last()
        return when {
            "googleusercontent.com" in url || "ggpht.com" in url -> if (google.containsMatchIn(url)) url.replace(google, "=w$size-h$size-l90-rj") else url
            "mzstatic.com" in url -> url.replace(apple, "/${size}x${size}bb.jpg")
            else -> url
        }
    }
}
