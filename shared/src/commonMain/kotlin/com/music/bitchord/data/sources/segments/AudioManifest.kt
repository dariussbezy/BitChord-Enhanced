package com.music.bitchord.data.sources.segments

import io.ktor.http.URLBuilder
import io.ktor.http.takeFrom
import kotlin.math.ceil

/**
 * Songs that add-ons serve in pieces: a DASH or HLS document naming the pieces
 * instead of one file. It is how most catalogues hand out their best copies.
 * Read here, joined by [SegmentedAudio], so the engine gets one ordinary file
 * and everything it does (the mix, the equalizer, word timing) works on it.
 */
internal data class Piece(val url: String, val from: Long? = null, val to: Long? = null)

internal data class Rendition(
    val pieces: List<Piece>,
    /** The first piece is a header the others cannot be read without. */
    val hasHeader: Boolean,
    val codec: String?,
    val kbps: Int?,
    val sampleRateHz: Int?,
    val seconds: Double?,
)

/** A document that is no use here, with a reason for the log. */
internal class ManifestException(message: String) : Exception(message)

internal enum class ManifestKind { DASH, HLS }

/** How much is wanted. Null means the best there is. */
internal data class Wish(val maxKbps: Int? = null, val lossless: Boolean = true)

internal object AudioManifest {
    fun kindOf(head: ByteArray): ManifestKind? {
        val text = head.decodeToString(0, minOf(head.size, 2048)).trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        return when {
            text.startsWith("#EXTM3U") -> ManifestKind.HLS
            text.startsWith("<") && Regex("<(\\w+:)?MPD[\\s>]").containsMatchIn(text) -> ManifestKind.DASH
            else -> null
        }
    }

    fun looksLikeOne(url: String): Boolean = url.substringBefore('?').substringBefore('#').lowercase().let {
        it.endsWith(".mpd") || it.endsWith(".m3u8")
    }

    internal fun resolve(base: String, address: String): String =
        if (address.isBlank()) base
        // The document's own question is not its neighbours'.
        else URLBuilder(base.substringBefore('#').substringBefore('?')).apply { takeFrom(address) }.build().toString()

    // ---- Which one ---------------------------------------------------------

    /** 3 for bit-exact, 2 for lossy, 0 for what the engine has no decoder for. */
    internal fun rank(codec: String?): Int {
        val name = codec.orEmpty().lowercase()
        return when {
            listOf("ec-3", "ec-4", "eac3", "ac-3", "ac3", "ac-4", "ac4", "dts", "mha1", "mhm1").any { name.startsWith(it) } -> 0
            // Extended HE-AAC: a different coder under AAC's name.
            name.startsWith("mp4a.40.42") -> 0
            name.startsWith("flac") || name.startsWith("fla") || name.startsWith("alac") -> 3
            else -> 2
        }
    }

    internal fun <T> choose(all: List<T>, wish: Wish, codec: (T) -> String?, kbps: (T) -> Int?, rate: (T) -> Int?): T? {
        val playable = all.filter { rank(codec(it)) > 0 }
        val allowed = playable.filter { (wish.lossless || rank(codec(it)) < 3) && (wish.maxKbps == null || (kbps(it) ?: 0) <= wish.maxKbps) }
        val best = compareBy<T>({ rank(codec(it)) }, { rate(it)?.takeIf { _ -> rank(codec(it)) == 3 } ?: 0 }, { kbps(it) ?: 0 })
        // Nothing small enough: the smallest there is, sooner than silence.
        return allowed.maxWithOrNull(best) ?: playable.minByOrNull { kbps(it) ?: Int.MAX_VALUE }
    }

    // ---- DASH --------------------------------------------------------------

    private class Track(
        val sets: Element, val one: Element, val period: Element, val bases: List<String>, val seconds: Double?,
    ) {
        val codec = one["codecs"] ?: sets["codecs"]
        val mime = one["mimeType"] ?: sets["mimeType"]
        val kbps = one["bandwidth"]?.toLongOrNull()?.let { (it / 1000).toInt() }
        val rate = (one["audioSamplingRate"] ?: sets["audioSamplingRate"])?.trim()?.substringBefore(' ')?.toIntOrNull()
    }

