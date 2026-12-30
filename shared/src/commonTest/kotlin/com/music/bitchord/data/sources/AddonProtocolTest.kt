package com.music.bitchord.data.sources

import com.music.bitchord.data.proxy.ProxyHttpClientCache
import com.music.bitchord.data.proxy.ProxyHttpClients
import com.music.bitchord.data.proxy.ProxyRouter
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.sources.addon.AddonClient
import com.music.bitchord.data.sources.addon.AddonOption
import com.music.bitchord.data.sources.segments.SegmentedAudio
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** The addon protocol as the original Android app speaks it, over a server that answers what each test says. */
class AddonProtocolTest {
    private val routes = mutableMapOf<String, Pair<Int, String>>()
    private val answers = mutableMapOf<String, (Url) -> Pair<Int, String>>()
    private val seen = mutableListOf<Url>()
    private val headers = mutableMapOf<String, String>()

    private fun server(block: suspend () -> Unit) = runTest {
        val original = ProxyHttpClients.cache
        val client = HttpClient(MockEngine { request ->
            seen += request.url
            val (code, text) = answers[request.url.encodedPath]?.invoke(request.url) ?: routes[request.url.encodedPath] ?: (404 to "")
            respond(text, HttpStatusCode.fromValue(code), headersOf(*headers.map { it.key to listOf(it.value) }.toTypedArray()))
        }) { followRedirects = false }
        ProxyHttpClients.cache = ProxyHttpClientCache(directClient = { client }, proxiedFactory = { client })
        try { block() } finally {
            ProxyHttpClients.cache = original; ProxyRouter.setSourceRoutes(emptyList())
            PlaybackCodecCapabilities.setAppleDolbyAvailable(false); PlaybackCodecCapabilities.setLosslessOutput(true)
        }
    }

    private fun route(path: String, text: String, code: Int = 200) { routes[path] = code to text }
    private fun manifest(more: String = "") = route("/manifest.json", """{"id":"com.test","name":"Test Addon","version":"2.1.0","resources":["search","stream"]$more}""")
    private fun source(picked: String = "") = AddonSource(SourceConfig(id = "a1", kind = SourceKind.ADDON, baseUrl = "https://addon.example", pickedQuality = picked))
    private fun asked(path: String) = seen.last { it.encodedPath == path }.parameters

    @Test fun healthNamesTheAddon() = server {
        manifest(); route("/search", """{"tracks":[]}""")
        assertEquals("Test Addon v2.1.0", assertIs<SourceHealth.Ok>(source().health()).detail)
    }

    @Test fun anAddonWithoutAManifestIsJudgedByItsSearch() = server {
        route("/search", """{"tracks":[{"id":"t1","title":"S","artist":"A"}]}""")
        assertIs<SourceHealth.Ok>(source().health())
        assertEquals(1, source().search("S", 10).size)
    }

    @Test fun nothingThereIsRejectedAndABadMinuteIsNot() = server {
        assertIs<SourceHealth.Rejected>(source().health())
        route("/manifest.json", "", 503); route("/search", "", 503)
        assertIs<SourceHealth.Unreachable>(source().health())
    }

    @Test fun anAddonForTheOfficialAppSaysSoAndIsLeftAlone() = server {
        manifest(""","bitchordAuth":true"""); route("/search", """{"tracks":[{"id":"t1","title":"S"}]}""")
        assertEquals(AddonClient.OFFICIAL_ONLY, assertIs<SourceHealth.Rejected>(source().health()).reason)
        assertTrue(source().search("S", 10).isEmpty())
        assertTrue(seen.none { it.encodedPath == "/search" })
    }

    /** Whether an addon helps is told song by song, and why where it does not. */
    @Test fun whatAnAddonDidForASongIsTold() = server {
        manifest()
        val lines = mutableListOf<String>(); SourceActivity.listen { lines += it }
        val target = TrackMatcher.Target("Low Tide", "Lena Vale", 200)
        suspend fun outcome() = SourceResolver.tryOut(source(), target)!!
        route("/search", """{"tracks":[{"id":"t9","title":"Something Else","artist":"Nobody","duration":200}]}""")
        assertEquals(SourceActivity.Outcome.NOT_THERE to "1 other results", outcome().let { it.outcome to it.detail })
        route("/search", "", 503); assertEquals(SourceActivity.Outcome.FAILED to "HTTP 503", outcome().let { it.outcome to it.detail })
        route("/search", """{"tracks":[{"id":"t1","title":"Low Tide","artist":"Lena Vale","duration":290}]}"""); assertEquals(SourceActivity.Outcome.OTHER_LENGTH, outcome().outcome)
        route("/search", """{"tracks":[{"id":"t1","title":"Low Tide","artist":"Lena Vale","duration":200}]}"""); route("/stream/t1", "", 403)
        assertEquals(SourceActivity.Outcome.NO_AUDIO to "HTTP 403", outcome().let { it.outcome to it.detail })
        route("/stream/t1", """{"url":"https://cdn.example/a.mp3","format":"mp3","bitrate":320}"""); assertEquals(SourceActivity.Outcome.COMPRESSED, outcome().outcome)
        route("/stream/t1", """{"url":"https://cdn.example/a.flac","format":"flac"}"""); assertEquals(SourceActivity.Outcome.FOUND, outcome().outcome)
        assertEquals(6, lines.size)
        StreamVerification.registerOpener { null }; assertEquals(SourceActivity.Outcome.UNREADABLE, outcome().outcome)
        StreamVerification.registerOpener { StreamFormat("mp3", 320) }; assertEquals(SourceActivity.Outcome.COMPRESSED, outcome().outcome)
        StreamVerification.registerOpener(null); SourceActivity.listen(null)
        assertTrue(lines.none { "cdn.example" in it }); assertTrue("addon" in lines[0] && "Low Tide" in lines[0])
    }

