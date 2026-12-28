package com.music.bitchord.data.settings

/**
 * The settings seam on Android. The module knows no Android, so the app gives it
 * the two stores: SharedPreferences for settings, and values sealed with a key
 * from the Android Keystore for credentials.
 */
actual object PlatformSettings {
    /** What SharedPreferences offers, by type. `null` for a value that is not there. */
    interface Store {
        fun get(key: String): Any?
        fun put(key: String, value: Any)
    }

    /** Until the app installs its own, and in tests: memory. */
    @Volatile var store: Store = object : Store {
        private val values = java.util.concurrent.ConcurrentHashMap<String, Any>()
        override fun get(key: String) = values[key]
        override fun put(key: String, value: Any) { values[key] = value }
    }

    actual fun getString(key: String, default: String): String = store.get(key) as? String ?: default
    actual fun putString(key: String, value: String) = store.put(key, value)
    actual fun getInt(key: String, default: Int): Int = (store.get(key) as? Number)?.toInt() ?: default
    actual fun putInt(key: String, value: Int) = store.put(key, value)
    actual fun getBoolean(key: String, default: Boolean): Boolean = store.get(key) as? Boolean ?: default
    actual fun putBoolean(key: String, value: Boolean) = store.put(key, value)
    actual fun getFloat(key: String, default: Float): Float = (store.get(key) as? Number)?.toFloat() ?: default
    actual fun putFloat(key: String, value: Float) = store.put(key, value)
    actual fun getLong(key: String, default: Long): Long = (store.get(key) as? Number)?.toLong() ?: default
    actual fun putLong(key: String, value: Long) = store.put(key, value)

    actual fun getSecret(key: String): String? = SecretStoreBridge.get(key)
    actual fun putSecret(key: String, value: String?) = SecretStoreBridge.put(key, value)
    actual fun readSecret(key: String): SecretRead = SecretStoreBridge.read(key)
    actual fun writeSecret(key: String, value: String?): Boolean = SecretStoreBridge.write(key, value)
}

/**
 * Where the app installs the sealed half of the settings store, once at launch.
 */
object SecretStoreBridge {

    interface Impl {
        fun get(key: String): String?
        fun put(key: String, value: String?)
        fun read(key: String): SecretRead = SecretRead(get(key), true)
        fun write(key: String, value: String?): Boolean {
            put(key, value)
            val result = read(key)
            return result.available && result.value == value
        }
    }

    @Volatile
    private var impl: Impl? = null

    fun setImpl(value: Impl?) {
        impl = value
    }

    fun get(key: String): String? = impl?.get(key)
    fun read(key: String): SecretRead = impl?.read(key) ?: SecretRead(null, false)
    fun write(key: String, value: String?): Boolean = impl?.write(key, value) ?: false

    fun put(key: String, value: String?) {
        impl?.put(key, value)
    }
}