    fun dash(text: String, url: String, wish: Wish = Wish()): Rendition {
        val mpd = Markup.read(text)?.takeIf { it.name == "MPD" } ?: throw ManifestException("Unreadable DASH document")
        if (mpd["type"] == "dynamic" && mpd["mediaPresentationDuration"] == null) throw ManifestException("Live DASH")
        val whole = mpd["mediaPresentationDuration"]?.let(::seconds)
        val periods = mpd.all("Period").ifEmpty { throw ManifestException("DASH document without a period") }
        val chosen = periods.mapIndexed { index, period ->
            val length = period["duration"]?.let(::seconds) ?: whole?.takeIf { periods.size == 1 }
            val tracks = period.all("AdaptationSet").filter { set ->
                val kind = set["contentType"] ?: set["mimeType"] ?: set.all("Representation").firstOrNull()?.get("mimeType") ?: "audio"
                kind.startsWith("audio") || kind.startsWith("application/mp4")
            }.flatMap { set ->
                set.all("Representation").map { one ->
                    if (set.all("ContentProtection").isNotEmpty() || one.all("ContentProtection").isNotEmpty()) throw ManifestException("The song is protected")
                    val bases = listOf(mpd, period, set, one).mapNotNull { it.all("BaseURL").firstOrNull()?.text?.trim()?.takeIf(String::isNotEmpty) }
                    Track(set, one, period, bases, length)
                }
            }
            val track = choose(tracks, wish, { it.codec }, { it.kbps }, { it.rate })
                ?: throw ManifestException(if (tracks.isEmpty()) "DASH document without audio" else "Dolby only")
            Triple(index, track, pieces(track, url))
        }
        val first = chosen.first().second
        // A song cut into several periods goes on with the same coder and header, or it is not one song.
        if (chosen.any { it.second.codec != first.codec }) throw ManifestException("The parts of the song differ")
        val header = chosen.first().third.second
        val pieces = chosen.flatMap { (index, _, found) -> if (index > 0 && header) found.first.drop(1) else found.first }
        return Rendition(pieces, header, first.codec ?: first.mime, first.kbps, first.rate,
            whole ?: chosen.mapNotNull { it.second.seconds }.takeIf { it.isNotEmpty() }?.sum())
    }

    private fun pieces(track: Track, url: String): Pair<List<Piece>, Boolean> {
        val base = track.bases.fold(url) { at, next -> resolve(at, next) }
        fun layer(name: String) = listOf(track.one, track.sets, track.period).mapNotNull { it.all(name).firstOrNull() }

        val templates = layer("SegmentTemplate")
        if (templates.isNotEmpty()) {
            fun attribute(name: String) = templates.firstNotNullOfOrNull { it[name] }
            val scale = attribute("timescale")?.toLongOrNull()?.takeIf { it > 0 } ?: 1L
            val start = attribute("startNumber")?.toLongOrNull() ?: 1L
            val media = attribute("media") ?: throw ManifestException("DASH template without an address")
            val spans = templates.firstNotNullOfOrNull { it.all("SegmentTimeline").firstOrNull() }?.let { timeline(it, track, scale, attribute("presentationTimeOffset")?.toLongOrNull() ?: 0) }
                ?: run {
                    val length = attribute("duration")?.toLongOrNull()?.takeIf { it > 0 } ?: throw ManifestException("DASH template without a length")
                    val total = track.seconds ?: throw ManifestException("DASH template without an end")
                    val count = ceil(total * scale / length - 1e-6).toLong()
                    if (count !in 1..MAX_PIECES) throw ManifestException("DASH document with $count pieces")
                    List(count.toInt()) { (attribute("presentationTimeOffset")?.toLongOrNull() ?: 0) + it * length }
                }
            val fill = { address: String, number: Long, time: Long -> resolve(base, fill(address, track, number, time)) }
            val header = attribute("initialization") ?: templates.firstNotNullOfOrNull { it.all("Initialization").firstOrNull()?.get("sourceURL") }
            val body = spans.mapIndexed { index, time -> Piece(fill(media, start + index, time)) }
            return (listOfNotNull(header?.let { Piece(fill(it, start, 0)) }) + body) to (header != null)
        }

        layer("SegmentList").firstOrNull()?.let { list ->
            val header = list.all("Initialization").firstOrNull()?.let { piece(base, it["sourceURL"], it["range"]) }
            val body = list.all("SegmentURL").map { piece(base, it["media"], it["mediaRange"]) }
            if (body.isEmpty() || body.size > MAX_PIECES) throw ManifestException("DASH list with ${body.size} pieces")
            return (listOfNotNull(header) + body) to (header != null)
        }

        // One file, with an index inside that is of no interest here.
        if (track.bases.isEmpty()) throw ManifestException("DASH document without an address")
        return listOf(Piece(base)) to false
    }

