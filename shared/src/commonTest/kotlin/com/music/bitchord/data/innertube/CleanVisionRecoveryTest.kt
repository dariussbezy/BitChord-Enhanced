package com.music.bitchord.data.innertube

import com.music.bitchord.data.http.ProbeResult
import kotlinx.coroutines.test.runTest
import kotlin.test.*

/**
 * A signed-out listener whose first links are refused.
 *
 * From a report of a first launch: every client answered `playability:ERROR`
 * but the anonymous one, whose link googlevideo refused. That client was set
 * aside for ten minutes, so nothing was left to play the song, Retry said the
 * same from memory, and only restarting the app brought the client back.
 */
class CleanVisionRecoveryTest {
    /** Visitors are numbered as they are minted, and [refuses] says whose links are refused for which track. */
    private suspend fun fixture(refuses: (visitor: Int, track: String) -> Boolean, body: suspend (asked: MutableList<String>) -> Unit) {
        val extract = StreamResolver.extraction; val rebuild = StreamResolver.rebuild; val probe = StreamResolver.sustainedProbe
        val mint = CleanVisionClient.mintVisitor; val transport = CleanVisionClient.transport
        fun clear() {
            StreamResolver.resetSustainedTrustForTest(); UpstreamPlaybackExtractor.resetRefusalsForTest()
            Innertube.cookie = null; StreamResolver.onSessionChanged(); CleanVisionClient.forgetVisitor()
        }
        try {
            clear()
            var visitors = 0
            val asked = mutableListOf<String>()
            CleanVisionClient.mintVisitor = { "${++visitors}" }
            CleanVisionClient.transport = { request, visitor ->
                val track = Regex("\"videoId\":\"([^\"]+)\"").find(request)!!.groupValues[1]
                asked += "$track@$visitor"
                """{"playabilityStatus":{"status":"OK"},"videoDetails":{"lengthSeconds":"215"},"streamingData":{"adaptiveFormats":[
                    {"itag":140,"mimeType":"audio/mp4; codecs=\"mp4a.40.2\"","bitrate":130000,
                     "url":"https://rr1---sn-abc.googlevideo.com/videoplayback?itag=140&clen=2000000&track=$track&visitor=$visitor&ask=${asked.size}"}]}}"""
            }
            StreamResolver.sustainedProbe = { url, _ ->
                val visitor = url.substringAfter("visitor=").substringBefore("&").toInt(); val track = url.substringAfter("track=").substringBefore("&")
                if (refuses(visitor, track)) ProbeResult(403, "text/html", false) else ProbeResult(206, "audio/mp4", true)
            }
            StreamResolver.extraction = { id, ceiling, codec ->
                UpstreamPlaybackExtractor.extractWithPaths(id, ceiling, codec, authenticated = false,
                    cleanVision = UpstreamPlaybackExtractor::cleanFirst, vendor = { _, _, _ -> throw IllegalStateException("This track is unavailable.") })
            }
            // The network half of a rebuild is left out.
            StreamResolver.rebuild = { UpstreamPlaybackExtractor.forgiveClean(it) }
            body(asked)
        } finally {
            StreamResolver.extraction = extract; StreamResolver.rebuild = rebuild; StreamResolver.sustainedProbe = probe
            CleanVisionClient.mintVisitor = mint; CleanVisionClient.transport = transport
            clear()
        }
    }

    @Test fun aRefusedLinkIsAskedForAgainAsSomebodyElse() = runTest {
        fixture({ visitor, _ -> visitor == 1 }) { asked ->
            assertEquals(CleanVisionClient.PROFILE, StreamResolver.resolve("song")?.clientName)
            assertEquals(listOf("song@1", "song@2"), asked)
        }
    }

    @Test fun refusedSongsDoNotSilenceTheOnesAfterThem() = runTest {
        // Three that will not play, as the first rows of a page looked up ahead.
        fixture({ _, track -> track.startsWith("bad") }) { asked ->
            repeat(3) { assertFails { StreamResolver.resolve("bad$it") } }
            assertEquals(CleanVisionClient.PROFILE, StreamResolver.resolve("good")?.clientName)
            // And one that is refused is not asked for without end.
            assertTrue(asked.count { it.startsWith("bad0@") } <= 3, asked.toString())
        }
    }

    @Test fun aRebuiltSessionAsksTheAnonymousClientAgain() = runTest {
        var refusing = true
        fixture({ _, _ -> refusing }) { _ ->
            assertFails { StreamResolver.resolve("song") }
            refusing = false
            StreamResolver.rebuildSession("song")
            assertEquals(CleanVisionClient.PROFILE, StreamResolver.resolve("song")?.clientName)
        }
    }

    @Test fun retryIsNotAnsweredFromMemory() = runTest {
        var refusing = true
        fixture({ _, _ -> refusing }) { asked ->
            assertFails { StreamResolver.resolve("song") }
            StreamResolver.rebuildSession("song")
            assertFails { StreamResolver.resolve("song") }
            val before = asked.size
            // Everything that asks by itself gets the answer already given.
            assertFails { StreamResolver.resolve("song") }
            assertEquals(before, asked.size)
            refusing = false
            StreamResolver.askAnew("song")
            assertEquals(CleanVisionClient.PROFILE, StreamResolver.resolve("song")?.clientName)
        }
    }
}
