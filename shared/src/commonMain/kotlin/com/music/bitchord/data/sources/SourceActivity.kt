package com.music.bitchord.data.sources

import com.music.bitchord.data.DebugLog
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * What each source last had to say about a song.
 *
 * That an addon answers is not that it helps: it may not hold the song, hold
 * another cut of it, or name a file nobody can open. All of that ended the same
 * way, with YouTube playing on and not a word about why.
 */
object SourceActivity {
    enum class Outcome { FOUND, COMPRESSED, NOT_THERE, OTHER_LENGTH, NO_AUDIO, UNREADABLE, FAILED }

    /** [detail] is the copy's format, or the reason in the source's own words. */
    data class Note(val outcome: Outcome, val title: String, val detail: String = "")

    fun interface Listener { fun onLine(line: String) }

    private val notes = MutableStateFlow<Map<String, Note>>(emptyMap())
    val last: StateFlow<Map<String, Note>> = notes
    private val listener = MutableStateFlow<Listener?>(null)

    /** Where the lines go, for a report the listener can send. */
    fun listen(to: Listener?) { listener.value = to }

    internal fun note(source: MusicSource, note: Note) {
        val clean = note.copy(detail = DebugLog.sanitize(note.detail))
        notes.update { it + (source.configId to clean) }
        if (source.kind == SourceKind.ADDON) listener.value?.onLine("addon ${source.displayName}: ${clean.outcome.name.lowercase()} \"${clean.title}\" ${clean.detail}".trimEnd())
    }

    /** Why a question went unanswered, carried up to whoever asked it: a source answers "nothing" for that too. */
    internal class Trouble : AbstractCoroutineContextElement(Key) {
        var said: String? = null
        var missed = false
        companion object Key : CoroutineContext.Key<Trouble> {
            suspend fun note(reason: String?) { currentCoroutineContext()[Key]?.said = reason?.ifBlank { null } ?: "No answer" }
            suspend fun miss() { currentCoroutineContext()[Key]?.missed = true }
        }
    }
}