    /** An addon that never says how long a song is had every copy refused as another length. */
    @Test fun aCopyOfUnknownLengthIsStillACopy() = server {
        manifest(); route("/stream/t1", """{"url":"https://cdn.example/a.flac","format":"flac"}""")
        val target = TrackMatcher.Target("Low Tide", "Lena Vale", 200)
        suspend fun told() = SourceResolver.tryOut(source(), target)!!.let { it.outcome to it.detail }
        route("/search", """{"tracks":[{"id":"t1","title":"Low Tide","artist":"Lena Vale"}]}""")
        assertEquals(SourceActivity.Outcome.FOUND to "FLAC", told())
        // Not on the word of a row by somebody else, nor where its file says otherwise.
        route("/search", """{"tracks":[{"id":"t1","title":"Low Tide","artist":"Orla Finch"}]}"""); assertEquals(SourceActivity.Outcome.NOT_THERE, told().first)
        route("/search", """{"tracks":[{"id":"t1","title":"Low Tide","artist":"Lena Vale"}]}""")
        route("/stream/t1", """{"url":"https://cdn.example/a.flac","format":"flac","durationSec":262}""")
        assertEquals(SourceActivity.Outcome.OTHER_LENGTH to "4:22 ≠ 3:20", told())
    }

    /** A server that answers no question about a part of a file is said to be so, and its file still offered to be fetched whole. */
    @Test fun aFileThatCannotBeReadFromAfarIsLeftToWhoeverFetchesIt() = server {
        manifest(); route("/search", """{"tracks":[{"id":"t1","title":"Low Tide","artist":"Lena Vale","duration":200}]}""")
        val target = TrackMatcher.Target("Low Tide", "Lena Vale", 200)
        StreamVerification.register(object : StreamVerification.Verifier {
            override fun verify(url: String, headers: Map<String, String>, callback: StreamVerification.Callback) = callback.onResult(null, null, null, null)
        })
        try {
            suspend fun found(patient: Boolean) = SourceResolver.bestAcross(listOf(source()), target, StreamRequest.Lossless, waitForAll = patient)?.second?.url
            route("/stream/t1", """{"url":"https://cdn.example/a.flac","format":"flac"}""")
            assertEquals(SourceActivity.Outcome.UNREADABLE, SourceResolver.tryOut(source(), target)!!.outcome)
            assertEquals("https://cdn.example/a.flac", found(true)); assertNull(found(false))
            route("/stream/t1", """{"url":"https://cdn.example/b.mp3","format":"mp3"}"""); assertNull(source().let { it.release(); SourceResolver.bestAcross(listOf(it), target, StreamRequest.Lossless, waitForAll = true) })
        } finally { StreamVerification.register(null) }
    }

    @Test fun lengthsAreReadHoweverTheyAreWritten() = server {
        manifest()
        for (written in listOf(""""duration":200""", """"duration":200123""", """"duration":"3:20"""", """"durationMs":200123""", """"duration_ms":"200123"""", """"durationSeconds":200.4""")) {
            route("/search", """{"tracks":[{"id":"t1","title":"S","artist":"A",$written}]}""")
            assertEquals("3:20", source().search("S", 10).single().durationText, written)
        }
        route("/search", """{"tracks":[{"id":"t1","title":"S","artist":"A","duration":"n/a"}]}"""); assertNull(source().search("S", 10).single().durationText)
    }

