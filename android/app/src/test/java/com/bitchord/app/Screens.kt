package com.bitchord.app

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onNodeWithContentDescription
import com.bitchord.app.data.Prefs
import com.bitchord.app.player.Lyrics
import com.bitchord.app.player.Player
import com.bitchord.app.player.QueueEntry
import com.bitchord.app.ui.root.Navigation
import com.bitchord.app.ui.root.Root
import com.bitchord.nativecore.PlaybackState
import com.music.bitchord.data.lyrics.LyricLineDto
import com.music.bitchord.data.lyrics.LyricWordDto
import com.bitchord.app.data.Look
import com.bitchord.app.ui.kit.Sheets
import com.bitchord.app.ui.player.LyricPage
import com.bitchord.app.ui.player.PlayerSheets
import com.bitchord.app.ui.pages.HomeModel
import com.bitchord.app.ui.pages.LibraryModel
import com.bitchord.app.ui.pages.Moods
import com.bitchord.app.ui.pages.Pick
import com.bitchord.app.ui.pages.PickKind
import com.bitchord.app.ui.pages.TopPicks
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.DetailPage
import com.music.bitchord.data.model.HomeChip
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.MoodGenre
import com.music.bitchord.data.model.MoodGenreSection
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.Song
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.dp
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Everything but the engine, which is built for phones. */
class ScreensApp : App() {
    override fun startEngine(): com.bitchord.nativecore.PlayerEngine? = null
}

/**
 * The app's screens as pictures, without a phone:
 * `./gradlew :app:testDebugUnitTest --tests '*Screens.welcome' -Dscreens=<folder>`.
 */
@RunWith(RobolectricTestRunner::class)
class Screens {
    @get:Rule val rule = createComposeRule()
    private val folder = System.getProperty("screens").orEmpty()

    private fun show(content: @Composable () -> Unit) {
        assumeTrue("Only when pictures are asked for", folder.isNotEmpty())
        // What the test before left open.
        com.bitchord.app.ui.pages.RecapStory.open = null; Prefs.put("automix_models_prompt_dismissed_v2", true)
        com.bitchord.app.ui.kit.Sheets.open.clear(); com.bitchord.app.ui.kit.Menus.open = null; com.bitchord.app.ui.kit.Alerts.open = null
        for (kind in com.bitchord.app.player.AiKeys.everyone) com.bitchord.app.player.AiKeys.set(kind, "")
        Navigation.player = false; Navigation.settings = false; Navigation.settingsStack.pages.clear(); com.bitchord.app.ui.root.Bars.small = false
        rule.mainClock.autoAdvance = false
        rule.setContent(content)
    }

    private fun after(milliseconds: Long) = rule.mainClock.advanceTimeBy(milliseconds)

    private fun shoot(name: String) {
        // Pictures come in by the main thread, which rests in a test unless told not to.
        repeat(5) { if (it == 1) rule.onRoot().captureToImage(); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); Thread.sleep(120); rule.mainClock.advanceTimeBy(250) }
        val picture = rule.onRoot().captureToImage().asAndroidBitmap()
        File(folder).mkdirs()
        File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    // ---- A song playing, without one ---------------------------------------

    private val covers = System.getProperty("covers").orEmpty()
    private fun <T> put(on: Any, field: String, value: T) {
        val state = on.javaClass.getDeclaredField("$field\$delegate").apply { isAccessible = true }.get(on)
        @Suppress("UNCHECKED_CAST")
        when (state) {
            is androidx.compose.runtime.MutableIntState -> state.intValue = value as Int
            is androidx.compose.runtime.MutableDoubleState -> state.doubleValue = value as Double
            is androidx.compose.runtime.MutableState<*> -> (state as androidx.compose.runtime.MutableState<T>).value = value
        }
    }

    private fun song(n: Int, title: String, artist: String, auto: Boolean = false) =
        QueueEntry.youtube("id$n", title, artist, "$covers/$n.jpg", "3:4$n").copy(fromAutoplay = auto, contextOrder = if (auto) null else n)

