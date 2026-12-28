package com.bitchord.app.data

import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.bitchord.app.App
import com.bitchord.app.ui.kit.tr
import com.music.bitchord.data.settings.PlatformSettings

enum class FeaturePlace(val key: String, private val word: String) {
    Player("player", "Player"), Menu("menu", "Menu"), Off("off", "Off");
    val title: String get() = tr(word)
}

enum class FeatureGroup(val key: String, private val word: String) {
    Song("song", "Song"), Lyrics("lyrics", "Lyrics"), Sound("sound", "Sound"), More("more", "More");
    val title: String get() = tr(word)
}

private val everywhere = listOf(FeaturePlace.Player, FeaturePlace.Menu, FeaturePlace.Off)
private val menuOnly = listOf(FeaturePlace.Menu, FeaturePlace.Off)

/** Every button and menu entry of the player, and where it may stand. */
enum class PlayerFeature(
    val key: String, val group: FeatureGroup, private val word: String, val symbol: String,
    val standard: FeaturePlace, val original: FeaturePlace, private val note: String? = null, val places: List<FeaturePlace> = everywhere,
) {
    Karaoke("karaoke", FeatureGroup.Sound, "Karaoke", "music.mic", FeaturePlace.Off, FeaturePlace.Player, "Turns the voice, drums, bass and the rest up or down"),
    Translate("translate", FeatureGroup.Lyrics, "Translate Lyrics", "character.bubble", FeaturePlace.Off, FeaturePlace.Player),
    Romanize("romanize", FeatureGroup.Lyrics, "Romanize Lyrics", "globe", FeaturePlace.Off, FeaturePlace.Player, "Writes the words in Latin letters"),
    MusicVideo("musicVideo", FeatureGroup.More, "Music Videos", "play.rectangle", FeaturePlace.Off, FeaturePlace.Player),
    ListenTogether("listenTogether", FeatureGroup.More, "Listen Together", "person.2", FeaturePlace.Off, FeaturePlace.Player, "Needs a server of your own"),
    AudioOutput("audioOutput", FeatureGroup.Sound, "Audio Output", "headphones", FeaturePlace.Off, FeaturePlace.Player),
    PlayOn("playOn", FeatureGroup.Sound, "Play On Other Devices", "tv.and.hifispeaker.fill", FeaturePlace.Off, FeaturePlace.Off, "Cast speakers and TVs on your Wi-Fi network"),
    MixWithOthers("mixWithOthers", FeatureGroup.Sound, "Play Alongside Other Apps", "square.2.layers.3d", FeaturePlace.Off, FeaturePlace.Player),
    Quality("quality", FeatureGroup.Sound, "Audio Quality", "waveform", FeaturePlace.Off, FeaturePlace.Player, "Lossless, Dolby Atmos or the codec, between the times"),
    PlayingFrom("playingFrom", FeatureGroup.More, "Playing From", "music.note.house", FeaturePlace.Off, FeaturePlace.Player, "The playlist or the source, over the cover"),
    AudioPipeline("audioPipeline", FeatureGroup.Sound, "Audio Pipeline", "waveform.path.ecg", FeaturePlace.Off, FeaturePlace.Menu),
    Automix("automix", FeatureGroup.Sound, "Automix", "arrow.triangle.merge", FeaturePlace.Off, FeaturePlace.Off),
    AutomixOverview("automixOverview", FeatureGroup.Sound, "Automix Overview", "waveform", FeaturePlace.Off, FeaturePlace.Menu, places = menuOnly),
    SpeedPitch("speedPitch", FeatureGroup.Sound, "Speed & Pitch", "gauge.with.needle", FeaturePlace.Off, FeaturePlace.Menu),
    LyricsSource("lyricsSource", FeatureGroup.Lyrics, "Lyrics Source", "text.badge.checkmark", FeaturePlace.Menu, FeaturePlace.Player),
    LyricsOffset("lyricsOffset", FeatureGroup.Lyrics, "Lyrics Timing", "stopwatch", FeaturePlace.Menu, FeaturePlace.Menu),
    RedoTiming("redoTiming", FeatureGroup.Lyrics, "Redo Word Timing", "arrow.clockwise", FeaturePlace.Menu, FeaturePlace.Menu, "When words light at the wrong time: hears the song again, closer"),
    FloatingLyrics("floatingLyrics", FeatureGroup.Lyrics, "Floating Lyrics", "rectangle.on.rectangle", FeaturePlace.Menu, FeaturePlace.Off),
    ShareLyrics("shareLyrics", FeatureGroup.Lyrics, "Share Lyrics", "quote.bubble", FeaturePlace.Off, FeaturePlace.Menu),
    SleepTimer("sleepTimer", FeatureGroup.More, "Sleep Timer", "moon.zzz", FeaturePlace.Menu, FeaturePlace.Menu),
    BestPart("bestPart", FeatureGroup.More, "Best Part", "flame", FeaturePlace.Off, FeaturePlace.Player, "Jumps to the most replayed moment"),
    Rating("rating", FeatureGroup.Song, "Like, Dislike and Share", "star", FeaturePlace.Menu, FeaturePlace.Menu, places = menuOnly),
    ChangeQuality("changeQuality", FeatureGroup.Sound, "Upgrade or Revert Quality", "sparkles", FeaturePlace.Menu, FeaturePlace.Menu, places = menuOnly),
    PlayNext("playNext", FeatureGroup.Song, "Play Next", "text.line.first.and.arrowtriangle.forward", FeaturePlace.Menu, FeaturePlace.Menu, places = menuOnly),
    AddToQueue("addToQueue", FeatureGroup.Song, "Add to Queue", "text.badge.plus", FeaturePlace.Menu, FeaturePlace.Menu, places = menuOnly),
    Radio("radio", FeatureGroup.Song, "Start Radio", "dot.radiowaves.left.and.right", FeaturePlace.Off, FeaturePlace.Menu),
    AddToPlaylist("addToPlaylist", FeatureGroup.Song, "Add to Playlist", "music.note.list", FeaturePlace.Menu, FeaturePlace.Menu),
    Download("download", FeatureGroup.Song, "Download", "arrow.down.circle", FeaturePlace.Menu, FeaturePlace.Menu, places = menuOnly),
    RemoveFromCache("removeFromCache", FeatureGroup.Song, "Remove from Cache", "trash", FeaturePlace.Off, FeaturePlace.Menu, places = menuOnly),
    OpenAlbum("openAlbum", FeatureGroup.Song, "Open Album", "square.stack", FeaturePlace.Menu, FeaturePlace.Menu, places = menuOnly),
    OpenArtist("openArtist", FeatureGroup.Song, "Open Artist", "music.microphone", FeaturePlace.Menu, FeaturePlace.Menu, places = menuOnly),
    SongInfo("songInfo", FeatureGroup.Song, "Song Info", "info.circle", FeaturePlace.Off, FeaturePlace.Menu),
    TrackLog("trackLog", FeatureGroup.Song, "Track Log", "doc.text.magnifyingglass", FeaturePlace.Off, FeaturePlace.Menu, places = menuOnly);

    val title: String get() = tr(word)
    val detail: String? get() = note?.let { tr(it) }
    val broughtBack: Boolean get() = standard == FeaturePlace.Off
}