    /** A song kept only at CD quality is answered 404 where 24 bits are asked for. */
    @Test fun aSongNotThereInTheBestCopyIsAskedForInTheNext() = server {
        manifest(""","settings":[{"key":"quality","options":[{"value":"cd","label":"FLAC 16-bit"},{"value":"hires","label":"24-bit"},"high"]}]""")
        answers["/stream/t1"] = { url -> if (url.parameters["quality"] == "cd") 200 to """{"url":"https://cdn.example/a.flac"}""" else 404 to "" }
        assertEquals("https://cdn.example/a.flac", source().stream("t1", StreamRequest.Lossless)?.url)
        assertEquals(listOf("hires", "cd"), seen.filter { it.encodedPath == "/stream/t1" }.map { it.parameters["quality"] })
        // Then with no word at all; and a limit is never stepped away from.
        seen.clear(); assertNull(source().stream("t2", StreamRequest.Lossless))
        assertEquals(listOf("hires", "cd", null), seen.filter { it.encodedPath == "/stream/t2" }.map { it.parameters["quality"] })
        seen.clear(); assertNull(source().stream("t2", StreamRequest.Best)); assertEquals(1, seen.count { it.encodedPath == "/stream/t2" })
        // Never above what was picked, and a server in trouble is not asked three times over.
        seen.clear(); assertNull(source("cd").stream("t3", StreamRequest.Lossless)); assertEquals(listOf("cd", null), seen.filter { it.encodedPath == "/stream/t3" }.map { it.parameters["quality"] })
        route("/stream/t4", "", 403); seen.clear(); assertNull(source().stream("t4", StreamRequest.Lossless)); assertEquals(1, seen.count { it.encodedPath == "/stream/t4" })
    }

    @Test fun theHighestCopyListedIsAskedFor() = server {
        manifest(""","settings":[{"key":"quality","default":"high","options":[{"value":"low","label":"96 kbps"},{"value":"lossless","label":"CD"},{"value":"hires","label":"24-bit / 192 kHz"},"high"]},{"key":"region","default":7}]""")
        route("/search", """{"tracks":[]}"""); route("/stream/t1", """{"url":"https://cdn.example/a.flac"}""")
        source().search("S", 10, request = StreamRequest.Lossless)
        assertEquals("hires", asked("/search")["quality"]); assertEquals("7", asked("/search")["region"])
        source().stream("t1", StreamRequest.Lossless)
        assertEquals("hires", asked("/stream/t1")["quality"])
        // A limit on what may be spent is not overruled, and neither is a pick.
        source("lossless").stream("t1", StreamRequest.Capped(128)); assertEquals("low", asked("/stream/t1")["quality"])
        source("lossless").stream("t1", StreamRequest.Lossless); assertEquals("lossless", asked("/stream/t1")["quality"])
        source("gone").stream("t1", StreamRequest.Lossless); assertEquals("hires", asked("/stream/t1")["quality"])
        // The search box asks for the best there is.
        source().search("S", 10); assertEquals("hires", asked("/search")["quality"])
    }

    @Test fun anAddonThatListsNothingGetsThePlainWord() = server {
        manifest(); route("/stream/t1", """{"url":"https://cdn.example/a.flac"}""")
        source().stream("t1", StreamRequest.Lossless)
        assertEquals("LOSSLESS", asked("/stream/t1")["quality"])
        source().stream("t1", StreamRequest.Best); assertEquals("HIGH", asked("/stream/t1")["quality"])
    }

    @Test fun listsWithNothingToGoByFallToTheirFirst() {
        fun of(vararg all: String) = AddonClient.highest(all.map { AddonOption(it) })
        assertEquals("a", of("a", "b")); assertNull(of())
        assertEquals("27", AddonClient.highest(listOf(AddonOption("5", "MP3 320"), AddonOption("6", "FLAC 16-bit"), AddonOption("7", "24-bit 96 kHz"), AddonOption("27", "24-bit 192 kHz"))))
        assertEquals("HI_RES_LOSSLESS", of("LOW", "HIGH", "LOSSLESS", "HI_RES_LOSSLESS", "DOLBY_ATMOS"))
    }

    @Test fun atmosIsAskedForOnlyWhereItCanBeHeard() = server {
        manifest(); route("/stream/t1", """{"url":"https://cdn.example/a.flac"}""")
        source().stream("t1", StreamRequest.Lossless); assertNull(asked("/stream/t1")["atmos"])
        PlaybackCodecCapabilities.setAppleDolbyAvailable(true)
        val wanted = AppSettings.dolbyAtmos.value
        source().stream("t1", StreamRequest.Lossless)
        assertEquals("auto".takeIf { wanted }, asked("/stream/t1")["atmos"])
        source().stream("t1", StreamRequest.Lossless, stereoOnly = true); assertNull(asked("/stream/t1")["atmos"])
    }