    private fun timeline(line: Element, track: Track, scale: Long, offset: Long): List<Long> {
        val times = mutableListOf<Long>()
        var at = 0L
        val marks = line.all("S")
        marks.forEachIndexed { index, mark ->
            mark["t"]?.toLongOrNull()?.let { at = it }
            val length = mark["d"]?.toLongOrNull()?.takeIf { it > 0 } ?: throw ManifestException("DASH timeline without a length")
            var again = mark["r"]?.toLongOrNull() ?: 0
            // As often as fits before the next mark, or the end.
            if (again < 0) {
                val end = marks.getOrNull(index + 1)?.get("t")?.toLongOrNull() ?: track.seconds?.let { offset + (it * scale).toLong() }
                    ?: throw ManifestException("DASH timeline without an end")
                again = (end - at + length - 1) / length - 1
            }
            if (again + times.size > MAX_PIECES) throw ManifestException("DASH timeline with too many pieces")
            repeat((again + 1).toInt()) { times += at; at += length }
        }
        return times.ifEmpty { throw ManifestException("Empty DASH timeline") }
    }

    private fun fill(address: String, track: Track, number: Long, time: Long): String =
        Regex("\\$(RepresentationID|Number|Time|Bandwidth)?(%0(\\d+)d)?\\$").replace(address) { found ->
            val value = when (found.groupValues[1]) {
                "" -> return@replace "$"
                "RepresentationID" -> return@replace track.one["id"].orEmpty()
                "Number" -> number
                "Time" -> time
                else -> track.one["bandwidth"]?.toLongOrNull() ?: 0
            }
            value.toString().padStart(found.groupValues[3].toIntOrNull()?.coerceAtMost(20) ?: 0, '0')
        }

    private fun piece(base: String, address: String?, range: String?): Piece {
        val ends = range?.split('-')?.map { it.trim().toLongOrNull() }
        return Piece(if (address.isNullOrBlank()) base else resolve(base, address), ends?.getOrNull(0), ends?.getOrNull(1))
    }

    /** "PT3M41.5S". */
    internal fun seconds(text: String): Double? {
        val found = Regex("P(?:(\\d+)D)?(?:T(?:(\\d+)H)?(?:(\\d+)M)?(?:([\\d.]+)S)?)?").matchEntire(text.trim()) ?: return null
        val (days, hours, minutes, rest) = found.destructured
        return (((days.toDoubleOrNull() ?: 0.0) * 24 + (hours.toDoubleOrNull() ?: 0.0)) * 60 + (minutes.toDoubleOrNull() ?: 0.0)) * 60 + (rest.toDoubleOrNull() ?: 0.0)
    }

    // ---- HLS ---------------------------------------------------------------

    internal data class Variant(val url: String, val codec: String?, val kbps: Int?, val rate: Int?)

    /** The list to read next, when this one only names other lists. */
    fun variant(text: String, url: String, wish: Wish = Wish()): Variant? {
        val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.none { it.startsWith("#EXT-X-STREAM-INF") }) return null
        if (lines.any { it.startsWith("#EXT-X-SESSION-KEY") }) throw ManifestException("The song is protected")
        val groups = lines.filter { it.startsWith("#EXT-X-MEDIA:") }.map { attributes(it.substringAfter(':')) }
            .filter { it["TYPE"] == "AUDIO" && !it["URI"].isNullOrBlank() }
        val found = lines.mapIndexedNotNull { index, line ->
            if (!line.startsWith("#EXT-X-STREAM-INF:")) return@mapIndexedNotNull null
            val about = attributes(line.substringAfter(':'))
            val address = lines.drop(index + 1).firstOrNull { !it.startsWith("#") } ?: return@mapIndexedNotNull null
            val sound = about["CODECS"]?.split(',')?.map { it.trim() }?.firstOrNull { !Regex("avc|hvc|hev|vp0?9|av01|dvh").containsMatchIn(it) }
            // Sound listed on its own is taken without the picture beside it.
            val own = about["AUDIO"]?.let { group -> groups.filter { it["GROUP-ID"] == group }.let { all -> all.firstOrNull { it["DEFAULT"] == "YES" } ?: all.firstOrNull() } }
            Variant(resolve(url, own?.get("URI") ?: address), sound, (about["AVERAGE-BANDWIDTH"] ?: about["BANDWIDTH"])?.toLongOrNull()?.let { (it / 1000).toInt() },
                own?.get("SAMPLE-RATE")?.toIntOrNull())
        }
        return choose(found, wish, { it.codec }, { it.kbps }, { it.rate }) ?: throw ManifestException(if (found.isEmpty()) "HLS list without audio" else "Dolby only")
    }

    fun hls(text: String, url: String, about: Variant? = null): Rendition {
        var header: Piece? = null
        var range: String? = null
        var end = 0L
        var lastUrl: String? = null
        var seconds = 0.0
        var ended = false
        val body = mutableListOf<Piece>()
        fun ranged(address: String, wanted: String?): Piece {
            if (wanted == null) return Piece(address)
            val length = wanted.substringBefore('@').toLongOrNull() ?: throw ManifestException("Unreadable HLS range")
            val from = wanted.substringAfter('@', "").toLongOrNull() ?: if (lastUrl == address) end else 0L
            lastUrl = address; end = from + length
            return Piece(address, from, end - 1)
        }
        for (line in text.lineSequence().map { it.trim() }) when {
            line.isEmpty() -> Unit
            line.startsWith("#EXT-X-KEY:") -> if ((attributes(line.substringAfter(':'))["METHOD"] ?: "NONE") != "NONE") throw ManifestException("The song is protected")
            line.startsWith("#EXT-X-MAP:") -> {
                val map = attributes(line.substringAfter(':'))
                val found = ranged(resolve(url, map["URI"] ?: throw ManifestException("HLS header without an address")), map["BYTERANGE"])
                if (header != null && header != found) throw ManifestException("The parts of the song differ")
                header = found
            }
            line.startsWith("#EXT-X-BYTERANGE:") -> range = line.substringAfter(':').trim()
            line.startsWith("#EXTINF:") -> seconds += line.substringAfter(':').substringBefore(',').trim().toDoubleOrNull() ?: 0.0
            line.startsWith("#EXT-X-PLAYLIST-TYPE:") -> if (line.endsWith("VOD")) ended = true
            line.startsWith("#EXT-X-ENDLIST") -> ended = true
            line.startsWith("#") -> Unit
            else -> { body += ranged(resolve(url, line), range); range = null }
        }
        if (!ended) throw ManifestException("Live HLS")
        if (body.isEmpty() || body.size > MAX_PIECES) throw ManifestException("HLS list with ${body.size} pieces")
        return Rendition(listOfNotNull(header) + body, header != null, about?.codec, about?.kbps, about?.rate, seconds.takeIf { it > 0 })
    }

    internal fun attributes(text: String): Map<String, String> =
        Regex("([A-Z0-9-]+)=(\"([^\"]*)\"|[^,]*)").findAll(text).associate { it.groupValues[1] to (if (it.groupValues[2].startsWith("\"")) it.groupValues[3] else it.groupValues[2].trim()) }

    private const val MAX_PIECES = 20_000
}