enum class ButtonStyle(val key: String, private val word: String) {
    Glass("glass", "Glass"), Bubbles("bubbles", "Bubbles"), Minimal("minimal", "Minimal"), Original("original", "Original");
    val title: String get() = tr(word)
}

enum class PlayerSwitch(val key: String, val standard: Boolean, val ofPresets: Boolean = true) {
    PhoneVolume("phoneVolume", true), DragAnywhere("dragAnywhere", true), ReturnsToPlayer("returnsToPlayer", true), SongsFirst("songsFirst", true),
    Cascade("cascade", true), DotsAhead("dotsAhead", true), FreeJoins("freeJoins", true),
    SpeedsUp("speedsUp", false), QueueModes("queueModes", false), QueueMarks("queueMarks", false), OutputName("outputName", false),
    LyricsCredit("lyricsCredit", false), MiniProgress("miniProgress", false), OriginalKeys("originalKeys", false),
    ExploreTab("exploreTab", true, false), RadioTab("radioTab", true, false), ControlsStay("controlsStay", false, false);

    val original: Boolean get() = !standard
}

/** What the listener made of the player on the Customize page. */
object Look {
    private const val STYLE = "player_button_style"
    private const val ORDER = "player_feature_order"
    private const val GROUPS = "player_menu_groups"

