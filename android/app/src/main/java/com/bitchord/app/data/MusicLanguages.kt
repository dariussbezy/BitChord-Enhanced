package com.bitchord.app.data

import android.icu.util.ULocale
import android.os.Build
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextLanguage
import com.bitchord.app.App
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Normalizer
import java.util.Locale

object MusicLanguages {

    /** How many places a song may climb: for the first of the languages, and for any other. */
    private const val FIRST = 3
    private const val OTHER = 2

    /** Less sure of a title's language than this, it is left where it is. */
    private const val SURE = 0.6f
    private const val KEY = "music_languages"

    val known = listOf(
        "ar", "bg", "ca", "cs", "da", "de", "el", "en", "es", "fa", "fi", "fr", "he", "hi", "hr", "hu", "id", "is", "it",
        "ja", "ko", "ms", "nl", "no", "pl", "pt", "ro", "ru", "sk", "sv", "ta", "te", "th", "tr", "uk", "ur", "vi", "zh",
    )

    /**
     * Until something is chosen: what is spoken where the phone is from, and then
     * the language it is set to. Many have theirs in English and listen to
     * something else as well.
     */
    val native: List<String>
        get() {
            val locale = Locale.getDefault()
            val spoken = locale.country.takeIf { it.isNotBlank() }
                ?.let { ULocale.addLikelySubtags(ULocale("und_$it")).language }
            return listOfNotNull(spoken, locale.language).map(::code).filter { it in known }.distinct()
        }

    /** Null until the listener has chosen. */
    var picked: List<String>?
        get() = if (Prefs.has(KEY)) Prefs.string(KEY).split(',').filter { it in known } else null
        set(value) = if (value == null) Prefs.remove(KEY) else Prefs.put(KEY, value.joinToString(","))
    val chosen: List<String> get() = picked ?: native

    fun name(code: String, inIts: Boolean = true): String {
        val own = Locale.forLanguageTag(code)
        val shownIn = if (inIts) own else Locale.getDefault()
        return own.getDisplayLanguage(shownIn).replaceFirstChar { it.titlecase(shownIn) }
    }

    /** "nb-NO" is "no", and what Java still calls "iw" and "in" are "he" and "id". */
    private fun code(tag: String) = when (val first = tag.substringBefore('-').substringBefore('_').lowercase(Locale.ROOT)) {
        "nb", "nn" -> "no"
        "iw" -> "he"
        "in" -> "id"
        else -> first
    }

    /** The rows of a search with the listener's songs a little higher; [song] gives a row's title and artist, null for what is not a song. */
    suspend fun <T> lifted(rows: List<T>, term: String, song: (T) -> Pair<String, String>?): List<T> {
        val wanted = chosen
        if (wanted.isEmpty() || rows.size < 3 || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return rows
        return withContext(Dispatchers.Default) {
            runCatching {
                // Three words say little about a language. All of an artist's songs that
                // were found say more, and an artist mostly sings in one.
                val byArtist = rows.mapNotNull(song).filter { it.second.isNotBlank() }.groupBy { it.second }
                    .mapValues { (_, own) -> own.map { words(it.first) }.distinct() }.filterValues { it.size > 1 }
                    .mapValues { (_, titles) -> places(wanted, titles.joinToString(". ")) }
                val asked = plain(term)
                lift(rows, movable = { song(it) != null }) { row ->
                    val (title, artist) = song(row)!!
                    // What was typed by name is not passed by anything.
                    val named = asked in setOf(plain(title), plain(title + artist), plain(artist + title))
                    if (named) FIRST else byArtist[artist] ?: places(wanted, words(title))
                }
            }.getOrDefault(rows)
        }
    }

    /**
     * Moves the rows up by the [places] they have at most, past others with fewer
     * only. Everyone else keeps their order, and rows that are not [movable] their
     * place.
     */
    internal fun <T> lift(rows: List<T>, movable: (T) -> Boolean, places: (T) -> Int): List<T> {
        val slots = rows.indices.filter { movable(rows[it]) }
        val order = slots.withIndex().sortedWith(
            compareBy({ (place, slot) -> places(rows[slot]).let { up -> if (up > 0) place - up - 0.5 else place.toDouble() } }, { it.index }),
        )
        val out = rows.toMutableList()
        slots.zip(order) { slot, from -> out[slot] = rows[from.value] }
        return out
    }

    private fun places(wanted: List<String>, text: String): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || text.count { it.isLetter() } < 5) return 0
        val classifier = App.instance.getSystemService(TextClassificationManager::class.java)?.textClassifier ?: return 0
        val heard = classifier.detectLanguage(TextLanguage.Request.Builder(text).build())
        if (heard.localeHypothesisCount == 0) return 0
        val best = heard.getLocale(0)
        if (heard.getConfidenceScore(best) < SURE) return 0
        return when (wanted.indexOf(code(best.language))) {
            -1 -> 0
            0 -> FIRST
            else -> OTHER
        }
    }

    private val inBrackets = Regex("""[(\[][^)\]]*[)\]]""")
    private val ofEveryLanguage =
        Regex("""\b(official|video|audio|lyrics?|music|remix|remaster(ed)?|live|hd|4k|feat|ft|prod|by)\b\.?""", RegexOption.IGNORE_CASE)

    /** A title without what is in every language's: "(Official Video)", "feat.". */
    internal fun words(title: String): String = title.replace(inBrackets, " ").replace(ofEveryLanguage, " ").trim()

    internal fun plain(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD).filter { it.isLetterOrDigit() }.lowercase(Locale.ROOT)
}
