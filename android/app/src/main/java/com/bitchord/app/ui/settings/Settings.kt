package com.bitchord.app.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.bitchord.app.data.Auth
import com.bitchord.app.data.Haptics
import com.bitchord.app.data.Look
import com.bitchord.app.data.MusicLanguages
import com.bitchord.app.data.PlayerSwitch
import com.bitchord.app.data.Prefs
import com.bitchord.app.data.Secrets
import com.bitchord.app.player.Dolby
import com.bitchord.app.player.Equalizer
import com.bitchord.app.player.LyricWriting
import com.bitchord.app.player.LyricsTiming
import com.bitchord.app.player.Models
import com.bitchord.app.player.MovingCovers
import com.bitchord.app.player.MusicVideo
import com.bitchord.app.player.Player
import com.bitchord.app.player.Sound
import com.bitchord.app.player.StreamCache
import com.bitchord.app.ui.kit.Alerts
import com.bitchord.app.ui.kit.LocalReduceMotion
import com.bitchord.app.ui.kit.Motion
import com.bitchord.app.ui.kit.Pictures
import com.bitchord.app.ui.kit.RoundButton
import com.bitchord.app.ui.kit.SymbolIcon
import com.bitchord.app.ui.kit.Text
import com.bitchord.app.ui.kit.Toast
import com.bitchord.app.ui.kit.Type
import com.bitchord.app.ui.kit.bold
import com.bitchord.app.ui.kit.colors
import com.bitchord.app.ui.kit.systemBottom
import com.bitchord.app.ui.kit.tap
import com.bitchord.app.ui.kit.tr
import com.bitchord.app.ui.pages.Avatar
import com.bitchord.app.ui.pages.SearchBox
import com.bitchord.app.ui.player.PlayerSheets
import com.bitchord.app.ui.player.WritingRows
import com.bitchord.app.ui.root.Actions
import com.bitchord.app.ui.root.Appearance
import com.bitchord.app.ui.root.ListPage
import com.bitchord.app.ui.root.LocalFoot
import com.bitchord.app.ui.root.LocalStack
import com.bitchord.app.ui.root.Navigation
import com.bitchord.app.ui.root.Pages
import com.bitchord.app.ui.root.StackView
import com.bitchord.app.ui.welcome.CustomizeEntry
import com.bitchord.app.ui.welcome.enhancedTint
import com.bitchord.nativecore.LoudnessMode
import com.music.bitchord.data.settings.AppSettings
import kotlinx.coroutines.launch

/** Rows as they are written down: each with the words it is found by. */
class RowList(private val query: String, private val page: String) {
    class Group(val header: String?, val footer: String?) { val rows = ArrayList<@Composable () -> Unit>() }
    val groups = ArrayList<Group>()
    private var open: Group? = null
    fun group(header: String? = null, footer: String? = null) { open = Group(header, footer) }
    fun row(title: String, vararg words: String, shown: Boolean = true, content: @Composable () -> Unit) {
        if (!shown) return
        if (query.isNotEmpty() && query.lowercase().split(' ').any { word -> word.isNotEmpty() && (listOf(page, title, tr(title)) + words).none { it.contains(word, true) } }) return
        val group = open ?: Group(null, null).also { open = it }
        if (group !in groups) groups += group
        group.rows += content
    }
    /** A setting that is only kept, on or off. */
    fun switch(key: String, title: String, detail: String? = null, default: Boolean = false, vararg words: String, shown: Boolean = true, enabled: Boolean = true, inverted: Boolean = false, after: (Boolean) -> Unit = {}) = row(title, *words, shown = shown) {
        Prefs.epoch; ToggleRow(tr(title), Prefs.bool(key, default) != inverted, detail?.let { tr(it) }, enabled = enabled) { val value = it != inverted; Prefs.put(key, value); after(value) }
    }
    fun choice(key: String, title: String, choices: List<Pair<String, String>>, default: String, vararg words: String, shown: Boolean = true, after: (String) -> Unit = {}) = row(title, *words, shown = shown) {
        Prefs.epoch; ChoiceRow(tr(title), choices.map { it.first to tr(it.second) }, Prefs.string(key, default)) { Prefs.put(key, it); after(it) }
    }
}