    private val places = mutableStateMapOf<PlayerFeature, FeaturePlace>()
    private val switches = mutableStateMapOf<PlayerSwitch, Boolean>()
    var style by mutableStateOf(ButtonStyle.Glass); private set
    var order by mutableStateOf(PlayerFeature.entries.toList()); private set
    var groups by mutableStateOf(FeatureGroup.entries.toList()); private set
    /** Told of a switch that means something beyond the screen. */
    var onSwitch: (PlayerSwitch) -> Unit = {}

    fun load() {
        for (feature in PlayerFeature.entries) {
            val kept = FeaturePlace.entries.firstOrNull { it.key == Prefs.string("place_" + feature.key) }
            places[feature] = kept?.takeIf { it in feature.places } ?: feature.standard
        }
        for (item in PlayerSwitch.entries) switches[item] = Prefs.bool("customize_" + item.key, item.standard)
        style = ButtonStyle.entries.firstOrNull { it.key == Prefs.string(STYLE) } ?: ButtonStyle.Glass
        order = arranged(Prefs.string(ORDER), PlayerFeature.entries) { it.key }
        groups = arranged(Prefs.string(GROUPS), FeatureGroup.entries) { it.key }
    }

    /** The kept order, with what is new since then after its old neighbour. */
    private fun <T : Any> arranged(stored: String, all: List<T>, key: (T) -> String): List<T> {
        val order = stored.split(',').mapNotNull { word -> all.firstOrNull { key(it) == word } }.distinct().toMutableList()
        all.forEachIndexed { index, item ->
            if (item !in order) order.add(if (index == 0) 0 else order.indexOf(all[index - 1]) + 1, item)
        }
        return order
    }

    fun place(feature: PlayerFeature) = places[feature] ?: feature.standard
    fun on(item: PlayerSwitch) = switches[item] ?: item.standard

    /** Quality, the source and the best part have places of their own on the player. */
    val barFeatures: List<PlayerFeature>
        get() = order.filter { it != PlayerFeature.Quality && it != PlayerFeature.PlayingFrom && it != PlayerFeature.BestPart && place(it) == FeaturePlace.Player }

    fun menuFeatures(group: FeatureGroup) = order.filter { it.group == group && place(it) == FeaturePlace.Menu }

    fun put(feature: PlayerFeature, place: FeaturePlace) {
        places[feature] = place
        Prefs.put("place_" + feature.key, place.key)
    }

    fun set(item: PlayerSwitch, on: Boolean) {
        if (on(item) == on) return
        switches[item] = on
        Prefs.put("customize_" + item.key, on)
        onSwitch(item)
    }

    fun use(style: ButtonStyle) { this.style = style; Prefs.put(STYLE, style.key) }

    fun arrange(features: List<PlayerFeature>) {
        val next = features.iterator()
        order = order.map { if (it in features) next.next() else it }
        Prefs.put(ORDER, order.joinToString(",") { it.key })
    }

    fun arrangeGroups(groups: List<FeatureGroup>) { this.groups = groups; Prefs.put(GROUPS, groups.joinToString(",") { it.key }) }

    val hasOwnOrder: Boolean get() = order != PlayerFeature.entries.toList() || groups != FeatureGroup.entries.toList()
    fun resetOrder() { order = PlayerFeature.entries.toList(); groups = FeatureGroup.entries.toList(); Prefs.remove(ORDER); Prefs.remove(GROUPS) }

    enum class Preset(private val word: String) {
        Clean("Clean"), EverythingInMenu("Everything in the Menu"), Original("Like the Original");
        val title: String get() = tr(word)
        fun place(feature: PlayerFeature) = when (this) {
            Clean -> feature.standard
            EverythingInMenu -> if (FeaturePlace.Menu in feature.places) FeaturePlace.Menu else FeaturePlace.Off
            Original -> feature.original
        }
        fun switch(item: PlayerSwitch) = if (this == Original) item.original else item.standard
    }

