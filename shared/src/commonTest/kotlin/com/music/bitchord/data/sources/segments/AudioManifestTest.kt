package com.music.bitchord.data.sources.segments

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AudioManifestTest {
    private val at = "https://cdn.example/songs/42/list.mpd?token=a"

    @Test fun aTimelineNamesEveryPiece() {
        val song = AudioManifest.dash("""<?xml version="1.0"?><!-- > --><MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="static" mediaPresentationDuration="PT3M20.5S"><Period>
          <AdaptationSet contentType="video"><Representation id="v" bandwidth="9000000" codecs="avc1"/></AdaptationSet>
          <AdaptationSet contentType="audio" mimeType="audio/mp4"><SegmentTemplate timescale="48000" initialization="${'$'}RepresentationID${'$'}/i.mp4?a=1&amp;b=2" media="${'$'}RepresentationID${'$'}/${'$'}Number%05d${'$'}-${'$'}Time${'$'}.m4s" startNumber="3">
            <SegmentTimeline><S t="0" d="192000" r="1"/><S d="96000"/></SegmentTimeline></SegmentTemplate>
            <Representation id="aac" codecs="mp4a.40.2" bandwidth="320000" audioSamplingRate="44100"/>
            <Representation id="hi" codecs="flac" bandwidth="2800000" audioSamplingRate="96000"/>
            <Representation id="cd" codecs="flac" bandwidth="900000" audioSamplingRate="44100"/>
            <Representation id="dolby" codecs="ec-3" bandwidth="768000" audioSamplingRate="48000"/></AdaptationSet></Period></MPD>""", at)
        assertEquals(listOf("hi/i.mp4?a=1&b=2", "hi/00003-0.m4s", "hi/00004-192000.m4s", "hi/00005-384000.m4s").map { "https://cdn.example/songs/42/$it" }, song.pieces.map { it.url })
        assertTrue(song.hasHeader); assertEquals("flac", song.codec); assertEquals(2800, song.kbps); assertEquals(96000, song.sampleRateHz); assertEquals(200.5, song.seconds)
    }

    private fun simple(inside: String, set: String = "", more: String = "") =
        """<MPD mediaPresentationDuration="PT10S"><BaseURL>https://other.example/a/</BaseURL><Period><AdaptationSet mimeType="audio/mp4" $set>$more$inside</AdaptationSet></Period></MPD>"""

    @Test fun theOtherWaysOfNamingPieces() {
        val counted = AudioManifest.dash(simple("""<Representation id="1" codecs="flac"><SegmentTemplate timescale="10" duration="40" initialization="i" media="${'$'}Number${'$'}"/></Representation>"""), at)
        assertEquals(listOf("i", "1", "2", "3"), counted.pieces.map { it.url.substringAfterLast('/') })
        val listed = AudioManifest.dash(simple("""<Representation id="1" codecs="mp4a.40.2"><SegmentList><Initialization sourceURL="h"/><SegmentURL media="p1"/><SegmentURL mediaRange="10-19"/></SegmentList></Representation>"""), at)
        assertEquals(listOf(Piece("https://other.example/a/h"), Piece("https://other.example/a/p1"), Piece("https://other.example/a/", 10, 19)), listed.pieces)
        val whole = AudioManifest.dash(simple("""<Representation id="1" codecs="flac"><BaseURL>song.mp4</BaseURL><SegmentBase indexRange="1-2"/></Representation>"""), at)
        assertEquals(listOf(Piece("https://other.example/a/song.mp4")), whole.pieces); assertEquals(false, whole.hasHeader)
    }

    @Test fun aLimitIsKept() {
        val all = simple("""<Representation id="l" codecs="mp4a.40.2" bandwidth="96000"><BaseURL>l</BaseURL></Representation><Representation id="h" codecs="mp4a.40.2" bandwidth="256000"><BaseURL>h</BaseURL></Representation><Representation id="f" codecs="flac" bandwidth="900000"><BaseURL>f</BaseURL></Representation>""")
        fun of(wish: Wish) = AudioManifest.dash(all, at, wish).pieces[0].url.last()
        assertEquals('f', of(Wish())); assertEquals('h', of(Wish(lossless = false))); assertEquals('l', of(Wish(160, false))); assertEquals('l', of(Wish(48, false)))
    }

    @Test fun whatCannotBePlayedIsRefused() {
        assertFailsWith<ManifestException> { AudioManifest.dash(simple("""<Representation id="1" codecs="flac"><BaseURL>a</BaseURL></Representation>""", more = "<ContentProtection schemeIdUri=\"x\"/>"), at) }
        assertFailsWith<ManifestException> { AudioManifest.dash(simple("""<Representation id="1" codecs="ec-3"><BaseURL>a</BaseURL></Representation>"""), at) }
        assertFailsWith<ManifestException> { AudioManifest.dash("<html></html>", at) }
        assertFailsWith<ManifestException> { AudioManifest.hls("#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"k\"\n#EXTINF:4,\na.ts\n#EXT-X-ENDLIST", at) }
        assertFailsWith<ManifestException> { AudioManifest.hls("#EXTM3U\n#EXTINF:4,\na.ts\n", at) }
    }

    @Test fun anHlsListLeadsToItsBestSound() {
        val text = "#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"hi\",NAME=\"a\",DEFAULT=YES,URI=\"hi/a.m3u8\"\n" +
            "#EXT-X-STREAM-INF:BANDWIDTH=300000,CODECS=\"mp4a.40.2\"\nlow.m3u8\n#EXT-X-STREAM-INF:AVERAGE-BANDWIDTH=1200000,BANDWIDTH=1500000,CODECS=\"fLaC\",AUDIO=\"hi\"\nv.m3u8\n"
        val best = AudioManifest.variant(text, "https://h.example/x/m.m3u8")!!
        assertEquals("https://h.example/x/hi/a.m3u8", best.url); assertEquals(1200, best.kbps)
        assertEquals("https://h.example/x/low.m3u8", AudioManifest.variant(text, "https://h.example/x/m.m3u8", Wish(lossless = false))!!.url)
        val song = AudioManifest.hls("#EXTM3U\r\n#EXT-X-MAP:URI=\"i.mp4\",BYTERANGE=\"100@0\"\r\n#EXTINF:4.5,\r\n#EXT-X-BYTERANGE:50@100\r\ns.mp4\r\n#EXTINF:3.5,\r\n#EXT-X-BYTERANGE:60\r\ns.mp4\r\n#EXT-X-ENDLIST\r\n", best.url, best)
        assertEquals(listOf(Piece("https://h.example/x/hi/i.mp4", 0, 99), Piece("https://h.example/x/hi/s.mp4", 100, 149), Piece("https://h.example/x/hi/s.mp4", 150, 209)), song.pieces)
        assertEquals(8.0, song.seconds); assertNull(AudioManifest.variant("#EXTM3U\n#EXTINF:1,\na\n#EXT-X-ENDLIST", at))
    }

    @Test fun aDocumentIsKnownByItsOpening() {
        assertEquals(ManifestKind.HLS, AudioManifest.kindOf("\uFEFF#EXTM3U\n".encodeToByteArray()))
        assertEquals(ManifestKind.DASH, AudioManifest.kindOf("<?xml version='1.0'?>\n<mpd:MPD xmlns:mpd='x'>".encodeToByteArray()))
        assertNull(AudioManifest.kindOf("fLaC".encodeToByteArray())); assertNull(AudioManifest.kindOf("<html><body>".encodeToByteArray()))
    }

    // ---- Taking the sound out ----------------------------------------------

    private fun box(name: String, vararg inside: ByteArray): ByteArray {
        val body = inside.fold(ByteArray(0)) { a, b -> a + b }; return int(body.size + 8) + name.encodeToByteArray() + body
    }
    private fun int(value: Int) = byteArrayOf((value shr 24).toByte(), (value shr 16).toByte(), (value shr 8).toByte(), value.toByte())
    private fun header(entry: ByteArray) = box("ftyp", "iso5".encodeToByteArray()) + box("moov",
        box("trak", box("mdia", box("minf", box("stbl", box("stsd", int(0), int(1), entry))))), box("mvex"))
    /** 96 kHz, 24 bits, two channels. */
    private val info = ByteArray(34).also { it[10] = 0x17; it[11] = 0x70; it[12] = 0x03; it[13] = 0x70 }
    private val flac = header(box("fLaC", ByteArray(28), box("dfLa", int(0), byteArrayOf(0x80.toByte(), 0, 0, 34), info)))
    private fun piece(sound: ByteArray, vararg sizes: Int) = box("styp", ByteArray(4)).let { start ->
        fun moof(offset: Int) = box("moof", box("mfhd", int(0), int(1)), box("traf", box("tfhd", int(0x020000), int(1)), box("trun", int(0x201), int(sizes.size), int(offset), *sizes.map(::int).toTypedArray())))
        start + moof(moof(0).size + 8) + box("mdat", sound)
    }

    @Test fun flacComesOutAsAFlacFileHoweverTheBytesArrive() {
        val one = byteArrayOf(-1, -8, 1, 2, 3); val two = byteArrayOf(-1, -8, 4, 5)
        for (step in listOf(1, 7, 64, 100_000)) {
            val out = Unwrap(2.0); var file = ByteArray(0)
            for (part in listOf(flac, piece(one, 5), piece(two, 4))) { out.pieceStarts(); var at = 0; while (at < part.size) { file += out.push(part.copyOfRange(at, minOf(part.size, at + step))); at += step } }
            file += out.finish()
            assertEquals("flac", out.extension); assertEquals(SoundFacts("flac", 96000, 24), out.facts)
            assertEquals("fLaC", file.decodeToString(0, 4)); assertContentEquals(one + two, file.copyOfRange(42, file.size))
            // 2 s at 96 kHz, so that the song knows how long it is.
            assertEquals(192_000, (file[22].toInt() and 0xFF shl 24) or (file[23].toInt() and 0xFF shl 16) or (file[24].toInt() and 0xFF shl 8) or (file[25].toInt() and 0xFF))
        }
    }

    @Test fun aacComesOutWithAHeaderOnEveryFrame() {
        val config = byteArrayOf(3, 22, 0, 0, 0, 4, 17) + byteArrayOf(0x40, 0x15) + ByteArray(11) + byteArrayOf(5, 2, 0x12, 0x10)
        val out = Unwrap(null)
        var file = out.push(header(box("mp4a", ByteArray(28), box("esds", int(0), config))))
        file += out.push(piece(byteArrayOf(1, 2, 3, 4, 5), 2, 3))
        assertEquals("aac", out.extension); assertEquals(SoundFacts("aac", 44100), out.facts); assertEquals(5 + 14, file.size)
        assertEquals(0xF1.toByte(), file[1]); assertEquals(9, file[4].toInt() shl 3 or (file[5].toInt() and 0xFF shr 5)); assertContentEquals(byteArrayOf(1, 2), file.copyOfRange(7, 9)); assertContentEquals(byteArrayOf(3, 4, 5), file.copyOfRange(16, 19))
    }

    @Test fun aProtectedSongIsRefusedAndAnOrdinaryFileGoesThroughUntouched() {
        assertFailsWith<ManifestException> { Unwrap(null).push(header(box("enca", ByteArray(28)))) }
        val plain = box("ftyp", ByteArray(4)) + box("moov", box("trak", box("mdia", box("minf", box("stbl", box("stsd", int(0), int(1), box("alac", ByteArray(28)))))))) + box("mdat", ByteArray(50) { it.toByte() })
        val out = Unwrap(null); assertContentEquals(plain, out.push(plain)); assertEquals("m4a", out.extension); assertEquals("alac", out.facts?.codec)
    }

    @Test fun theTagOnEveryPackedPieceIsLeftOut() {
        val tag = "ID3".encodeToByteArray() + byteArrayOf(4, 0, 0, 0, 0, 0, 3, 9, 9, 9); val sound = byteArrayOf(-1, 0xF1.toByte(), 0x50) + ByteArray(20) { 7 }
        val out = Unwrap(null); var file = ByteArray(0)
        repeat(2) { out.pieceStarts(); file += out.push(tag + sound) }
        assertEquals("aac", out.extension); assertContentEquals(sound + sound, file)
    }
}