enum class SettingsPage(private val word: String, val symbol: String) {
    Account("Accounts", "person.crop.circle"), Customize("Customize", "wand.and.stars"),
    General("General", "gearshape"), Appearance("Appearance", "paintbrush"), NowPlaying("Now Playing", "opticaldisc"),
    Sources("Addons & Sources", "square.stack.3d.up"), Audio("Audio", "hifispeaker"), Playback("Playback", "play.circle"), Transitions("Transitions", "arrow.triangle.merge"), Lyrics("Lyrics", "quote.bubble"),
    Downloads("Downloads & Storage", "arrow.down.circle"), Backup("Backup", "clock.arrow.circlepath"),
    Diagnostics("Diagnostics", "stethoscope"), About("About", "info.circle");
    val title: String get() = tr(word)
    companion object { val grouped = listOf(listOf(General, Appearance, NowPlaying), listOf(Sources, Audio, Playback, Transitions, Lyrics), listOf(Downloads, Backup), listOf(Diagnostics, About)) }
}

/** Settings, over everything but the player. */
@Composable
fun SettingsOver() {
    val still = LocalReduceMotion.current
    AnimatedVisibility(Navigation.settings, enter = slideInVertically(if (still) Motion.easeOut(0.1) else Motion.spring(0.44, 0.96)) { it }, exit = slideOutVertically(Motion.spring(0.38, 1.0)) { it }) {
        CompositionLocalProvider(LocalFoot provides systemBottom()) {
            Box(Modifier.fillMaxSize().background(colors.groupedBackground)) {
                BackHandler(!Navigation.player && Navigation.settingsStack.pages.isEmpty()) { Navigation.settings = false }
                StackView(Navigation.settingsStack, true) { FirstPage() }
            }
        }
    }
}

@Composable
private fun FirstPage() {
    var words by remember { mutableStateOf("") }; val stack = LocalStack.current
    LaunchedEffect(Unit) { Updates.look() }
    ListPage(tr("Settings"), trailing = { RoundButton("xmark", tr("Close"), { Navigation.settings = false }) }, ground = colors.groupedBackground) {
        item("search") { SearchBox(words, tr("Search"), Modifier.padding(horizontal = 16.dp).padding(bottom = 18.dp)) { words = it } }
        if (words.isBlank()) {
            item("top") {
                Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(24.dp)) {
                    Section { Row(Modifier.fillMaxWidth().tap { stack?.push { SettingsPageView(SettingsPage.Account) } }.padding(16.dp, 13.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                        if (Auth.signedIn) { Avatar(Auth.accountPhotoUrl, Auth.accountName.orEmpty(), 44.dp); Column(Modifier.weight(1f)) { Text(Auth.accountName ?: tr("Signed In"), Type.headline, lines = 1); Text(tr("YouTube Music, scrobbling"), Type.footnote, colors.secondary) } }
                        else { Box(Modifier.width(26.dp), contentAlignment = Alignment.Center) { SymbolIcon("person.crop.circle", 20.dp, tint = colors.accent) }; Text(tr("Accounts"), Type.body, modifier = Modifier.weight(1f)) }
                        SymbolIcon("chevron.forward", 13.dp, tint = colors.tertiary)
                    } }
                    Section { Row(Modifier.fillMaxWidth().background(Brush.linearGradient(enhancedTint.map { it.copy(alpha = 0.16f) })).tap { stack?.push { CustomizePage() } }.padding(16.dp, 14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                        CustomizeEntry(Modifier.weight(1f))
                        SymbolIcon("chevron.forward", 13.dp, tint = colors.tertiary)
                    } }
                    Section { UpdateRow() }
                    for (group in SettingsPage.grouped) Section { for (page in group) LinkRow(page.title, symbol = page.symbol) { stack?.push { SettingsPageView(page) } } }
                }
            }
        } else item("found") {
            Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(24.dp)) {
                val found = SettingsPage.entries.map { it to rowsOf(it, words.trim()) }.filter { it.second.isNotEmpty() }
                if (found.isEmpty()) com.bitchord.app.ui.kit.EmptyState("magnifyingglass", tr("No results"), tr("Nothing found for “%@”.", words))
                for ((page, groups) in found) Section(page.title) { for (group in groups) for (row in group.rows) row() }
            }
        }
    }
}