    private val songs = listOf(song(0, "Neon Harbour", "Lena Vale & The Tides"), song(1, "Slow Morning", "Oren Park"), song(2, "Violet Hour", "Mira Sol"), song(3, "Paper Trains", "Ada Finch"),
        song(4, "Golden Static", "Kite Theory", true), song(5, "Low Tide", "Lena Vale", true))

    private fun playing() {
        Prefs.put("onboarding_done", true)
        Prefs.put("automix_models_prompt_dismissed_v2", true)
        put(Player, "queue", songs); put(Player, "current", songs[0]); put(Player, "playingIndex", 0); put(Player, "context", "Late Night Drive")
        put(Player, "duration", 221.0); put(Player, "positionSecond", 74.0); put(Player, "state", PlaybackState.PLAYING)
        Player.javaClass.getDeclaredField("position").apply { isAccessible = true }.set(Player, 74.0)
        fun line(at: Long, text: String, behind: String? = null): LyricLineDto {
            val words = text.split(' '); val each = 3_200L / words.size
            return LyricLineDto(at, text, words.mapIndexed { i, w -> LyricWordDto(at + i * each, at + (i + 1) * each, w) }, background = behind?.let { b -> LyricLineDto(at + 1500, b, b.split(' ').mapIndexed { i, w -> LyricWordDto(at + 1500 + i * 400, at + 1900 + i * 400, w) }) })
        }
        put(Lyrics, "lines", listOf(line(60_000, "The harbour lights are calling out my name"), line(64_500, "And every wave remembers what we said"), line(68_500, "Hold on, hold on to me", "hold on to me"),
            line(72_500, "We are running where the neon never sleeps"), line(77_000, "So let the city drown us in its glow"), line(81_000, "I will find you in the undertow"), line(85_000, "Hold on, hold on to me"), LyricLineDto(89_000, ""), line(99_000, "Morning comes and paints the water gold")))
        put(Lyrics, "looked", true); put(Lyrics, "loading", false)
    }

    @Test fun player() {
        assumeTrue(folder.isNotEmpty())
        playing()
        show { Root() }
        after(600); Thread.sleep(1500); after(600); shoot("shell")
        Navigation.openPlayer("Main")
        after(120); shoot("player0")
        after(1200); Thread.sleep(2500); after(1500); Thread.sleep(500); after(800); shoot("player1")
        Navigation.pane = null
        rule.onNodeWithContentDescription("Lyrics").performClick(); after(1800); Thread.sleep(300); after(400); shoot("player2")
        // Looked through, every line is white and sharp, and a while after the finger is gone as well.
        rule.onRoot().performTouchInput { down(androidx.compose.ui.geometry.Offset(visibleSize.width / 2f, visibleSize.height / 2f)); repeat(12) { moveBy(androidx.compose.ui.geometry.Offset(0f, -14f)); advanceEventTime(16) }; up() }
        after(300); shoot("player6"); after(3500); shoot("player7")
        rule.onRoot().performTouchInput { down(androidx.compose.ui.geometry.Offset(visibleSize.width / 2f, visibleSize.height / 2f)); repeat(6) { moveBy(androidx.compose.ui.geometry.Offset(0f, 14f)); advanceEventTime(16) }; up() }
        after(4000)
        rule.onNodeWithContentDescription("Up Next").performClick(); after(1500); Thread.sleep(500); after(300); shoot("player3")
        // The small cover beside the title goes back to the large one.
        rule.onNodeWithContentDescription("Show Artwork").performClick(); after(1500); shoot("player5")
        assertEquals("MAIN", Prefs.string("last_player_screen"))
        rule.onNodeWithContentDescription("Up Next").performClick(); after(1500)
        rule.onNodeWithContentDescription("More").performClick(); after(900); shoot("player4")
    }