    @Test fun oneOddFieldDoesNotCostTheWholeAnswer() = server {
        manifest()
        route("/search", """{"tracks":[
            {"id":42,"title":"One","artist":[{"name":"A"},{"name":"B"}],"album":{"title":"Al"},"duration":"245","explicit":1,"audioQuality":"HI_RES_LOSSLESS"},
            {"id":"","title":"no id"},{"id":"x","title":""},
            {"id":"t2","title":"Two","artist":"A","durationSec":61.0,"format":"mp3","lossless":null},
            {"id":"t3","title":"Three","audioQuality":"LOW","audioModes":["DOLBY_ATMOS"]}]}""")
        val found = source().search("x", 10)
        assertEquals(listOf("One", "Two", "Three"), found.map { it.title })
        assertEquals("A, B", found[0].artist); assertEquals("Al", found[0].albumName); assertEquals("4:05", found[0].durationText); assertEquals(true, found[0].isExplicit)
        assertTrue(found[0].videoId.endsWith("::42"))
        assertEquals(listOf<String?>("LOSSLESS", "HIGH", "DOLBY"), found.map { it.sourceQuality })
        assertNull(found[1].isExplicit)
        assertEquals(2, source().search("x", 2).size)
    }

    @Test fun theRowsOwnAddressStandsInForAStream() = server {
        manifest(); route("/search", """{"tracks":[{"id":"t1","title":"S","duration":200,"format":"flac","streamURL":"https://cdn.example/x"}]}""")
        val one = source()
        assertNull(one.stream("t1", StreamRequest.Lossless))
        one.search("S", 5); one.clearCompletedTrackCalls()
        val stream = assertNotNull(one.stream("t1", StreamRequest.Lossless))
        assertEquals("https://cdn.example/x", stream.url); assertEquals(200, stream.durationSec); assertEquals(true, stream.format.isLossless)
        // An answer that only says why it has nothing is no answer either.
        route("/stream/t1", """{"error":"ARL required"}"""); one.clearCompletedTrackCalls()
        assertEquals("https://cdn.example/x", one.stream("t1", StreamRequest.Lossless)?.url)
    }

    @Test fun aSongInPiecesIsRecognisedByWhatTheAddonSays() = server {
        manifest(); route("/stream/t1", """{"url":"https://cdn.example/1/manifests/abc","format":"dash","quality":"Tidal · Hi-Res FLAC (DASH) 24-bit / 96 kHz","streamQuality":"[Tidal] HI_RES_LOSSLESS"}""")
        val stream = assertNotNull(source().stream("t1", StreamRequest.Lossless))
        assertEquals("flac", stream.format.codec); assertEquals(24, stream.format.bitDepth); assertEquals(96000, stream.format.sampleRateHz)
        assertTrue(SegmentedAudio.known(stream.url)); assertFalse(stream.belowRequest)
        route("/stream/t2", """{"url":"https://cdn.example/f","format":"flac","manifest":"none"}""")
        source().stream("t2", StreamRequest.Lossless); assertFalse(SegmentedAudio.known("https://cdn.example/f"))
    }

    @Test fun whatIsUnsaidIsReadFromTheAddress() = server {
        manifest(); route("/stream/t1", """{"url":"https://cdn.example/a_320.mp4","format":"mp4","quality":"320kbps"}""")
        val stream = assertNotNull(source().stream("t1", StreamRequest.Lossless))
        assertEquals(320, stream.format.kbps); assertEquals(false, stream.format.isLossless); assertTrue(stream.belowRequest)
        for (bad in listOf("ftp://x/y", "https://a.example/https://a.example/x", "nonsense")) {
            route("/stream/bad", """{"url":"$bad"}"""); assertNull(source().stream("bad", StreamRequest.Lossless), bad)
        }
    }

    @Test fun anAddonAskedTooOftenIsLeftInPeaceAndTheSongGoesOn() = server {
        manifest(); headers["Retry-After"] = "30"; route("/stream/t1", "", 429)
        val one = source()
        assertNull(one.stream("t1", StreamRequest.Lossless))
        val before = seen.size
        assertNull(one.stream("t2", StreamRequest.Lossless))
        assertEquals(before, seen.size)
    }

    @Test fun plainHttpOnTheInternetNeedsAYes() {
        val address = "http://data.example/addon"
        assertTrue(SourceHostPolicy.isPublicPlainHttp(address)); assertFalse(SourceHostPolicy.isPublicPlainHttp("http://192.168.1.4/a")); assertFalse(SourceHostPolicy.isPublicPlainHttp("https://data.example"))
        assertNotNull(SourceHostPolicy.refusalFor(address))
        try { SourceHostPolicy.setPlainHttpOptIn(true); assertNull(SourceHostPolicy.refusalFor(address)); assertNotNull(SourceHostPolicy.refusalFor("http://169.254.169.254/x")) }
        finally { SourceHostPolicy.setPlainHttpOptIn(false) }
    }
}