@Composable
fun SettingsForm(title: String, trailing: (@Composable androidx.compose.foundation.layout.RowScope.() -> Unit)? = null, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) = ListPage(title, large = false, trailing = trailing, ground = colors.groupedBackground, titleShown = { true }) {
    item { Column(Modifier.padding(horizontal = 16.dp).padding(top = 10.dp, bottom = 30.dp), Arrangement.spacedBy(24.dp), content = content) }
}

@Composable
fun SettingsPageView(page: SettingsPage) = when (page) {
    SettingsPage.Account -> AccountsPage()
    SettingsPage.Customize -> CustomizePage()
    SettingsPage.Sources -> SourcesPage()
    else -> SettingsForm(page.title) { Prefs.epoch; for (group in rowsOf(page, "")) Section(group.header, group.footer) { for (row in group.rows) row() } }
}

private fun open(page: @Composable () -> Unit) = Navigation.settingsStack.push(page)
private fun percent(value: Float) = "${Math.round(value * 100)}%"
private val streamQualities = listOf("LOW" to "Low", "MEDIUM" to "Medium", "HIGH" to "High", "LOSSLESS" to "Highest Available")

private fun rowsOf(page: SettingsPage, query: String): List<RowList.Group> = RowList(query, page.title).apply {
    val enhanced = Prefs.string("sound_mode", "TRANSPARENT") == "ENHANCED"
    when (page) {
        SettingsPage.Account -> row("Accounts", "sign in", "sign out", "google", "youtube music", "channel", "scrobbling", "last.fm", "listenbrainz") { LinkRow(tr("Accounts")) { open { AccountsPage() } } }
        SettingsPage.Customize -> row("Customize", "buttons", "menu", "player", "clean", "original", "tabs", "order") { LinkRow(tr("Customize")) { open { CustomizePage() } } }
        SettingsPage.Sources -> row("Addons & Sources", "add-on", "plugin", "addon", "server", "priority", "proxy", "jiosaavn", "track length") { LinkRow(tr("Addons & Sources")) { open { SourcesPage() } } }

        SettingsPage.General -> {
            group(tr("Languages"), tr("Songs in your music languages come up a little higher when you search."))
            row("Language", "app language", "locale") {
                val codes = listOf("", "en", "es", "fr", "de", "pt", "hi", "ja", "ko", "zh-Hans")
                ChoiceRow(tr("Language"), codes.map { it to if (it.isEmpty()) tr("System") else java.util.Locale.forLanguageTag(it).run { getDisplayName(this).replaceFirstChar(Char::titlecase) } }, Prefs.string("app_language")) { Prefs.put("app_language", it); com.bitchord.app.ui.kit.Strings.load(com.bitchord.app.App.instance, it); Appearance.epoch++ }
            }
            row("Music Languages", "search", "native language", "songs", "order") { LinkRow(tr("Music Languages"), MusicLanguages.chosen.take(2).joinToString(", ") { MusicLanguages.name(it) }) { open { MusicLanguagesPage() } } }
            group(tr("Feel"))
            row("Haptic Feedback", "vibration", "touch", "strength") { LinkRow(tr("Haptic Feedback"), tr(if (Haptics.enabled) "On" else "Off")) { open { HapticsPage() } } }
            switch("keep_screen_on", "Keep Screen Awake", "While the player is open", false, "sleep", "display")
        }
        SettingsPage.Appearance -> {
            group(tr("App Icon"), tr("The home screen shows the new icon once you leave BitChord."))
            row("App Icon", "alternate icon", "home screen", "monochrome", "glass") { IconRow() }
            group()
            choice("theme_mode", "Appearance", listOf("system" to "System", "light" to "Light", "dark" to "Dark"), "dark", "theme", "dark mode") { Appearance.epoch++ }
            group(tr("Effects"))
            switch("reduce_animation", "Reduce Motion", "Keeps the player background still", false, "animation") { Appearance.epoch++ }
            switch("reduce_dynamic_blur", "Reduce Transparency", "Uses solid colors in place of glass", false, "glass", "blur", "battery") { Appearance.epoch++ }
            group(tr("Artist Pages"))
            switch("disable_artist_video", "Artist Videos", "Plays a looping video at the top of an artist’s page", false, "artist", "motion", "loop", "photo", shown = Prefs.bool("animated_canvas", true), inverted = true)
        }
        SettingsPage.NowPlaying -> {
            group(tr("Artwork"))
            switch("full_bleed_artwork", "Full-Screen Cover Art", null, true, "sleeve", "edge")
            val moving = Prefs.bool("animated_canvas", true)
            switch("animated_canvas", "Animated Cover Art", null, true, "canvas", "motion", "video", "loop") { AppSettings.setAnimatedCanvas(it); MovingCovers.again() }
            switch("canvas_over_cellular", "Animate over Cellular", null, false, "canvas", "hotspot", "mobile data", shown = moving) { AppSettings.setCanvasOverCellular(it); MovingCovers.again() }
            row("Spotify Canvas", "sp_dc", "cookie", "motion art", shown = moving) { LinkRow("Spotify Canvas", tr(if (Secrets.get("spotify_spdc_token").isNullOrEmpty()) "Not Set Up" else "On")) { open { SpotifyCanvasPage() } } }
            group(tr("Show in Player"))
            switch("hide_volume_bar", "Volume Slider", null, false, "hide volume bar", inverted = true)
            group()
            row("Track Time", "total duration", "remaining") { ChoiceRow(tr("Track Time"), listOf(false to tr("Time Remaining"), true to tr("Total Length")), Prefs.bool("show_total_duration")) { Prefs.put("show_total_duration", it) } }
        }
        SettingsPage.Audio -> {
            group(tr("Quality"), tr("Highest Available plays lossless when a source has it."))
            choice("audio_quality_wifi", "Wi-Fi Streaming", streamQualities, "LOSSLESS", "quality", "lossless", "bitrate") { AppSettings.setAudioQualityWifi(it) }
            choice("audio_quality_cellular", "Mobile Data Streaming", streamQualities, "LOSSLESS", "quality", "cellular", "data saver") { AppSettings.setAudioQualityCellular(it) }
            choice("ytm_codec_preference", "YouTube Music Codec", listOf("AUTO" to "Automatic", "OPUS" to "Opus", "AAC" to "AAC"), "AUTO", "format")
            group(tr("Sound"), if (enhanced) null else tr("The equalizer and spatial effect need the Enhanced sound mode."))
            row("Sound Mode", "transparent", "enhanced", "dynamic", "clarity") { LinkRow(tr("Sound Mode"), tr(modeName(Prefs.string("sound_mode", "TRANSPARENT")))) { open { SoundModePage() } } }
            row("Equalizer", "eq", "bands", "bass", "treble", "balance") { LinkRow(tr("Equalizer"), tr(if (Equalizer.enabled) "On" else "Off")) { open { EqualizerPage() } } }
            row("Loudness Normalization", "volume", "level", "replaygain") { ChoiceRow(tr("Loudness Normalization"), listOf(LoudnessMode.OFF to tr("Off"), LoudnessMode.TRACK to tr("By Track"), LoudnessMode.ALBUM to tr("By Album")), Sound.loudness) { Sound.changeLoudness(it) } }
            switch("loudness_off_on_speaker", "Normalize on Built-In Speaker", null, true, "loudness", shown = Sound.loudness != LoudnessMode.OFF, inverted = true) { Sound.changeLoudness(Sound.loudness) }
            switch("spatial_audio", "Spatial Effect", "Widens stereo", false, "stereo", "widening", enabled = enhanced) { on -> runCatching { Player.engine?.setSpatialEnabled(on) } }
            row("Dolby Atmos", "surround", "immersive") { Prefs.epoch; ToggleRow("Dolby Atmos", Dolby.available && Prefs.bool("dolby_atmos", true), if (Dolby.available) null else tr("Not supported on this device"), enabled = Dolby.available) { AppSettings.setDolbyAtmos(it) } }
            group(tr("Output"))
            row("Audio Output", "bluetooth", "speaker", "headphones") { ButtonRow(tr("Audio Output…")) { PlayerSheets.output() } }
            row("Audio Pipeline", "decoder", "format", "sample rate") { ButtonRow(tr("Show Audio Pipeline…")) { PlayerSheets.pipeline() } }
        }
        SettingsPage.Playback -> {
            group(tr("Play and Resume"))
            switch("start_fade", "Fade In", "Music comes up softly when you press Play or resume", true, "soft start", "volume")
            row("Fade In Length", "seconds", shown = Prefs.bool("start_fade", true)) { val now = Sound.startFade.toFloat(); SliderRow(tr("Length"), now, 0.2f..5f, "%.1f s".format(now), 0.1f) { Prefs.put("start_fade_seconds", it) } }
            switch("autoplay_on_bluetooth", "Auto-play on Bluetooth", "Resumes playback when Bluetooth headphones or a speaker connect, unless you paused it yourself. While BitChord is open or in the background.", false, "headphones", "connect")
            row("Playback Speed", "tempo", "slow", "fast") { SliderRow(tr("Playback Speed"), Player.speed.toFloat(), 0.5f..2f, "%.2f×".format(Player.speed), 0.05f) { Player.changeSpeed(Math.round(it * 20) / 20.0) } }
            group(tr("Queue"))
            row("Swipe a Song to", "play next", "gesture") { ChoiceRow(tr("Swipe a Song to"), listOf(true to tr("Play Next"), false to tr("Play Last")), Prefs.bool("swipe_to_play_next")) { Prefs.put("swipe_to_play_next", it) } }
            switch("dont_repeat_suggestions", "Avoid Repeats", "Suggestions skip songs you just heard", false, "autoplay", "duplicate") { AppSettings.setDontRepeatSuggestions(it) }
            switch("show_queue_history", "Show Queue History", null, false, "played songs")
            group(tr("Silence and Talking"), if (enhanced) null else tr("Shorten Pauses needs the Enhanced sound mode."))
            switch("skip_silence", "Shorten Pauses", null, false, "dead air", "gaps", enabled = enhanced) { on -> runCatching { Player.engine?.setSkipSilence(on) } }
            switch("trim_edge_silence", "Trim Song Edges", "Skips silence at the start and end", false, "silence")
            switch("skip_non_music", "Skip Non-Music Parts", "Skips skits and spoken intros", false, "sponsorblock", "talking")
            group(tr("Videos"))
            val videos = Prefs.bool("show_music_videos")
            row("Show Music Videos", "clip", "picture", "mv") { ToggleRow(tr("Show Music Videos"), MusicVideo.on) { MusicVideo.change(it) } }
            switch("video_over_cellular", "Stream Videos over Cellular", null, false, "hotspot", "mobile data", shown = videos) { MusicVideo.again() }
            switch("convert_video_to_audio", "Play Audio for Video Songs", "Uses the song’s audio release when there is one", true, "convert", "stop converting", "music video") { AppSettings.setConvertVideoToAudio(it) }
            switch("prefer_music_only", "Prefer Official Releases", "Chooses album versions over fan uploads", false, "upload", "video")
        }
        SettingsPage.Transitions -> {
            group()
            row("Automix", "blend", "beat", "dj", "transition") { ToggleRow(tr("Automix"), Player.automix, tr("Blends songs together on the beat")) { Player.changeAutomix(it) } }
            row("Blend Length", "bars", shown = Player.automix) { ChoiceRow(tr("Blend Length"), listOf(0 to tr("Automatic"), 8 to tr("8 Bars"), 16 to tr("16 Bars")), (Prefs.get("automix_phrase_bars") as? Int) ?: 0) { bars -> Prefs.put("automix_phrase_bars", bars); runCatching { Player.engine?.setAutomixPhraseBars(bars.toUInt()) }; Player.prepareNext() } }
            switch("automix_smart_sequence", "Smart Sequencing", "Orders the queue so songs mix well", true, "order", "shuffle", shown = Player.automix)
            switch("automix_on_skip", "Mix on Skip", "Blends when you skip, too", false, "next", shown = Player.automix) { on -> runCatching { Player.engine?.setSkipMixEnabled(on) } }
            group(tr("Song Analysis"), tr("Higher performance finds beats sooner and uses more battery."))
            choice("automix_performance", "Performance", listOf("EFFICIENT" to "Efficient", "BALANCED" to "Balanced", "PERFORMANCE" to "High"), "BALANCED", "battery", "cpu", shown = Player.automix) { mode -> runCatching { Player.engine?.setAutomixPerformance(mode) } }
            row("Automix Models", "vocal", "download models", shown = Player.automix) { LinkRow(tr("Automix Models"), tr(if (Models.installed(Models.Model.Vocals)) "Installed" else "Not Installed")) { open { ModelsPage() } } }
            group(tr("Crossfade"), tr(if (Player.automix) "Used when Automix can’t time a song." else "When off, songs follow each other without a gap."))
            row("Crossfade", "fade", "gapless", "seconds") { val now = (Prefs.get("crossfade_seconds") as? Int) ?: 0; SliderRow(tr("Length"), now.toFloat(), 0f..12f, if (now == 0) tr("Off") else "$now s", 1f, onDone = { Player.prepareNext() }) { value -> Prefs.put("crossfade_seconds", value.toInt()); runCatching { Player.engine?.setCrossfadeWindow(value.toDouble()) } } }
        }
        SettingsPage.Lyrics -> {
            val synced = Prefs.bool("synced_lyrics", true)
            group()
            switch("synced_lyrics", "Synced Lyrics", "Lyrics follow the song as it plays", true, "karaoke") { AppSettings.setSyncedLyrics(it) }
            switch("prioritize_syllable_sync", "Prefer Word-by-Word", null, true, "syllable", shown = synced)
            switch("lyrics_blur", "Blur Other Lines", null, true, "focus", shown = synced) { AppSettings.setLyricsBlur(it) }
            switch("player_lyric_line", "Show Current Line in Player", null, true, "preview", shown = synced)
            group(tr("Timing"))
            row("Word Timing", "karaoke", "word by word", "model", shown = synced) { LinkRow(tr("Word Timing"), wordTimingState()) { open { WordTimingPage() } } }
            row("Timed Lyrics", "list", "saved", "delete", shown = synced && com.bitchord.app.player.WordTiming.wanted) { LinkRow(tr("Timed Lyrics")) { open { TimedLyricsPage() } } }
            row("Lyrics Timing", "offset", "delay", "bluetooth", "headphones", shown = synced) { LinkRow(tr("Lyrics Timing"), "%+.2f s".format(LyricsTiming.ms / 1000f)) { PlayerSheets.lyricsTiming() } }
            switch("lyrics_window_words", "Word-by-Word Floating Lyrics", "Lights each word in the floating window as it is sung. Uses a little more battery, and rests in Low Power Mode and while the phone is hot.", false, "word timing", "karaoke", "window", "picture in picture", shown = synced)
            row("Write Missing Lyrics", "transcribe", "no lyrics", "second voice", "ai", "api key", "gemini", "groq", "chatgpt", "claude", shown = synced) { LinkRow(tr("Write Missing Lyrics"), tr(if (!LyricWriting.ready) "Set Up" else if (LyricWriting.automatic) "On" else "When Asked")) { open { SettingsForm(tr("Write Missing Lyrics")) { WritingRows() } } } }
            group()
            row("Lyrics Sources", "provider", "api key", "genius", "musixmatch") { LinkRow(tr("Lyrics Sources"), tr("%@ On", com.bitchord.app.ui.player.lyricSources().size)) { open { LyricsSourcesPage() } } }
        }
        SettingsPage.Downloads -> {
            group()
            switch("offline_playback", "Downloaded Music Only", null, false, "offline", "airplane mode")
            group(tr("Downloads"))
            choice("download_quality", "Download Quality", listOf("STANDARD" to "Standard", "HIGH" to "High", "LOSSLESS" to "Highest Available"), "LOSSLESS", "bitrate", "lossless") { AppSettings.setDownloadQuality(it) }
            row("Download over Mobile Data", "wifi only", "cellular") { Prefs.epoch; ToggleRow(tr("Download over Mobile Data"), !com.bitchord.app.data.Downloads.wifiOnly) { com.bitchord.app.data.Downloads.wifiOnly = !it } }
            group(tr("Models"), tr("What BitChord listens with, on this device."))
            row("Automix Models", "vocal", "karaoke", "download models") { LinkRow(tr("Models")) { open { ModelsPage() } } }
            group(tr("Cache"), tr("Songs you play are kept so they start at once next time."))
            row("Song Cache Limit", "storage", "space", "size") { val mb = ((Prefs.get("audio_cache_limit_bytes") as? Long) ?: AppSettings.USUAL_CACHE_LIMIT_BYTES).let { if (it == Long.MAX_VALUE) 0 else (it shr 20).toInt() }
                ChoiceRow(tr("Limit"), listOf(512 to "512 MB", 1024 to "1 GB", 2048 to "2 GB", 5120 to "5 GB", 10240 to "10 GB", 0 to tr("Unlimited")), mb) { AppSettings.setAudioCacheLimitBytes(if (it == 0) Long.MAX_VALUE else it.toLong() shl 20) } }
            row("Cached Songs", "list", "delete", "saved") { LinkRow(tr("Cached Songs")) { open { CachedSongsPage() } } }
            row("Clear Song Cache", "free space", "delete") { ButtonRow(tr("Clear Song Cache"), colors.red) { Alerts.confirm(tr("Clear Song Cache?"), tr("Your library and downloads aren’t affected."), tr("Clear")) { Player.scope.launch { StreamCache.clear(); Toast.show(tr("Cleared")) } } } }
            row("Clear Image Cache", "artwork", "free space") { ButtonRow(tr("Clear Image Cache"), colors.red) { Alerts.confirm(tr("Clear Image Cache?"), tr("Artwork downloads again as you browse."), tr("Clear")) { Pictures.clear(); Toast.show(tr("Cleared")) } } }
        }
        SettingsPage.Backup -> {
            group(footer = tr("Settings, liked songs and what you have heard, in one file. Your sign-in and keys are never in it."))
            row("Back Up", "export", "json", "history") { BackupRows() }
        }
        SettingsPage.Diagnostics -> {
            group(footer = tr("What BitChord did since it was opened. It stays on this phone until you share it."))
            row("Diagnostic Report", "debug", "log", "problem", "bug") { LinkRow(tr("Diagnostic Report")) { open { ReportPage() } } }
        }
        SettingsPage.About -> {
            group()
            row("Software Update", "version", "release", "beta") { LinkRow(tr("Software Update"), Updates.version) { open { UpdatesPage() } } }
            row("Check for Updates", "new version") { UpdateRow() }
            group()
            row("GitHub", "source code", "website") { LinkRow("GitHub") { Actions.open(Updates.PAGE) } }
            row("Original BitChord for Apple", "developer", "author", "upstream") { LinkRow(tr("Original BitChord for Apple")) { Actions.open("https://github.com/bagumamartin/BitChord") } }
            group()
            row("Acknowledgements", "open source", "licenses") { LinkRow(tr("Acknowledgements")) { open { LicencesPage() } } }
        }
    }
}.groups

fun modeName(mode: String) = when (mode) { "ENHANCED" -> "Enhanced"; "DYNAMIC" -> "Dynamic"; else -> "Transparent" }
