package com.music.bitchord.data.diagnostics

/**
 * What a diagnostic report says, in words, above its thousand lines.
 *
 * Every line of the log was there already, and still it took reading all of them
 * to find that a song had its better copy fetched and checked and went without
 * it. This reads them: what went wrong, what each song played from and why it did
 * not get better, and what each addon did.
 */
object DiagnosticSummary {
    private class Song(val id: String) {
        var title = ""
        /** Where it began from, and in what. */
        var from = ""
        var began: Int? = null
        /** How long it was the one playing, so far. */
        var heard = 0
        var audibleMs: Int? = null
        var better: String? = null
        var betterAt: Int? = null
        /** When its better copy was found to be the same recording. */
        var checkedAt: Int? = null
        /** It went on without that copy, though it was there. */
        var forgotten = false
        var refused: String? = null
        var timedOut = false
        var skips = 0
    }

    private class Asked(val time: Int, val addon: String, val outcome: String, val title: String, val detail: String)
    private class Problem(val text: String, var count: Int = 1, val last: MutableList<String> = mutableListOf())

    private val line = Regex("^(?:\\d{4}-\\d{2}-\\d{2}T)?(\\d{2}):(\\d{2}):(\\d{2})(?:\\.\\d+)?Z?\\s+(?:media=(\\S+)\\s+)?(.*)$")
    private val addon = Regex("^addon (.+?): (\\w+) \"(.*)\" ?(.*)$")
    private val resolved = Regex("^resolved (\\w+) (.+?)(?: \"(.*)\")?$")
    private val audible = Regex("→first audible (\\d+)ms")
    private val identity = Regex("(?:accepted|same)=(true|false) distance=([\\d.]+)")

    /** What means trouble wherever it stands, and what it means. */
    private val signs = listOf(
        "decoder dropped" to "The sound skipped: a piece of a file could not be decoded",
        "natural end without handoff" to "A song ended before the next one was ready, so there was a gap",
        "next-track preparation failed" to "The next song could not be prepared ahead of time",
        "next song not ready" to "The next song could not be prepared ahead of time",
        "asking for the song once more" to "A song stopped arriving and had to be asked for again",
        "no client would serve this" to "YouTube refused a song at first",
        "could not play" to "A song could not be played",
        "engine error" to "The audio engine reported an error",
        "download failed" to "A download failed",
        "not downloaded" to "A download failed",
        "upgrade lookup timed out" to "A source took too long to answer",
        "word timing model did not load" to "The word timing model did not load",
        "word timing model did not answer" to "Word timing hung, and was started again by itself",
        "word timing model failed" to "The word timing model failed",
        "a source's file could not be read" to "A source's file could not be read from afar",
        "analysis: a job did not end" to "An analysis hung and was given up",
        "memory critical" to "The phone ran out of memory",
        "audio session activation failed" to "iOS did not let the app play",
        "output rebuild after route change failed" to "The sound did not move to the new output",
    )