/** As much of XML as a DASH document needs: elements, attributes and text. */
internal class Element(val name: String, private val about: Map<String, String>) {
    val inside = mutableListOf<Element>()
    var text = ""
    operator fun get(name: String): String? = about[name]
    fun all(name: String): List<Element> = inside.filter { it.name == name }
}

internal object Markup {
    fun read(text: String): Element? {
        val open = ArrayDeque<Element>()
        var root: Element? = null
        var at = 0
        while (true) {
            val start = text.indexOf('<', at)
            if (start < 0) return root
            if (start > at) open.lastOrNull()?.let { it.text += plain(text.substring(at, start)) }
            fun after(end: String): Int = text.indexOf(end, start).let { if (it < 0) text.length else it + end.length }
            at = when {
                text.startsWith("<!--", start) -> after("-->")
                text.startsWith("<![CDATA[", start) -> after("]]>").also { end -> open.lastOrNull()?.let { it.text += text.substring(start + 9, maxOf(start + 9, end - 3)) } }
                text.startsWith("<?", start) -> after("?>")
                text.startsWith("<!", start) -> after(">")
                text.startsWith("</", start) -> { open.removeLastOrNull(); after(">") }
                else -> {
                    val end = close(text, start) ?: return root
                    val whole = text.substring(start + 1, end)
                    val tag = whole.trimEnd('/', ' ', '\n', '\r', '\t')
                    val made = Element(tag.takeWhile { !it.isWhitespace() }.substringAfter(':'),
                        Regex("([\\w:.-]+)\\s*=\\s*(\"([^\"]*)\"|'([^']*)')").findAll(tag).associate { it.groupValues[1].substringAfter(':') to plain(it.groupValues[3].ifEmpty { it.groupValues[4] }) })
                    if (open.size > 64) return root
                    open.lastOrNull()?.inside?.add(made) ?: run { if (root == null) root = made }
                    if (!whole.endsWith("/")) open.addLast(made)
                    end + 1
                }
            }
        }
    }

    /** The end of a tag, not counting a ">" inside an attribute. */
    private fun close(text: String, start: Int): Int? {
        var quote: Char? = null
        for (at in start until text.length) {
            val letter = text[at]
            if (quote != null) { if (letter == quote) quote = null } else if (letter == '"' || letter == '\'') quote = letter else if (letter == '>') return at
        }
        return null
    }

    private fun plain(text: String): String = if ('&' !in text) text else
        text.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&#38;", "&").replace("&amp;", "&")
}
