package com.bitchord.app.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.bitchord.app.App
import com.bitchord.app.data.Prefs
import com.bitchord.app.ui.kit.tr
import com.bitchord.nativecore.ClarityPreset
import com.bitchord.nativecore.ClarityTuning
import com.bitchord.nativecore.LoudnessMode
import com.bitchord.nativecore.PlayerEngine
import com.bitchord.nativecore.SoundMode
import com.music.bitchord.data.settings.PlatformSettings
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The equalizer's ten filters: seven by hand, three behind the tone pad. */
object Equalizer {
    val bandsHz = listOf(60, 150, 400, 1_000, 2_500, 6_000, 14_000)
    const val RANGE = 12f
    const val STEPS = 5
    private const val DB_PER_STEP = 1.2f

    var enabled: Boolean get() = Prefs.bool("equalizer_enabled"); set(v) = Prefs.put("equalizer_enabled", v)
    var byHand: Boolean get() = Prefs.string("equalizer_mode", "Dynamic") != "Dynamic"; set(v) = Prefs.put("equalizer_mode", if (v) "Manual" else "Dynamic")
    var bands: List<Float>
        get() = Prefs.string("equalizer_bands").split(',').mapNotNull { it.toFloatOrNull() }.takeIf { it.size == 7 } ?: List(7) { 0f }
        set(v) = Prefs.put("equalizer_bands", v.joinToString(","))
    var toneX: Int get() = PlatformSettings.getInt("equalizer_tone_x", 0); set(v) = Prefs.put("equalizer_tone_x", v)
    var toneY: Int get() = PlatformSettings.getInt("equalizer_tone_y", 0); set(v) = Prefs.put("equalizer_tone_y", v)
    var focused: Boolean get() = Prefs.bool("equalizer_focused"); set(v) = Prefs.put("equalizer_focused", v)
    var balance: Float get() = PlatformSettings.getFloat("equalizer_balance", 0f); set(v) = Prefs.put("equalizer_balance", v)

    fun apply(engine: PlayerEngine? = Player.engine) {
        val gains = MutableList(10) { 0f }
        val qs = MutableList(10) { 0.707f }
        if (byHand) bands.forEachIndexed { i, db -> gains[i] = db.coerceIn(-RANGE, RANGE); qs[i] = 1f }
        else {
            val tilt = toneX.coerceIn(-STEPS, STEPS) * DB_PER_STEP
            gains[7] = -tilt; gains[9] = tilt; gains[8] = toneY.coerceIn(-STEPS, STEPS) * DB_PER_STEP
            qs[7] = if (focused) 0.9f else 0.5f; qs[9] = qs[7]; qs[8] = if (focused) 2.2f else 0.7f
        }
        runCatching { engine?.setEqTuning(enabled, gains, qs, balance) }
    }
}

/** How the music sounds: what the Sound settings say, told to the engine. */
object Sound {
    val startFade: Double
        get() = if (!Prefs.bool("start_fade", true)) 0.0 else (Prefs.get("start_fade_seconds") as? Number)?.toDouble()?.coerceIn(0.2, 5.0) ?: 0.8

    val loudness: LoudnessMode
        get() = when (Prefs.string("loudness_mode", if (Prefs.bool("loudness_normalization", true)) "TRACK" else "OFF")) {
            "ALBUM" -> LoudnessMode.ALBUM
            "TRACK" -> LoudnessMode.TRACK
            else -> LoudnessMode.OFF
        }
    private val loudnessHere: LoudnessMode get() = if (Route.speaker && Prefs.bool("loudness_off_on_speaker", true)) LoudnessMode.OFF else loudness

    fun applyAll(engine: PlayerEngine) {
        applyMode(engine)
        runCatching { engine.setLoudnessMode(loudnessHere) }
        Equalizer.apply(engine)
        runCatching { engine.setSpatialEnabled(Prefs.bool("spatial_audio")) }
        Route.tell(engine)
    }

    fun applyMode(engine: PlayerEngine? = Player.engine) {
        runCatching {
            engine?.setSoundMode(when (Prefs.string("sound_mode", "TRANSPARENT")) { "ENHANCED" -> SoundMode.ENHANCED; "DYNAMIC" -> SoundMode.DYNAMIC; else -> SoundMode.TRANSPARENT })
            val preset = when (Prefs.string("clarity_preset", "REFERENCE")) { "SPEAKER" -> ClarityPreset.SPEAKER; "HEADPHONE" -> ClarityPreset.HEADPHONE; "DAC" -> ClarityPreset.DAC; else -> ClarityPreset.REFERENCE }
            engine?.setClarityTuning(ClarityTuning(preset, PlatformSettings.getFloat("clarity_wet", 1f), List(8) { 0f }))
        }
    }

    fun changeLoudness(mode: LoudnessMode) {
        Prefs.put("loudness_mode", mode.name)
        Prefs.put("loudness_normalization", mode != LoudnessMode.OFF)
        runCatching { Player.engine?.setLoudnessMode(loudnessHere) }
    }

    internal fun songStarted(engine: PlayerEngine?) { runCatching { engine?.setLoudnessMode(loudnessHere) } }
    internal fun routeChanged() { runCatching { Player.engine?.setLoudnessMode(loudnessHere) }; Player.engine?.let(Route::tell) }
}