    /** [log] is the report as written, [snapshot] the engine's own state. */
    fun of(log: String, snapshot: String = ""): String {
        val songs = LinkedHashMap<String, Song>()
        val asked = mutableListOf<Asked>()
        val problems = LinkedHashMap<String, Problem>()
        var playing: Song? = null
        var last = 0
        var unclean = 0
        fun song(id: String) = songs.getOrPut(id.substringBefore('#')) { Song(id.substringBefore('#')) }
        fun problem(text: String, about: String = "") {
            val known = problems[text]
            if (known == null) problems[text] = Problem(text) else known.count++
            if (about.isNotEmpty()) problems.getValue(text).last.let { if (about !in it) it += about }
        }
        fun rest(song: Song, at: Int) {
            val from = song.began ?: return
            song.heard += span(from, at)
            song.began = null
            val ready = song.checkedAt ?: return
            if (song.better == null && song.refused == null && at - maxOf(from, ready) >= 5) song.forgotten = true
        }
        fun leave(at: Int) { playing?.let { rest(it, at) }; playing = null }
        fun begin(song: Song, at: Int) { if (playing !== song) { leave(at); playing = song; song.began = at } }

        for (raw in log.lineSequence()) {
            if (raw.startsWith("RUN ")) {
                if ("interrupted" in raw) unclean++
                if (raw.startsWith("RUN START") || raw.startsWith("RUN CLEAN EXIT")) { leave(last); for (song in songs.values) song.checkedAt = null }
                continue
            }
            val match = line.find(raw.trim()) ?: continue
            val (h, m, s, id, text) = match.destructured
            val now = h.toInt() * 3600 + m.toInt() * 60 + s.toInt()
            last = now
            val about = if (id.isEmpty()) null else song(id)
            addon.find(text)?.let { found ->
                val (name, outcome, title, detail) = found.destructured
                asked += Asked(now, name, outcome, title, detail)
            }
            for ((sign, meaning) in signs) if (sign in text) problem(meaning, about?.title.orEmpty())
            if ("main thread queue delay: " in text) {
                val ms = text.substringAfter("delay: ").substringBefore(' ').toIntOrNull() ?: 0
                if (ms >= 250) problem("The app stood still for a moment (a quarter of a second or more)")
            }
            if (about == null) {
                if ("iOS output rendering paused" in text) playing?.let { rest(it, now) }
                if ("iOS output rendering started" in text) playing?.let { if (it.began == null) it.began = now }
                continue
            }
            resolved.find(text)?.let { found ->
                val (origin, what, title) = found.destructured
                if (title.isNotEmpty()) about.title = title
                about.from = when (origin.lowercase()) { "youtube" -> "YouTube"; "cache" -> "the cache"; "local" -> "a file"; "substitute" -> "an addon"; else -> origin } + " · " + what
                if ("lossless" in what || "FLAC" in what) { about.better = what; about.betterAt = null }
            }
            when {
                text.startsWith("quality-start") -> {
                    begin(about, now)
                    // What the decoder found, where the word before it was a guess.
                    val codec = text.substringAfter("measured_codec=", "").substringBefore(' ')
                    if (codec == "FLAC" || codec == "ALAC") about.better = about.better ?: codec
                }
                "upgraded to " in text -> { about.better = text.substringAfter("upgraded to ").substringBefore(" in place"); about.betterAt = about.began?.let { about.heard + span(it, now) } }
                "joined the blend as " in text -> about.better = text.substringAfter("joined the blend as ")
                "no more swaps" in text || "reverted to YouTube" in text -> about.better = null
                "upgrade refused" in text || "rejected by mixer" in text || "could not be put in" in text -> about.refused = "a copy was found, but could not be joined to the one playing"
                "begins at another place" in text -> about.refused = "the addon's copy begins at another place of the song"
                "said to be lossless" in text -> about.refused = "the addon said lossless, but the file is not"
                "could not be compared" in text -> about.refused = "the addon's file could not be read"
                "audition failed" in text -> about.refused = "the addon's file could not be fetched"
                "lookup timed out" in text -> about.timedOut = true
            }
            identity.find(text)?.let { found ->
                val (same, distance) = found.destructured
                if (same == "true") about.checkedAt = now
                else about.refused = "the addon's copy is another recording (${percent(distance)} different, 17% is the most)"
            }
            audible.find(text)?.let { about.audibleMs = it.groupValues[1].toInt() }
        }
        leave(last)
        titles(log, songs)

        for (song in songs.values) if (song.forgotten)
            problem("A lossless copy was found and checked, and the song still played from YouTube: a fault of the app", song.title.ifEmpty { song.id })
        // Counted from the engine, which hears what the log does not.
        for ((key, meaning) in listOf("callbackUnderruns: " to "The sound broke off because the phone was too busy", "outputXruns: " to "The sound output stuttered")) {
            val count = snapshot.substringAfter(key, "0").takeWhile { it.isDigit() }.toIntOrNull() ?: 0
            if (count > 0) problems[meaning] = Problem(meaning, count)
        }
        val starts = songs.values.mapNotNull { song -> song.audibleMs?.let { it to song } }.sortedBy { it.first }
        val slow = starts.filter { it.first > 3_000 }
        if (slow.isNotEmpty()) problems["Slow start"] = Problem("A song took more than 3 seconds to start", slow.size, slow.map { "${it.second.title.ifEmpty { it.second.id }} ${seconds(it.first)}" }.toMutableList())

        return buildString {
            appendLine("SUMMARY")
            appendLine()
            appendLine("Problems found")
            if (problems.isEmpty()) appendLine("  None.")
            for (one in problems.values.sortedByDescending { it.count }) {
                append("  - ").append(one.text)
                if (one.count > 1) append(" (").append(one.count).append(" times)")
                if (one.last.isNotEmpty()) append(": ").append(one.last.takeLast(6).joinToString(", "))
                appendLine()
            }
            if (unclean > 1) appendLine("  - The app ended ${unclean - 1} times without closing: iOS stopped it, or it crashed")
            appendLine()
            appendLine("Songs played")
            val heard = songs.values.filter { it.heard > 0 }
            if (heard.isEmpty()) appendLine("  None.")
            for (song in heard.takeLast(40)) {
                append("  - ").append(song.title.ifEmpty { song.id }).append(": ")
                val better = song.better
                if (better != null) append("plays ").append(better).append(song.betterAt?.let { " after $it s" }.orEmpty())
                else append("stayed on ").append(song.from.ifEmpty { "YouTube" }).append(". Why: ").append(why(song, asked))
                appendLine()
            }
            appendLine()
            appendLine("Addons")
            if (asked.isEmpty()) appendLine("  None was asked for a song.")
            for ((name, all) in asked.groupBy { it.addon }) {
                // The last word on each song counts; the same one is asked for more than once.
                val answers = all.associateBy { it.title }.values
                val how = answers.groupingBy { meaning(it) }.eachCount().entries.sortedByDescending { it.value }
                appendLine("  - $name: ${answers.size} songs asked for. ${how.joinToString(", ") { "${it.value} ${it.key}" }}")
            }
            if (starts.isNotEmpty()) {
                appendLine()
                appendLine("Songs start in ${seconds(starts[starts.size / 2].first)} usually, ${seconds(starts.last().first)} at the slowest")
            }
        }
    }

