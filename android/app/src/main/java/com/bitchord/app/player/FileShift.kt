package com.bitchord.app.player

import java.io.File
import java.util.Locale
import kotlin.math.abs

/**
 * How much sooner or later a better copy begins than the song it stands in for,
 * kept beside the file. The engine reads it whenever it opens one: song time `t`
 * is the file's `t + seconds`, so the lyrics, the mix and the playhead go on by
 * the song's own time.
 */
object FileShift {
    /** A copy may bring this much of its own before the song begins, */
    private const val MOST_BEFORE = 15.0
    /** and lack this little of its beginning, which is silence then. */
    private const val MOST_MISSING = 1.5
    /** Below this nobody can tell, and the engine lines the two up by itself. */
    private const val LEAST = 0.03

    private fun file(path: String) = File("$path.shift")
    fun of(path: String): Double = runCatching { file(path).readText().trim().toDouble() }.getOrDefault(0.0)

    /** [offset] as measured on the file the way it is read now. False when it is more than another beginning. */
    fun add(offset: Double, path: String): Boolean {
        if (abs(offset) < LEAST) return true
        val whole = of(path) + offset
        if (whole > MOST_BEFORE || whole < -MOST_MISSING) return false
        return runCatching { file(path).writeText(String.format(Locale.ROOT, "%.4f", whole)) }.isSuccess
    }

    /** The same bytes under another name keep it. */
    fun carry(from: String, to: String) {
        if (from == to) return
        file(to).delete()
        if (file(from).exists()) runCatching { file(from).copyTo(file(to), overwrite = true) }
    }
}