/** What the music comes out of. */
object Route {
    var name by mutableStateOf(""); private set
    var symbol by mutableStateOf("speaker.wave.2.fill"); private set
    var bluetooth by mutableStateOf(false); private set
    var speaker by mutableStateOf(true); private set
    /** Tells one headset from another: each may have a lyrics timing of its own. */
    var key by mutableStateOf("speaker"); private set
    private lateinit var manager: AudioManager

    private val wireless = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER)
    private val wired = setOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE)

    fun start(context: Context) {
        manager = context.getSystemService(AudioManager::class.java)
        look()
        manager.registerAudioDeviceCallback(object : AudioDeviceCallback() {
            private var first = true
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
                look()
                if (!first && added.any { it.isSink && it.type in wireless }) Player.scope.launch { delay(800); Player.bluetoothArrived() }
                first = false
            }
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = look()
        }, Handler(Looper.getMainLooper()))
    }

    val outputs: List<AudioDeviceInfo> get() = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { it.type in wireless || it.type in wired || it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }

    private fun look() {
        val all = outputs
        val now = all.firstOrNull { it.type in wireless } ?: all.firstOrNull { it.type in wired }
        bluetooth = now != null && now.type in wireless
        speaker = now == null
        name = now?.productName?.toString()?.takeIf { it.isNotBlank() } ?: tr("Phone Speaker")
        symbol = if (now == null) "speaker.wave.2.fill" else if (now.type == AudioDeviceInfo.TYPE_BLE_SPEAKER) "hifispeaker.fill" else "headphones"
        key = if (now == null) "speaker" else if (bluetooth) "bt:$name" else "wired"
        Sound.routeChanged()
    }

    /** How late this kind of output usually is, and how late it may say it is and be believed. A phone's own speaker often holds a fifth of a second. */
    fun tell(engine: PlayerEngine) {
        val known = (Prefs.get("$HOLDS$key") as? Int)?.div(1000.0)
        if (bluetooth) engine.setRouteDelay(known ?: 0.18, 0.8) else engine.setRouteDelay(known ?: 0.1, 0.6)
    }

    /** What this output turned out to hold, so that the next song is right from its first word: the phone itself only knows after a while. */
    fun remember(delay: Double) {
        val ms = (delay * 1000).toInt()
        if (ms in 1..800 && kotlin.math.abs(ms - ((Prefs.get("$HOLDS$key") as? Int) ?: 0)) > 8) Prefs.put("$HOLDS$key", ms)
    }
    private const val HOLDS = "output_holds:"
}

/** The right to be heard: Android gives it to one app at a time. */
object Focus {
    private lateinit var manager: AudioManager
    private var held = false
    private var lent = false
    private val handler = Handler(Looper.getMainLooper())

    private val listener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> { Player.duck(false); if (lent) { lent = false; Player.interruptionEnded() } }
            AudioManager.AUDIOFOCUS_LOSS -> { held = false; lent = false; Player.pause(PauseCause.User) }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> { lent = Player.isPlaying || Player.isBuffering; Player.pause(PauseCause.Interruption) }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> Player.duck(true)
        }
    }
    private val request: AudioFocusRequest by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build(),
        ).setOnAudioFocusChangeListener(listener, handler).setWillPauseWhenDucked(false).build()
    }

    fun start(context: Context) {
        manager = context.getSystemService(AudioManager::class.java)
        // Headphones pulled out: not on through the speaker.
        val unplugged = object : BroadcastReceiver() { override fun onReceive(context: Context, intent: Intent) = Player.pause(PauseCause.RouteLost) }
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(unplugged, filter, Context.RECEIVER_NOT_EXPORTED) else context.registerReceiver(unplugged, filter)
    }

    fun want(): Boolean {
        if (!::manager.isInitialized) return true
        lent = false
        if (Player.mixesWithOthers) { release(); return true }
        if (held) return true
        held = manager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (!held) Player.lastError = tr("Another app is using the sound right now.")
        return held
    }

    fun release() {
        if (!held) return
        held = false
        manager.abandonAudioFocusRequest(request)
    }
}

/** The phone's own volume, which the player's slider moves. */
object PhoneVolume {
    private lateinit var manager: AudioManager
    var level by mutableFloatStateOf(0.5f); private set
    private var asked = -1

    fun start(context: Context) {
        manager = context.getSystemService(AudioManager::class.java)
        look()
        val changed = object : BroadcastReceiver() { override fun onReceive(context: Context, intent: Intent) = look() }
        val filter = IntentFilter("android.media.VOLUME_CHANGED_ACTION")
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(changed, filter, Context.RECEIVER_EXPORTED) else context.registerReceiver(changed, filter)
    }

    private val most get() = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)

    private fun look() {
        val now = manager.getStreamVolume(AudioManager.STREAM_MUSIC)
        // What the finger asked for is finer than the phone's steps: it stays where it was put.
        if (now != asked) { asked = now; level = now / most.toFloat() }
    }

    fun set(value: Float) {
        level = value.coerceIn(0f, 1f)
        val step = Math.round(level * most)
        if (step == asked) return
        asked = step
        runCatching { manager.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0) }
    }
}

object Power {
    private val manager by lazy { App.instance.getSystemService(PowerManager::class.java) }
    val low: Boolean get() = manager?.isPowerSaveMode == true
    val hot: Boolean get() = Build.VERSION.SDK_INT >= 29 && (manager?.currentThermalStatus ?: 0) >= PowerManager.THERMAL_STATUS_SEVERE
}
