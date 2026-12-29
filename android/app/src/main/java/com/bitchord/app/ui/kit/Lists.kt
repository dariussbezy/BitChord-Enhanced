package com.bitchord.app.ui.kit

/**
 * A list with the keys its rows go by, each of them once: a lazy list with the same key twice closes
 * the app, and what YouTube sends has the same shelf or the same song twice now and then.
 */
fun <T> List<T>.keyed(key: (T) -> String?): List<Pair<String, T>> {
    val seen = HashMap<String, Int>()
    return map { item ->
        val name = key(item).orEmpty(); val times = (seen[name] ?: 0) + 1
        seen[name] = times
        (if (times == 1) name else "$name#$times") to item
    }
}
