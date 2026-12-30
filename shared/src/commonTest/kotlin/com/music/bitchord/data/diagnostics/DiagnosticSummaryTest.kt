package com.music.bitchord.data.diagnostics

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DiagnosticSummaryTest {
    private val day = "2026-12-30T"

    /** Taken down from a phone: four songs, and what became of each. */
    private val log = """
        RUN 1.log (clean exit)
        RUN START version=1.3.0
        ${day}13:13:14Z media=aaaaaaaaaaa resolved youtube 132 kbps "Hai Saruta-Ma O Data"
        ${day}13:13:14Z media=aaaaaaaaaaa quality-start source=youtube measured_codec=Opus measured_rate=48000
        ${day}13:13:14Z media=aaaaaaaaaaa latency: tap→resolved 3371ms, →first buffer 3579ms, →first audible 3833ms (cold)
        ${day}13:13:16Z addon Muzo: found "Hai Saruta-Ma O Data" FLAC · 16-bit · 44.1 kHz
        ${day}13:13:18Z media=aaaaaaaaaaa recording identity accepted=true distance=0.036 worst=0.037 offset=0.00s
        ${day}13:13:51Z media=bbbbbbbbbbb quality-start source=youtube measured_codec=Opus measured_rate=48000
        ${day}13:13:51Z INFO voice opened: title="Te vreau" requested_start=0.000s
        ${day}13:13:55Z media=bbbbbbbbbbb recording identity accepted=true distance=0.000 worst=0.001 offset=0.00s
        ${day}13:14:01Z media=bbbbbbbbbbb upgraded to FLAC · lossless in place at 9942ms
        ${day}13:14:20Z media=ccccccccccc resolved youtube 143 kbps "La Roma Sau Paris"
        ${day}13:14:20Z media=ccccccccccc quality-start source=youtube measured_codec=Opus measured_rate=48000
        ${day}13:14:21Z addon Muzo: no_audio "La Roma Sau Paris" HTTP 404
        ${day}13:14:22Z main thread queue delay: 131 ms
        ${day}13:15:00Z media=ddddddddddd resolved youtube 150 kbps "Alta Varianta"
        ${day}13:15:00Z media=ddddddddddd quality-start source=youtube measured_codec=Opus measured_rate=48000
        ${day}13:15:02Z addon Muzo: found "Alta Varianta" FLAC
        ${day}13:15:09Z media=ddddddddddd recording identity accepted=false distance=0.214 worst=0.288 offset=0.10s
        ${day}13:15:30Z lyrics: the word timing model did not answer in 60 s, opening it anew
        ${day}13:15:40Z WARN decoder dropped 3 packet(s) at 12.00s
        RUN CLEAN EXIT
    """.trimIndent()

    @Test fun everySongIsAccountedFor() {
        val said = DiagnosticSummary.of(log, "output=OutputHealthRec(callbackUnderruns: 2, outputXruns: 0)")
        fun has(text: String) = assertTrue(text in said, "$text\n$said")
        has("a fault of the app: Hai Saruta-Ma O Data")
        has("Hai Saruta-Ma O Data: stayed on YouTube · 132 kbps. Why: a checked copy was ready")
        has("Word timing hung, and was started again by itself")
        has("Te vreau: plays FLAC · lossless after 10 s")
        has("La Roma Sau Paris: stayed on YouTube · 143 kbps. Why: Muzo lists it, but its server has no file for it")
        has("Alta Varianta: stayed on YouTube · 150 kbps. Why: the addon's copy is another recording (21% different")
        has("Muzo: 3 songs asked for. 2 found, 1 listed without a file on its server")
        has("The sound skipped"); has("the phone was too busy (2 times)"); has("Hai Saruta-Ma O Data 3.8 s")
        assertFalse("output stuttered" in said); assertFalse("stood still" in said); assertFalse("without closing" in said)
    }

    /** Skipped before it could be put in, or ended with the app: a copy is not forgotten for that. */
    @Test fun aSongLeftInTimeIsNoFault() {
        val said = DiagnosticSummary.of("""
            13:13:14.120 media=aaaaaaaaaaa resolved youtube 132 kbps "Low Tide"
            13:13:14.121 media=aaaaaaaaaaa quality-start measured_codec=opus
            13:13:20.500 addon Muzo: found "Low Tide" FLAC
            13:13:24.000 media=aaaaaaaaaaa the other copy: same=true distance=0.036 worst=0.037 offset=0.00 s
            13:13:26.000 media=bbbbbbbbbbb resolved cache FLAC · lossless "Neon Harbour"
            13:13:26.000 media=bbbbbbbbbbb quality-start measured_codec=FLAC
            13:14:26.000 lyrics: ready
        """.trimIndent())
        assertTrue("  None." in said.substringBefore("Songs played"), said)
        assertTrue("Low Tide: stayed on YouTube · 132 kbps. Why: Muzo has it, but the song was left after 12 s" in said, said)
        assertTrue("Neon Harbour: plays FLAC · lossless" in said, said)
    }

    @Test fun nothingToSayIsSaid() {
        val said = DiagnosticSummary.of("")
        assertTrue("Problems found\n  None." in said && "None was asked for a song." in said, said)
    }
}