    private fun item(n: Int, title: String, by: String, list: String? = null, video: Boolean = false) = ShelfItem(title, by, "$covers/${n % 6}.jpg", if (list == null) "v$n$title" else null, list, isVideo = video)
    private fun shelves() = listOf(
        HomeShelf("Mixed for you", (0..5).map { item(it, listOf("My Supermix", "Discover Mix", "Night Drive", "Focus Mix", "Replay Mix", "Energy Mix")[it], "Lena Vale, Oren Park, Mira Sol and more", "VLRDTMAK$it") }),
        HomeShelf("Listen again", (0..11).map { item(it, listOf("Neon Harbour", "Slow Morning", "Violet Hour", "Paper Trains", "Golden Static", "Low Tide")[it % 6], "Lena Vale & The Tides") }, layout = "LIST"),
        HomeShelf("Albums for you", (0..5).map { item(it + 2, listOf("Undertow", "Glass Rooms", "Afterglow", "Parallel", "Halcyon", "Atlas")[it], "Album • Mira Sol", "MPREb$it") }, "Because you listen to Mira Sol"),
        HomeShelf("Music videos for you", (0..3).map { item(it + 1, "Live at the Harbour $it", "Oren Park • 2M views", video = true) }, layout = "VIDEO"),
    )
    private fun page(type: BrowseType) = DetailPage(if (type == BrowseType.ARTIST) "UCx" else "MPREbx", if (type == BrowseType.ARTIST) "Lena Vale" else "Undertow", if (type == BrowseType.ARTIST) "" else "Album • Lena Vale • 2026", "$covers/2.jpg",
        (0..11).map { Song("s$it", listOf("Neon Harbour", "Slow Morning", "Violet Hour", "Paper Trains", "Golden Static", "Low Tide")[it % 6], "Lena Vale", "$covers/${it % 6}.jpg", "3:${10 + it}", isExplicit = it == 2) }, type,
        if (type == BrowseType.ARTIST) shelves().drop(2).map { it.copy(subtitle = "") } else emptyList(), if (type == BrowseType.ARTIST) "Lena Vale writes songs about water, neon and the people between them. ".repeat(6) else null, "1.2M", "4.8M")

