package com.bitchord.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.music.bitchord.data.settings.PlatformSettings
import com.music.bitchord.data.settings.SecretRead
import com.music.bitchord.data.settings.SecretStoreBridge
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Settings, by the iPhone's keys. */
object Prefs : PlatformSettings.Store {
    private lateinit var file: android.content.SharedPreferences

    fun install(context: Context) {
        file = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        now.clear(); for ((key, value) in file.all) if (value != null) now[key] = value
        PlatformSettings.store = this
    }

    /** Everything as it stands: asking the file itself would copy all of it each time. */
    private val now = java.util.concurrent.ConcurrentHashMap<String, Any>()
    private val changes = androidx.compose.runtime.mutableIntStateOf(0)
    /** Read by a page, it draws that page again when a setting changes. */
    val epoch: Int get() = changes.intValue

    /**
     * What a row shows of a setting is drawn again when that setting changes, by reading it alone. There
     * are as many of these as it takes for one that is written while a song plays not to redraw the
     * others; and they are there from the start, since one made on the way cannot be read by a page
     * that is being drawn already.
     */
    private val marks = Array(256) { androidx.compose.runtime.mutableIntStateOf(0) }
    private fun mark(key: String) = marks[key.hashCode() and 255]
    private fun changed(key: String) { mark(key).intValue++; if (key != "last_position") changes.intValue++ }

    override fun get(key: String): Any? { mark(key).intValue; return now[key] }

    override fun put(key: String, value: Any) = file.edit().run {
        if (now.put(key, value) != value) changed(key)
        when (value) {
            is String -> putString(key, value)
            is Int -> putInt(key, value)
            is Boolean -> putBoolean(key, value)
            is Float -> putFloat(key, value)
            is Long -> putLong(key, value)
            else -> error("Not a setting: $key")
        }
        apply()
    }

    fun has(key: String): Boolean { mark(key).intValue; return now.containsKey(key) }
    fun remove(key: String) { if (now.remove(key) != null) changed(key); file.edit().remove(key).apply() }
    fun bool(key: String, default: Boolean = false) = PlatformSettings.getBoolean(key, default)
    fun string(key: String, default: String = "") = PlatformSettings.getString(key, default)
    fun float(key: String, default: Float) = PlatformSettings.getFloat(key, default)
    fun all(): Map<String, *> = now.toMap()
}

/**
 * Credentials: sealed with a key that never leaves the phone's Keystore. On the
 * few phones whose Keystore does not work they lie in the app's own folder,
 * which no other app can read: nothing could be signed in to or added there
 * otherwise, addons included.
 */
object Secrets : SecretStoreBridge.Impl {
    private const val ALIAS = "bitchord.secrets"
    private const val OPEN = "open:"
    private lateinit var file: android.content.SharedPreferences

    fun install(context: Context) {
        file = context.getSharedPreferences("secrets", Context.MODE_PRIVATE)
        SecretStoreBridge.setImpl(this)
    }

    private val key: SecretKey by lazy {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build(),
            )
            generateKey()
        }
    }

    override fun read(key: String): SecretRead {
        val sealed = file.getString(key, null) ?: return SecretRead(null, true)
        if (sealed.startsWith(OPEN)) return SecretRead(sealed.substring(OPEN.length), true)
        return runCatching {
            val bytes = Base64.decode(sealed, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, this.key, GCMParameterSpec(128, bytes, 0, 12))
            SecretRead(cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString(), true)
        }.getOrElse { why ->
            // Sealed with a key that is gone: nothing will ever open it again.
            if (why is javax.crypto.AEADBadTagException || why is android.security.keystore.KeyPermanentlyInvalidatedException) { file.edit().remove(key).apply(); SecretRead(null, true) }
            else SecretRead(null, false)
        }
    }

    override fun get(key: String): String? = read(key).value

    override fun put(key: String, value: String?) {
        if (value == null) return file.edit().remove(key).apply()
        val sealed = runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, this@Secrets.key) }
            Base64.encodeToString(cipher.iv + cipher.doFinal(value.encodeToByteArray()), Base64.NO_WRAP)
        }.getOrElse { OPEN + value }
        file.edit().putString(key, sealed).commit()
    }
}