    fun apply(preset: Preset) {
        PlayerFeature.entries.forEach { put(it, preset.place(it)) }
        PlayerSwitch.entries.filter { it.ofPresets }.forEach { set(it, preset.switch(it)) }
        use(if (preset == Preset.Original) ButtonStyle.Original else ButtonStyle.Glass)
        resetOrder()
    }

    val preset: Preset?
        get() = if (hasOwnOrder) null else Preset.entries.firstOrNull { preset ->
            PlayerFeature.entries.all { place(it) == preset.place(it) } && PlayerSwitch.entries.filter { it.ofPresets }.all { on(it) == preset.switch(it) }
        }
}

enum class Haptic { Tick, Tap, Select, ToggleOn, ToggleOff, SkipNext, SkipPrevious, Resume, Pause, Expand }

/** Short knocks under the finger; the listener says for what and how hard. */
object Haptics {
    enum class Kind(val key: String, private val word: String, private val note: String, val example: Haptic) {
        Transport("transport", "Play and Pause", "On the player and the small player", Haptic.Resume),
        Skips("skips", "Next and Back", "Swipes on the small player included", Haptic.SkipNext),
        Buttons("buttons", "Buttons and Switches", "Shuffle, repeat, AutoMix and the rest", Haptic.ToggleOn),
        Lists("lists", "Lyrics and Opening Pages", "Choosing a line, opening the player", Haptic.Select);
        val title: String get() = tr(word)
        val detail: String get() = tr(note)
    }

    private fun kind(haptic: Haptic) = when (haptic) {
        Haptic.Resume, Haptic.Pause -> Kind.Transport
        Haptic.SkipNext, Haptic.SkipPrevious -> Kind.Skips
        Haptic.Tap, Haptic.ToggleOn, Haptic.ToggleOff -> Kind.Buttons
        Haptic.Tick, Haptic.Select, Haptic.Expand -> Kind.Lists
    }

    var enabled: Boolean
        get() = Prefs.bool("haptic_feedback_enabled", true)
        set(value) = Prefs.put("haptic_feedback_enabled", value)
    var strength: Float
        get() = PlatformSettings.getFloat("haptics_strength", 0.6f).coerceIn(0.2f, 1f)
        set(value) = Prefs.put("haptics_strength", value)
    fun plays(kind: Kind) = Prefs.bool("haptics_" + kind.key, true)
    fun set(kind: Kind, on: Boolean) = Prefs.put("haptics_" + kind.key, on)

    private val motor: Vibrator? by lazy {
        val app = App.instance
        if (Build.VERSION.SDK_INT >= 31) app.getSystemService(VibratorManager::class.java)?.defaultVibrator
        else @Suppress("DEPRECATION") app.getSystemService(Vibrator::class.java)
    }

    fun play(haptic: Haptic) {
        if (!enabled || !plays(kind(haptic))) return
        val motor = motor?.takeIf { it.hasVibrator() } ?: return
        val share = when (haptic) {
            Haptic.Tick -> 0.5f
            Haptic.Tap -> 0.7f
            Haptic.ToggleOff, Haptic.Pause -> 0.8f
            else -> 1f
        }
        val force = (0.35f + strength * share * 0.75f).coerceAtMost(1f)
        val sharp = haptic == Haptic.SkipNext || haptic == Haptic.SkipPrevious
        runCatching {
            if (Build.VERSION.SDK_INT >= 30) {
                val kind = when {
                    haptic == Haptic.Tick -> VibrationEffect.Composition.PRIMITIVE_TICK
                    sharp || share < 1f -> VibrationEffect.Composition.PRIMITIVE_CLICK
                    else -> VibrationEffect.Composition.PRIMITIVE_CLICK
                }
                if (motor.areAllPrimitivesSupported(kind)) {
                    motor.vibrate(VibrationEffect.startComposition().addPrimitive(kind, force).compose())
                    return
                }
            }
            if (Build.VERSION.SDK_INT >= 29) {
                motor.vibrate(VibrationEffect.createPredefined(
                    if (force > 0.95f) VibrationEffect.EFFECT_HEAVY_CLICK else if (force > 0.6f) VibrationEffect.EFFECT_CLICK else VibrationEffect.EFFECT_TICK))
            } else motor.vibrate(VibrationEffect.createOneShot(12, if (motor.hasAmplitudeControl()) (force * 255).toInt().coerceAtLeast(1) else VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }
}
