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
        PlatformSettings.store = this
    }

    override fun get(key: String): Any? = file.all[key]

    override fun put(key: String, value: Any) = file.edit().run {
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

    fun has(key: String) = file.contains(key)
    fun remove(key: String) = file.edit().remove(key).apply()
    fun bool(key: String, default: Boolean = false) = PlatformSettings.getBoolean(key, default)
    fun string(key: String, default: String = "") = PlatformSettings.getString(key, default)
    fun all(): Map<String, *> = file.all
}

/** Credentials: sealed with a key that never leaves the phone's Keystore. */
object Secrets : SecretStoreBridge.Impl {
    private const val ALIAS = "bitchord.secrets"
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
        return runCatching {
            val bytes = Base64.decode(sealed, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, this.key, GCMParameterSpec(128, bytes, 0, 12))
            SecretRead(cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString(), true)
        }.getOrElse { SecretRead(null, false) }
    }

    override fun get(key: String): String? = read(key).value

    override fun put(key: String, value: String?) {
        if (value == null) return file.edit().remove(key).apply()
        runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, this@Secrets.key) }
            val sealed = cipher.iv + cipher.doFinal(value.encodeToByteArray())
            file.edit().putString(key, Base64.encodeToString(sealed, Base64.NO_WRAP)).commit()
        }
    }
}