    private fun meaning(one: Asked): String = when (one.outcome) {
        "found" -> "found"
        "compressed" -> "only compressed"
        "not_there" -> "not in its catalogue"
        "other_length" -> "of another length"
        "no_audio" -> if (one.detail == "HTTP 404") "listed without a file on its server" else "listed, but gave no audio"
        "unreadable" -> "with a file that could not be read"
        else -> "without an answer"
    }

    private fun why(song: Song, asked: List<Asked>): String {
        song.refused?.let { return it }
        if (song.forgotten) return "a checked copy was ready and was not used, a fault of the app"
        val said = asked.lastOrNull { it.title == song.title && song.title.isNotEmpty() }
        return when {
            said == null && song.timedOut -> "no source answered in time"
            said == null -> if (song.heard < 15) "it was left after ${song.heard} s, before a source had answered" else "no source was asked about it"
            said.outcome == "found" -> if (song.heard < 30) "${said.addon} has it, but the song was left after ${song.heard} s, before its file had arrived" else "${said.addon} has it, but its file did not arrive"
            said.outcome == "not_there" -> "${said.addon} does not have it"
            said.outcome == "other_length" -> "${said.addon} has it only in another length (${said.detail})"
            said.outcome == "no_audio" && said.detail == "HTTP 404" -> "${said.addon} lists it, but its server has no file for it"
            said.outcome == "no_audio" -> "${said.addon} lists it, but gave no audio (${said.detail})"
            said.outcome == "compressed" -> "${said.addon} has it only compressed (${said.detail})"
            said.outcome == "unreadable" -> "${said.addon}'s file could not be read"
            else -> "${said.addon} gave no answer (${said.detail})"
        }
    }

    /** From before the title stood beside the id: it follows in the line that opens the file. */
    private fun titles(log: String, songs: Map<String, Song>) {
        if (songs.values.none { it.title.isEmpty() }) return
        var id = ""
        val opened = Regex("voice opened: title=\"(.*?)\" requested_start")
        for (raw in log.lineSequence()) {
            val now = line.find(raw.trim())?.destructured ?: continue
            if (now.component5().startsWith("quality-start")) id = now.component4()
            val title = opened.find(raw)?.groupValues?.get(1) ?: continue
            songs[id]?.let { if (it.title.isEmpty()) it.title = title }
            id = ""
        }
    }

    /** From one time of day to another, past midnight too. */
    private fun span(from: Int, to: Int): Int = (to - from).let { if (it < 0) it + 86_400 else it }
    private fun seconds(ms: Int): String = "${ms / 1000}.${ms % 1000 / 100} s"
    private fun percent(share: String): String = "${((share.toDoubleOrNull() ?: 0.0) * 100).toInt()}%"
}