    @Test fun pages() {
        assumeTrue(folder.isNotEmpty())
        Prefs.put("onboarding_done", true); Prefs.put("listen_together_nickname", "Darius")
        put(Player, "queue", songs); put(Player, "current", songs[0]); put(Player, "state", PlaybackState.PLAYING); put(Player, "duration", 221.0)
        show { Root() }
        after(300); Thread.sleep(2500); after(300)
        put(HomeModel, "shelves", shelves()); put(HomeModel, "chips", listOf("Energy", "Relax", "Workout", "Focus", "Commute").map { HomeChip(it, it) })
        put(TopPicks, "picks", listOf(Pick(PickKind.Release, "Glass Rooms", "Single • 2026", "$covers/3.jpg", "MPREb1", artist = "Oren Park"), Pick(PickKind.Personal, art = "$covers/0.jpg", browseId = "VL1"), Pick(PickKind.Mood, mood = com.bitchord.app.ui.pages.Mood.Relax),
            Pick(PickKind.Similar, "Mira Sol", art = "$covers/4.jpg", artist = "Mira Sol", more = listOf("$covers/1.jpg", "$covers/5.jpg"))))
        put(Moods, "sections", listOf(MoodGenreSection("Moods & moments", listOf("Chill", "Commute", "Energy", "Feel good", "Focus", "Party").mapIndexed { i, it -> MoodGenre(it, "x", it, "$covers/${i % 6}.jpg") })))
        put(LibraryModel, "history", songs); put(LibraryModel, "shelves", shelves())
        fun settle(name: String) { androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); after(700); Thread.sleep(1200); after(700); Thread.sleep(300); after(500); shoot(name) }
        settle("home1")
        rule.onRoot().performTouchInput { swipeUp(durationMillis = 400) }; settle("home2")
        rule.onRoot().performTouchInput { swipeUp(durationMillis = 400) }; settle("home3")
        Navigation.choose(com.bitchord.app.ui.root.Tab.Explore); settle("explore")
        Navigation.choose(com.bitchord.app.ui.root.Tab.Library); settle("library")
        Navigation.choose(com.bitchord.app.ui.root.Tab.Search); settle("search")
    }

    @Test fun details() {
        assumeTrue(folder.isNotEmpty())
        Prefs.put("onboarding_done", true)
        put(Player, "queue", songs); put(Player, "current", songs[0]); put(Player, "state", PlaybackState.PLAYING); put(Player, "duration", 221.0)
        com.bitchord.app.ui.pages.DetailModel.sample = { id -> page(if (id.startsWith("UC")) BrowseType.ARTIST else BrowseType.ALBUM) }
        show { Root() }
        fun settle(name: String) { androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); after(900); Thread.sleep(1500); after(900); Thread.sleep(300); after(500); shoot(name) }
        after(300); com.bitchord.app.ui.root.Pages.browse("MPREbx", "Undertow"); settle("album")
        com.bitchord.app.ui.root.Pages.browse("UCx", "Lena Vale"); settle("artist1")
        rule.onRoot().performTouchInput { swipeUp(durationMillis = 400) }; settle("artist2")
    }

    @Test fun settings() {
        assumeTrue(folder.isNotEmpty())
        playing(); show { Root() }
        fun settle(name: String) { androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); after(900); Thread.sleep(900); after(900); shoot(name) }
        Navigation.settings = true; settle("settings")
        for ((name, page) in listOf<Pair<String, @Composable () -> Unit>>("customize" to { com.bitchord.app.ui.settings.CustomizePage() }, "order" to { Look.apply(Look.Preset.Original); com.bitchord.app.ui.settings.CustomizePage() }, "audio" to { com.bitchord.app.ui.settings.SettingsPageView(com.bitchord.app.ui.settings.SettingsPage.Playback) },
            "eq" to { com.bitchord.app.ui.settings.EqualizerPage() }, "updates" to { com.bitchord.app.ui.settings.UpdatesPage() })) { Navigation.settingsStack.push(page); settle(name) }
    }

    @Test fun sheets() {
        assumeTrue(folder.isNotEmpty())
        playing(); show { Root() }
        fun settle(name: String) { androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); after(900); Thread.sleep(700); after(900); shoot(name) }
        after(500)
        for ((name, open) in listOf<Pair<String, () -> Unit>>("s_source" to PlayerSheets::lyricsSource, "s_timing" to PlayerSheets::lyricsTiming, "s_speed" to PlayerSheets::speedPitch, "s_karaoke" to PlayerSheets::karaoke, "s_mix" to PlayerSheets::mix, "s_share" to { PlayerSheets.shareLyrics(LyricPage(Lyrics.lines).rows.subList(1, 4)) })) { open(); settle(name); Sheets.closeAll(); androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); after(1200) }
    }

    /** Glass over loud colours: what is under the bars and a sheet is seen, and not read. */
    @Test fun glass() {
        assumeTrue(folder.isNotEmpty())
        playing(); show { Root() }; after(1200)
        val loud = listOf(0xFFE83E2E, 0xFF2433B8, 0xFFF08A00, 0xFF1DB954, 0xFFFFFFFF).map { androidx.compose.ui.graphics.Color(it) }
        Navigation.push { com.bitchord.app.ui.root.ListPage("Loud") { items(30) { i ->
            androidx.compose.foundation.layout.Row(androidx.compose.ui.Modifier.padding(8.dp)) { for (k in 0..2) androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(4.dp).weight(1f).height(110.dp).background(loud[(i + k * 2) % 5])) { com.bitchord.app.ui.kit.Text("Mood $i", com.bitchord.app.ui.kit.Type.headline, androidx.compose.ui.graphics.Color.Black) } }
        } } }
        after(1500); shoot("g_open")
        rule.onRoot().performTouchInput { down(androidx.compose.ui.geometry.Offset(visibleSize.width / 2f, visibleSize.height / 2f)); repeat(12) { moveBy(androidx.compose.ui.geometry.Offset(0f, -30f)); advanceEventTime(16) }; up() }
        after(2500); shoot("g_small")
        com.bitchord.app.ui.root.Bars.small = false; androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); after(1500)
        // Held and carried: the drop lifts off the bar and magnifies what is in it.
        val bar = rule.onNodeWithContentDescription("Explore")
        bar.performTouchInput { down(center) }; after(150)
        bar.performTouchInput { repeat(6) { moveBy(androidx.compose.ui.geometry.Offset(12f, 0f)); advanceEventTime(16) } }
        after(250); shoot("g_drop"); bar.performTouchInput { up() }; after(1500); shoot("g_after")
        Navigation.choose(com.bitchord.app.ui.root.Tab.Home); androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); after(1500)
        com.bitchord.app.ui.kit.Sheets.show(com.bitchord.app.ui.kit.Detent.Medium, com.bitchord.app.ui.kit.Detent.Large) { com.bitchord.app.ui.pages.AccountSheet() }
        after(1500); shoot("g_sheet")
    }

    /** One line in the moments of being sung: only what is sung is bright, and only the held word glows. */
    @Test fun sung() {
        assumeTrue(folder.isNotEmpty())
        val clock = androidx.compose.runtime.mutableLongStateOf(0); val text = "Hai în vacanțe, oh"
        fun word(a: Int, b: Int, from: Long, to: Long) = com.bitchord.app.ui.player.SungWord(a, b, from, to)
        val line = com.bitchord.app.ui.player.SungText(text, listOf(word(0, 3, 0, 400), word(4, 6, 400, 800), word(7, 15, 800, 2400), word(16, 18, 2400, 2800)))
        val look = com.bitchord.app.ui.player.SungLook(0.45f, 3.dp, 0.62f, 6.dp, 30.dp, 900, true)
        show { androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.background(androidx.compose.ui.graphics.Color.Black).padding(20.dp)) { for (at in listOf(-1L, 200, 600, 1200, 1600, 2200, 2600, 3000)) {
            val now = androidx.compose.runtime.remember { androidx.compose.runtime.mutableLongStateOf(at) }
            com.bitchord.app.ui.player.SungLine(line, com.bitchord.app.ui.kit.Type.largeTitle, look, true, now, androidx.compose.ui.Modifier.padding(vertical = 14.dp)) } } }
        after(500); shoot("g_sung")
    }

    /** A word too long for its row goes on in the next one: lit row after row, and no other word is drawn with it. */
    @Test fun broken() {
        assumeTrue(folder.isNotEmpty())
        val text = "Baga tichi-tica-tichi-tichi-tichi-tichitoc"
        val line = com.bitchord.app.ui.player.SungText(text, listOf(com.bitchord.app.ui.player.SungWord(0, 4, 0, 400), com.bitchord.app.ui.player.SungWord(5, text.length, 400, 3400)))
        val look = com.bitchord.app.ui.player.SungLook(0.45f, 3.dp, 0.62f, 6.dp, 30.dp, 900, true)
        show { androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.background(androidx.compose.ui.graphics.Color.Black).padding(20.dp)) { for (at in listOf(200L, 900, 1900, 2900, 4000)) {
            val now = androidx.compose.runtime.remember { androidx.compose.runtime.mutableLongStateOf(at) }
            com.bitchord.app.ui.player.SungLine(line, com.bitchord.app.ui.kit.Type.largeTitle, look, true, now, androidx.compose.ui.Modifier.padding(vertical = 10.dp)) } } }
        after(500); shoot("g_broken")
    }

    /** A switch shows what it was set to at once, not when the page is opened again. */
    @Test fun switches() {
        assumeTrue(folder.isNotEmpty())
        Prefs.put("write_missing_lyrics", false)
        show { com.bitchord.app.ui.settings.SettingsForm("Test") { com.bitchord.app.ui.player.WritingRows() } }
        com.bitchord.app.player.AiKeys.set(com.bitchord.nativecore.AiKind.GEMINI, "k1"); androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        after(500)
        fun press() { rule.onNode(androidx.compose.ui.test.isToggleable()).performClick(); androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); after(600) }
        rule.onNode(androidx.compose.ui.test.isToggleable()).assertIsOff()
        press(); assertEquals(true, Prefs.bool("write_missing_lyrics")); rule.onNode(androidx.compose.ui.test.isToggleable()).assertIsOn()
        press(); assertEquals(false, Prefs.bool("write_missing_lyrics")); rule.onNode(androidx.compose.ui.test.isToggleable()).assertIsOff()
    }

    /** The bars fold away and come back on a spring, which goes a little too far both ways. */
    @Test fun bars() {
        assumeTrue(folder.isNotEmpty())
        playing(); show { Root() }
        after(1500)
        repeat(3) {
            com.bitchord.app.ui.root.Bars.small = true; after(1500); if (it == 0) shoot("bars_small")
            com.bitchord.app.ui.root.Bars.small = false; after(1500); if (it == 0) shoot("bars_open")
        }
    }

    /** A notice stands above the small player, open and folded, and at the head of the large one. */
    @Test fun notice() {
        assumeTrue(folder.isNotEmpty())
        playing(); show { Root() }
        after(1500)
        fun say(name: String) { com.bitchord.app.ui.kit.Toast.current = null; after(600); com.bitchord.app.ui.kit.Toast.show("Already in the playlist", com.bitchord.app.ui.kit.Toast.Kind.Info); after(700); shoot(name) }
        say("notice_open")
        com.bitchord.app.ui.root.Bars.small = true; after(1500); say("notice_small"); com.bitchord.app.ui.root.Bars.small = false
        Navigation.openPlayer("Main"); after(1800); say("notice_player"); com.bitchord.app.ui.kit.Toast.current = null
    }

    /** What the setup offers, and where the keys for missing lyrics go. */
    @Test fun writing() {
        assumeTrue(folder.isNotEmpty())
        Prefs.put("onboarding_done", true); Prefs.put("automix_models_prompt_dismissed_v2", true)
        show { Root() }
        after(1500); com.bitchord.app.ui.welcome.ModelsOffer.show(); after(1500); shoot("a_offer")
        rule.onNodeWithText("Missing Lyrics").performClick(); after(1200); shoot("a_services")
        rule.onNodeWithText("Gemini").performClick(); after(1200); shoot("a_key")
        // As if a key had been saved: the test has no Keystore to seal one with.
        com.bitchord.app.player.AiKeys.set(com.bitchord.nativecore.AiKind.GEMINI, "k 1\n"); com.bitchord.app.player.AiKeys.set(com.bitchord.nativecore.AiKind.CLAUDE, "k2")
        assertEquals("k1", com.bitchord.app.player.AiKeys.key(com.bitchord.nativecore.AiKind.GEMINI))
        com.bitchord.app.ui.kit.Sheets.close(); after(1500); shoot("a_chosen")
        assertEquals(com.bitchord.nativecore.AiKind.GEMINI, com.bitchord.app.player.LyricWriting.writer)
        com.bitchord.app.player.LyricWriting.reader = com.bitchord.nativecore.AiKind.CLAUDE
        assertEquals(com.bitchord.nativecore.AiKind.CLAUDE, com.bitchord.app.player.LyricWriting.reader)
        com.bitchord.app.player.LyricWriting.reader = null
        assertEquals(null, com.bitchord.app.player.LyricWriting.reader)
        com.bitchord.app.ui.kit.Sheets.close(); after(1500); shoot("a_back")
    }

    @Test fun network() {
        assumeTrue(folder.isNotEmpty())
        playing(); show { Root() }
        fun settle(name: String) { androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); after(900); Thread.sleep(700); after(900); shoot(name) }
        Navigation.settings = true; settle("n_start")
        if (System.getProperty("smb").orEmpty().isNotEmpty()) kotlinx.coroutines.runBlocking { com.bitchord.app.data.Shares.add(com.bitchord.app.data.ShareAddress("127.0.0.1", 4450, "music", "Music"), "", "", null, null) }
        for ((name, page) in listOf<Pair<String, @Composable () -> Unit>>(
            "n_appearance" to { com.bitchord.app.ui.settings.SettingsPageView(com.bitchord.app.ui.settings.SettingsPage.Appearance) }, "n_playing" to { com.bitchord.app.ui.settings.SettingsPageView(com.bitchord.app.ui.settings.SettingsPage.NowPlaying) },
            "n_accounts" to { com.bitchord.app.ui.settings.SettingsPageView(com.bitchord.app.ui.settings.SettingsPage.Account) }, "n_discord" to { com.bitchord.app.ui.settings.DiscordPage() }, "n_resonance" to { com.bitchord.app.ui.settings.ResonancePage() },
            "n_sources" to { com.bitchord.app.ui.settings.SourcesPage() }, "n_shares" to { com.bitchord.app.ui.pages.SharesPage() }, "n_webdav" to { com.bitchord.app.ui.pages.WebDavPage() })) { Navigation.settingsStack.push(page); settle(name) }
        for ((name, open) in listOf<Pair<String, () -> Unit>>("n_signin" to com.bitchord.app.ui.pages.ShareSignIn::show, "n_dav" to { Sheets.show { com.bitchord.app.ui.pages.WebDavSheet() } }, "n_output" to PlayerSheets::output)) { open(); settle(name); Sheets.closeAll(); after(900) }
        Navigation.settings = false; after(900); Navigation.choose(com.bitchord.app.ui.root.Tab.Library); settle("n_library")
    }

    /** An addon on this machine: added, asked how it is, searched and opened for a change. */
    @Test fun addon() {
        assumeTrue(folder.isNotEmpty())
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        fun answer(path: String, text: String) = server.createContext(path) { it.sendResponseHeaders(200, 0); it.responseBody.use { out -> out.write(text.toByteArray()) } }
        answer("/manifest.json", """{"id":"home","name":"Home Library","version":"1.2","resources":["search","stream"],"settings":[{"key":"quality","options":[{"value":"cd","label":"CD Lossless"},{"value":"hires","label":"Hi-Res 24-bit"}]}]}""")
        answer("/search", """{"tracks":[{"id":1,"title":"Neon Harbour","artist":"Lena Vale","duration":221,"audioQuality":"LOSSLESS"}]}""")
        answer("/stream/", """{"url":"http://127.0.0.1:${server.address.port}/song","format":"flac","sampleRate":44100,"bitDepth":16}""")
        answer("/song", "This is not music. ".repeat(20_000))
        server.start()
        try {
            com.music.bitchord.data.sources.SourceHostPolicy.setLocalNetworkOptIn(true)
            com.music.bitchord.data.sources.SourceRegistry.add(com.music.bitchord.data.sources.SourceConfig(id = "home", kind = com.music.bitchord.data.sources.SourceKind.ADDON, baseUrl = "http://127.0.0.1:${server.address.port}"))
            playing(); show { Root() }
            fun settle(name: String) { repeat(3) { androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); after(900); Thread.sleep(700) }; after(900); shoot(name) }
            Navigation.settings = true; Navigation.settingsStack.push { com.bitchord.app.ui.settings.SourcesPage() }; settle("d_sources")
            val known = com.music.bitchord.data.sources.SourceRegistry.config("home")!!
            assertEquals("Home Library", known.label); assertEquals(listOf("cd", "hires"), known.qualityOptions.map { it.value })
            assertEquals(listOf("Neon Harbour"), kotlinx.coroutines.runBlocking { com.bitchord.app.data.YouTube.addons("neon") }.map { it.title })
            // A file that cannot be opened is not one that works, whatever the addon says of it.
            com.music.bitchord.data.innertube.StreamDownloadBridge.networkStatus(true)
            rule.onNodeWithText("Test with a Song").performClick(); settle("d_unread")
            assertEquals("UNREADABLE", com.music.bitchord.data.sources.SourceResolverBridge.lastActivity("home").first())
            com.music.bitchord.data.sources.StreamVerification.registerOpener { com.music.bitchord.data.sources.StreamFormat("flac", null, 44100, 16) }
            rule.onNodeWithText("Test with a Song").performClick(); settle("d_tried")
            assertEquals("FOUND", com.music.bitchord.data.sources.SourceResolverBridge.lastActivity("home").first())
            rule.onNodeWithContentDescription("More").performClick(); after(900); rule.onNodeWithText("Edit").performClick(); settle("d_edit")
        } finally { server.stop(0); com.music.bitchord.data.sources.SourceRegistry.remove("home") }
    }

    @Test fun recap() {
        val by = listOf("Lena Vale", "Orla Finch", "Lena Vale", "Mira Sol", "Orla Finch", "Lena Vale", "Mira Sol", "Kite Theory", "Kite Theory")
        com.bitchord.app.ui.pages.RecapStory.sample = by.mapIndexed { i, name -> song(i, listOf("Neon Harbour", "Slow Morning", "Violet Hour", "Paper Trains", "Golden Static", "Low Tide", "Undertow", "Night Bus", "Cold Water")[i], name) }
        show { com.bitchord.app.ui.pages.RecapStoryHost() }
        com.bitchord.app.ui.pages.RecapStory.open = com.music.bitchord.data.model.RecapEntry("Recap 2026", "VLx", "$covers/2.jpg", 9, 2026, true)
        fun settle(name: String) { androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); after(1200); Thread.sleep(500); after(900); shoot(name) }
        for ((i, wait) in listOf(4_500L, 4_000L, 9_000L, 7_000L, 7_000L, 5_500L, 0L).withIndex()) { settle("recap$i"); after(wait) }
    }
    @Test fun window() {
        assumeTrue(folder.isNotEmpty())
        playing(); show { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.size(235.dp, 100.dp)) { com.bitchord.app.ui.player.LyricsWindowFace() } }
        repeat(6) { after(300); Thread.sleep(700) }; after(500); shoot("window")
        // Word by word, in the middle of the line, then switched off again: the line whole.
        Prefs.put("lyrics_window_words", true); androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        repeat(6) { after(1000); Thread.sleep(50) }; shoot("window_words")
        Prefs.put("lyrics_window_words", false); androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        repeat(6) { after(1000); Thread.sleep(50) }; shoot("window_whole")
    }

    /** The floating window is only drawn while a word is sung. */
    @Test fun windowRests() {
        val words = listOf(com.bitchord.app.ui.player.SungWord(0, 4, 1000, 1400), com.bitchord.app.ui.player.SungWord(5, 9, 2500, 3000))
        fun wait(ms: Long) = com.bitchord.app.ui.player.WindowWords.wait(words, ms)
        assertEquals(listOf<Long?>(1000, 50, 1100, 50, 50, null), listOf(0L, 1200L, 1400L, 2490L, 2999L, 3000L).map(::wait))
    }

    @Test fun party() {
        assumeTrue(folder.isNotEmpty())
        playing(); show { Root() }; after(500)
        com.bitchord.app.ui.settings.PartyScreen.open(); androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); after(1500); Thread.sleep(500); after(900); shoot("party1")
        Sheets.closeAll(); androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); after(1200)
        Navigation.settings = true; Navigation.settingsStack.push { com.bitchord.app.ui.settings.CustomizePage() }; androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); after(1500); Look.apply(Look.Preset.Original); androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); repeat(6) { after(300); Thread.sleep(700) }; after(500); shoot("party2")
        rule.onRoot().performTouchInput { swipeUp(durationMillis = 300) }; after(1500); shoot("party3")
    }

    @Test fun welcome() {
        show { Root() }
        after(200)
        Thread.sleep(9_000)
        after(4_000)
        shoot("welcome1")
        rule.onNodeWithText("Skip").performClick()
        after(2_000)
        shoot("welcome2")
        rule.onNodeWithText("Continue as Guest").performClick()
        after(2_000)
        shoot("welcome3")
    }
}
