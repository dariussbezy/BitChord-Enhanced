package com.bitchord.app.player

import androidx.compose.runtime.mutableStateMapOf
import com.bitchord.app.data.Secrets
import com.bitchord.app.ui.kit.tr
import com.bitchord.nativecore.AiException
import com.bitchord.nativecore.AiKind
import com.bitchord.nativecore.AiService
import com.bitchord.nativecore.tryAiKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The services in the cloud that lyrics can be written with, by a key of the listener's own. What is
 * sent to them and read from their answers is in the engine; here is who they are and where the keys
 * live, which is the phone's sealed store and nowhere else.
 */
object AiKeys {
    val everyone = listOf(AiKind.GEMINI, AiKind.GROQ, AiKind.OPEN_AI, AiKind.CLAUDE)
    private val kept by lazy { mutableStateMapOf<AiKind, String>().apply { for (kind in everyone) Secrets.get(kind.account)?.takeIf { it.isNotEmpty() }?.let { put(kind, it) } } }

    fun key(kind: AiKind): String = kept[kind].orEmpty()
    fun has(kind: AiKind): Boolean = kind in kept
    fun service(kind: AiKind): AiService? = kept[kind]?.let { AiService(kind, it) }

    fun set(kind: AiKind, key: String) {
        val clean = key.filterNot(Char::isWhitespace)
        if (clean == key(kind)) return
        if (clean.isEmpty()) kept.remove(kind) else kept[kind] = clean
        Secrets.put(kind.account, clean.ifEmpty { null })
        LyricWriting.keysChanged()
    }

    /** Asks the service whether it takes the key, and says what is wrong with it. Costs nothing. */
    suspend fun check(service: AiService): String? = withContext(Dispatchers.IO) {
        try { tryAiKey(service); null } catch (e: AiException) { e.said(service.kind) }
    }
}

val AiKind.id: String get() = when (this) { AiKind.GEMINI -> "gemini"; AiKind.GROQ -> "groq"; AiKind.OPEN_AI -> "openai"; AiKind.CLAUDE -> "claude" }
private val AiKind.account: String get() = "ai_key_$id"
/** Claude reads and does not listen. */
val AiKind.hears: Boolean get() = this != AiKind.CLAUDE
val AiKind.title: String get() = when (this) { AiKind.GEMINI -> "Gemini"; AiKind.GROQ -> "Groq"; AiKind.OPEN_AI -> "ChatGPT"; AiKind.CLAUDE -> "Claude" }
val AiKind.keyPage: String get() = when (this) {
    AiKind.GEMINI -> "https://aistudio.google.com/apikey"
    AiKind.GROQ -> "https://console.groq.com/keys"
    AiKind.OPEN_AI -> "https://platform.openai.com/api-keys"
    AiKind.CLAUDE -> "https://platform.claude.com/settings/keys"
}
val AiKind.about: String get() = tr(when (this) {
    AiKind.GEMINI -> "Google’s models listen to the song twice: once to write it down and once to put right what was misheard. There is a free tier, on which Google may use what is sent to improve its products."
    AiKind.GROQ -> "Runs OpenAI’s Whisper, which hears most languages, in seconds. There is a free tier."
    AiKind.OPEN_AI -> "OpenAI’s models. An API key is billed separately from a ChatGPT subscription."
    AiKind.CLAUDE -> "Claude can’t listen to music. It reads what another service wrote and puts misheard words right. An API key is billed separately from a Claude subscription."
})

/** What went wrong, for the listener. */
fun AiException.said(by: AiKind): String {
    fun with(why: String) = if (why.isEmpty()) "" else "\n" + why
    return when (this) {
        is AiException.Key -> tr("%@ doesn’t accept the key.", by.title)
        is AiException.Limit -> tr("%@ has reached its limit for now, or the account has no credit left.", by.title) + with(why)
        is AiException.Refused -> tr("%@ wouldn’t write this song down.", by.title)
        is AiException.Unreachable -> tr("%@ can’t be reached.", by.title)
        is AiException.Failed -> tr("%@ couldn’t write this song down.", by.title) + with(why)
    }
}
/** It would be the same for the next song. */
val AiException.lasts: Boolean get() = this is AiException.Key || this is AiException.Limit
