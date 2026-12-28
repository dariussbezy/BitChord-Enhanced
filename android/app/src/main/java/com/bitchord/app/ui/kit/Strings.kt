package com.bitchord.app.ui.kit

import android.content.Context
import java.util.Locale

/**
 * The app's words. As on the iPhone, the English text is the key and stands in
 * the source where it is used; `assets/strings` has the other languages, made
 * from the iPhone's catalog by scripts/android-resources.py.
 */
object Strings {
    private var table: Map<String, Map<String, String>> = emptyMap()
    private var english: Map<String, Map<String, String>> = emptyMap()
    var locale: Locale = Locale.ENGLISH
        private set

    /** [chosen] is the language picked in Settings, or empty for the phone's. */
    fun load(context: Context, chosen: String = "") {
        val files = context.assets.list("strings").orEmpty().map { it.removeSuffix(".tsv") }.toSet()
        val wanted = if (chosen.isNotEmpty()) listOf(Locale.forLanguageTag(chosen))
        else context.resources.configuration.locales.let { list -> List(list.size()) { list[it] } }
        var found: String? = null
        for (candidate in wanted) {
            if (candidate.language == "en") { locale = candidate; found = "en"; break }
            found = names(candidate).firstOrNull { it in files } ?: continue
            locale = candidate
            break
        }
        english = read(context, "en")
        table = if (found == null || found == "en") emptyMap() else read(context, found)
        if (found == null) locale = Locale.ENGLISH
    }

    private fun names(locale: Locale): List<String> = when (locale.language) {
        "zh" -> when {
            locale.country == "HK" || locale.country == "MO" -> listOf("zh-HK", "zh-Hant")
            locale.script == "Hant" || locale.country == "TW" -> listOf("zh-Hant")
            else -> listOf("zh-Hans")
        }
        "pt" -> listOf("pt-BR")
        "iw", "he" -> listOf("he")
        "in", "id" -> listOf("id")
        else -> listOf(locale.toLanguageTag(), locale.language)
    }

    private fun read(context: Context, language: String): Map<String, Map<String, String>> = runCatching {
        context.assets.open("strings/$language.tsv").bufferedReader().useLines { lines ->
            lines.associate { line ->
                val parts = line.split('\t')
                plain(parts[0]) to parts.drop(1).associate { it.substringBefore('=') to plain(it.substringAfter('=')) }
            }
        }
    }.getOrDefault(emptyMap())

    private fun plain(text: String): String =
        if ('\\' !in text) text else text.replace("\\n", "\n").replace("\\t", "\t").replace("\\\\", "\\")

    fun get(key: String, vararg values: Any?): String {
        val forms = table[key] ?: english[key]
        val text = forms?.let { it[""] ?: it[quantity(values.firstOrNull { v -> v is Number } as Number?)] ?: it["other"] } ?: key
        return if (values.isEmpty()) text else fill(text, values)
    }

    private fun quantity(number: Number?): String =
        android.icu.text.PluralRules.forLocale(locale).select(number?.toDouble() ?: 0.0)

    /** `%@`, `%lld`, `%1$@` and the rest, as the catalog has them. */
    private fun fill(text: String, values: Array<out Any?>): String {
        var next = 0
        return PLACE.replace(text) { match ->
            if (match.value == "%%") return@replace "%"
            val index = match.groupValues[1].removeSuffix("$").toIntOrNull()?.minus(1) ?: next++
            val value = values.getOrNull(index) ?: return@replace ""
            val digits = match.groupValues[2]
            if (digits.isNotEmpty() && value is Number) String.format(locale, "%${digits}f", value.toDouble()) else value.toString()
        }
    }

    private val PLACE = Regex("%(\\d+\\$)?(\\.\\d+)?(?:@|lld|llu|ld|lu|d|u|lf|f|s)|%%")
}

/** [key] in the listener's language, its places filled with [values]. */
fun tr(key: String, vararg values: Any?): String = Strings.get(key, *values)
