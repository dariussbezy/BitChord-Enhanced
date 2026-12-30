package com.music.bitchord.data.sources.segments

/** What the bytes themselves say they hold. */
internal data class SoundFacts(val codec: String, val sampleRateHz: Int? = null, val bitDepth: Int? = null)

/**
 * Takes the sound out of the box it travels in, as the bytes come.
 *
 * Pieces of MP4 put one after another do not make a file that knows how long it
 * is or where its seconds are. The sound inside them, on its own, is an ordinary
 * FLAC or AAC file, bit for bit what the catalogue sent.
 */
internal class Unwrap(private val seconds: Double?) {
    /** The ending of the file being written. Null until the first bytes have shown what it is. */
    var extension: String? = null; private set
    var facts: SoundFacts? = null; private set

    private enum class Way { UNKNOWN, AS_IS, MP4, TS }
    private var way = Way.UNKNOWN
    private var held = ByteArray(0)
    private val mp4 = Mp4()
    private val ts = Ts()

    /** Called where a new piece starts: packed pieces open with a tag of their own. */
    private var fresh = true
    fun pieceStarts() { fresh = true }

    fun push(bytes: ByteArray): ByteArray {
        if (way == Way.UNKNOWN || (way == Way.AS_IS && fresh)) {
            held = if (held.isEmpty()) bytes else held + bytes
            val start = tagEnd(held) ?: return NOTHING
            if (held.size < start + 12) return NOTHING
            val whole = held; held = NOTHING; fresh = false
            // The tag of a whole file is part of it; the one on a piece is not.
            val body = if (start == 0) whole else whole.copyOfRange(start, whole.size)
            if (way == Way.UNKNOWN) way = recognise(body)
            return route(body)
        }
        fresh = false
        return route(bytes)
    }

    /** What was still being held when the last piece ended. */
    fun finish(): ByteArray = if (way == Way.AS_IS) held.also { held = NOTHING } else mp4.takeIf { way == Way.MP4 }?.finish() ?: NOTHING

    private fun route(bytes: ByteArray): ByteArray = when (way) {
        Way.MP4 -> mp4.push(bytes)
        Way.TS -> ts.push(bytes)
        else -> bytes
    }

    private fun recognise(head: ByteArray): Way {
        fun word(at: Int, text: String) = head.size >= at + text.length && text.indices.all { head[at + it] == text[it].code.toByte() }
        fun at(index: Int) = head[index].toInt() and 0xFF
        return when {
            word(4, "ftyp") || word(4, "styp") || word(4, "moov") || word(4, "sidx") || word(4, "moof") -> Way.MP4
            at(0) == 0x47 && (head.size <= 188 || at(188) == 0x47) -> Way.TS
            word(0, "fLaC") -> Way.AS_IS.also { extension = "flac"; facts = head.takeIf { it.size >= 42 }?.let { flac(it, 8) } ?: SoundFacts("flac") }
            word(0, "OggS") -> Way.AS_IS.also { extension = "ogg"; facts = SoundFacts("ogg") }
            word(0, "RIFF") -> Way.AS_IS.also { extension = "wav"; facts = SoundFacts("wav") }
            at(0) == 0x1A && at(1) == 0x45 && at(2) == 0xDF && at(3) == 0xA3 -> Way.AS_IS.also { extension = "webm"; facts = SoundFacts("opus") }
            at(0) == 0xFF && at(1) and 0xF6 == 0xF0 -> Way.AS_IS.also { extension = "aac"; facts = SoundFacts("aac", RATES.getOrNull(at(2) shr 2 and 15)) }
            at(0) == 0xFF && at(1) and 0xE0 == 0xE0 -> Way.AS_IS.also { extension = "mp3"; facts = SoundFacts("mp3") }
            else -> throw ManifestException("The pieces hold no sound the engine knows")
        }
    }

    /** Where an ID3 tag ends, 0 without one, null when more bytes are needed to tell. */
    private fun tagEnd(bytes: ByteArray): Int? {
        if (bytes.size < 10) return null
        if (bytes[0] != 'I'.code.toByte() || bytes[1] != 'D'.code.toByte() || bytes[2] != '3'.code.toByte()) return 0
        val size = (6..9).fold(0) { sum, at -> (sum shl 7) or (bytes[at].toInt() and 0x7F) } + 10
        if (size > 4 * 1024 * 1024) throw ManifestException("Unreadable tag")
        return size.takeIf { bytes.size >= it + 12 }
    }

    // ---- MP4 ---------------------------------------------------------------

    private enum class Sound { FLAC, AAC, AS_IS }

    private inner class Mp4 {
        private var sound: Sound? = null
        /** Box headers, and the boxes that are read whole. */
        private var pending = NOTHING
        /** Everything up to the description of the sound, in case the file goes through untouched. */
        private var before = NOTHING
        /** What is left of the box being passed on, or thrown away. */
        private var left = 0L
        private var passing = false
        private var endless = false
        private var sizes = ArrayDeque<Int>()
        private var skip = 0L
        private var frame = 0
        private var aac = IntArray(3)

        fun finish(): ByteArray = if (sound == null) throw ManifestException("The pieces hold no description of the sound") else NOTHING

        fun push(bytes: ByteArray): ByteArray {
            if (sound == Sound.AS_IS && endless) return bytes
            val out = Bytes(bytes.size + 64)
            var at = 0
            while (at < bytes.size) {
                if (left > 0 || endless) {
                    val count = if (endless) bytes.size - at else minOf(left, (bytes.size - at).toLong()).toInt()
                    if (passing) sound(bytes, at, count, out)
                    at += count
                    if (!endless) left -= count
                    continue
                }
                // A header, then for the boxes that matter the whole box.
                val need = if (pending.size < 8) 8 else header(pending).let { (name, size, long) ->
                    if (long && pending.size < 16) 16
                    else if (name == "moov" || name == "moof") size.also { if (it !in 8..MAX_BOX) throw ManifestException("Unreadable $name") }.toInt()
                    else if (long) 16 else 8
                }
                val count = minOf(need - pending.size, bytes.size - at)
                if (count > 0) { pending += bytes.copyOfRange(at, at + count); at += count }
                if (pending.size < 8) continue
                val (name, size, long) = header(pending)
                if (long && pending.size < 16) continue
                when (name) {
                    "moov" -> {
                        if (pending.size < size) continue
                        val box = pending; pending = NOTHING
                        if (sound == null) described(box, out)
                        else if (sound == Sound.AS_IS) out.add(box)
                    }
                    "moof" -> {
                        if (pending.size < size) continue
                        val box = pending; pending = NOTHING
                        when (sound) {
                            null -> throw ManifestException("A piece came before the header")
                            Sound.AS_IS -> out.add(box)
                            Sound.AAC -> fragment(box)
                            Sound.FLAC -> skip = lead(box)
                        }
                    }
                    else -> {
                        val box = pending; pending = NOTHING
                        if (size != 0L && size < box.size) throw ManifestException("Unreadable box")
                        left = if (size == 0L) 0 else size - box.size
                        endless = size == 0L
                        if (sound == null) {
                            // The sound came first and its description comes last: nothing to take out of it here.
                            if (name == "mdat") { sound = Sound.AS_IS; extension = "m4a"; out.add(before); before = NOTHING; out.add(box); passing = true; endless = true; continue }
                            before += box
                            // Read whole with the header, small as it is.
                            passing = true
                        } else {
                            passing = name == "mdat" || (sound == Sound.AS_IS && name != "styp" && name != "sidx")
                            if (sound == Sound.AS_IS && passing) out.add(box)
                        }
                    }
                }
            }
            return out.take()
        }

        private fun sound(bytes: ByteArray, from: Int, count: Int, out: Bytes) {
            when (sound) {
                null -> { if (before.size + count > MAX_BOX) throw ManifestException("The header is too long"); before += bytes.copyOfRange(from, from + count) }
                Sound.AS_IS -> out.add(bytes, from, count)
                else -> {
                    var at = from; val end = from + count
                    if (skip > 0) { val over = minOf(skip, count.toLong()).toInt(); at += over; skip -= over }
                    if (sound == Sound.FLAC) { if (end > at) out.add(bytes, at, end - at); return }
                    while (at < end) {
                        if (frame == 0) { frame = sizes.removeFirstOrNull() ?: return; if (frame <= 0) { frame = 0; continue }; adts(frame, out) }
                        val part = minOf(frame, end - at)
                        out.add(bytes, at, part); at += part; frame -= part
                    }
                }
            }
        }

        private fun described(box: ByteArray, out: Bytes) {
            val tracks = inside(box, 8, box.size).filter { it.name == "trak" }
            val entries = tracks.mapNotNull { track ->
                listOf("mdia", "minf", "stbl", "stsd").fold(track as Box?) { at, name -> at?.let { inside(box, it.body, it.end).firstOrNull { child -> child.name == name } } }
                    ?.let { inside(box, it.body + 8, it.end).firstOrNull() }
            }
            if (entries.any { it.name == "enca" || it.name == "encv" }) throw ManifestException("The song is protected")
            val inPieces = inside(box, 8, box.size).any { it.name == "mvex" }
            val one = entries.singleOrNull()
            // After the plain fields of a sound entry come boxes about the coder.
            val more = one?.let { runCatching { inside(box, it.body + 28, it.end) }.getOrDefault(emptyList()) }.orEmpty()
            when (one?.name) {
                "fLaC" -> more.firstOrNull { it.name == "dfLa" }?.takeIf { it.end - it.body >= 42 && box[it.body + 4].toInt() and 0x7F == 0 }?.let { about ->
                    facts = flac(box, about.body + 8)
                    if (inPieces) {
                        val info = box.copyOfRange(about.body + 8, about.body + 42)
                        facts?.sampleRateHz?.let { rate -> seconds?.let { length(info, (it * rate).toLong()) } }
                        out.add("fLaC".encodeToByteArray()); out.add(byteArrayOf(0x80.toByte(), 0, 0, 34)); out.add(info)
                        sound = Sound.FLAC; extension = "flac"
                    }
                }
                "mp4a" -> more.firstOrNull { it.name == "esds" }?.let { coder(box, it.body + 4, it.end) }?.let { about ->
                    facts = SoundFacts("aac", RATES.getOrNull(about[1]))
                    if (about[0] > 4 || about[0] < 1 && inPieces) throw ManifestException("A kind of AAC the engine has no decoder for")
                    if (inPieces && about[1] < 13 && about[2] in 1..7) { aac = about; sound = Sound.AAC; extension = "aac" }
                }
                "alac" -> facts = SoundFacts("alac")
                "Opus" -> facts = SoundFacts("opus", 48000)
                "ec-3" -> facts = SoundFacts("eac3")
                "ac-3" -> facts = SoundFacts("ac3")
                "ac-4" -> facts = SoundFacts("ac4")
            }
            if (sound == null) { sound = Sound.AS_IS; extension = "m4a"; out.add(before); out.add(box) }
            before = NOTHING
        }

        /** How far into the next mdat the sound starts. */
        private fun lead(box: ByteArray): Long {
            val run = inside(box, 8, box.size).firstOrNull { it.name == "traf" }?.let { inside(box, it.body, it.end) }?.firstOrNull { it.name == "trun" } ?: return 0
            if (box.int(run.body) and 1 == 0) return 0
            return (box.int(run.body + 8).toLong() - box.size - 8).coerceIn(0, MAX_BOX)
        }

        private fun fragment(box: ByteArray) {
            sizes.clear(); frame = 0; skip = lead(box)
            for (part in inside(box, 8, box.size).filter { it.name == "traf" }) {
                val children = inside(box, part.body, part.end)
                var usual = 0
                children.firstOrNull { it.name == "tfhd" }?.let { head ->
                    val flags = box.int(head.body); var at = head.body + 8
                    if (flags and 1 != 0) at += 8
                    if (flags and 2 != 0) at += 4
                    if (flags and 8 != 0) at += 4
                    if (flags and 16 != 0) usual = box.int(at)
                }
                for (run in children.filter { it.name == "trun" }) {
                    val flags = box.int(run.body); val count = box.int(run.body + 4); var at = run.body + 8
                    if (count !in 0..200_000) throw ManifestException("Unreadable piece")
                    if (flags and 1 != 0) at += 4
                    if (flags and 4 != 0) at += 4
                    repeat(count) {
                        if (flags and 0x100 != 0) at += 4
                        sizes += if (flags and 0x200 != 0) box.int(at).also { at += 4 } else usual
                        if (flags and 0x400 != 0) at += 4
                        if (flags and 0x800 != 0) at += 4
                    }
                }
            }
            if (sizes.isEmpty()) throw ManifestException("A piece without sound")
        }

        private fun adts(size: Int, out: Bytes) {
            val whole = size + 7
            if (whole > 0x1FFF) throw ManifestException("Unreadable AAC frame")
            val (kind, rate, channels) = aac
            out.add(byteArrayOf(0xFF.toByte(), 0xF1.toByte(), ((kind - 1 shl 6) or (rate shl 2) or (channels shr 2)).toByte(),
                ((channels and 3 shl 6) or (whole shr 11)).toByte(), (whole shr 3).toByte(), ((whole and 7 shl 5) or 0x1F).toByte(), 0xFC.toByte()))
        }

        /** Object type, rate index and channels out of an "esds" box. */
        private fun coder(bytes: ByteArray, from: Int, end: Int): IntArray? {
            var at = from
            fun size(): Int { var sum = 0; repeat(4) { val next = bytes[at++].toInt(); sum = (sum shl 7) or (next and 0x7F); if (next and 0x80 == 0) return sum }; return sum }
            return runCatching {
                while (at < end) {
                    val tag = bytes[at++].toInt(); val length = size()
                    when (tag) {
                        3 -> { val flags = bytes[at + 2].toInt(); at += 3; if (flags and 0x80 != 0) at += 2; if (flags and 0x40 != 0) at += 1 + (bytes[at].toInt() and 0xFF); if (flags and 0x20 != 0) at += 2 }
                        4 -> at += 13
                        5 -> return@runCatching config(bytes, at, minOf(at + length, end))
                        else -> at += length
                    }
                }
                null
            }.getOrNull()
        }

        private fun config(bytes: ByteArray, from: Int, end: Int): IntArray {
            var bit = from * 8
            fun bits(count: Int): Int { var sum = 0; repeat(count) { sum = (sum shl 1) or if (bit / 8 < end) (bytes[bit / 8].toInt() shr (7 - bit % 8)) and 1 else 0; bit++ }; return sum }
            fun kind() = bits(5).let { if (it == 31) 32 + bits(6) else it }
            fun rate() = bits(4).also { if (it == 15) bits(24) }
            var kind = kind(); val rate = rate(); val channels = bits(4)
            // The upper half of HE-AAC is found by the decoder inside the frames.
            if (kind == 5 || kind == 29) { rate(); kind = kind() }
            return intArrayOf(kind, rate, channels)
        }
    }

    private class Box(val name: String, val body: Int, val end: Int)
    private data class Header(val name: String, val size: Long, val long: Boolean)

    private fun header(bytes: ByteArray): Header {
        val size = bytes.int(0).toLong() and 0xFFFFFFFFL
        val name = bytes.decodeToString(4, 8)
        return if (size == 1L) Header(name, if (bytes.size >= 16) (bytes.int(8).toLong() shl 32) or (bytes.int(12).toLong() and 0xFFFFFFFFL) else 16, true) else Header(name, size, false)
    }

    private fun inside(bytes: ByteArray, from: Int, end: Int): List<Box> {
        val found = mutableListOf<Box>(); var at = from
        while (at + 8 <= end) {
            val size = bytes.int(at)
            if (size < 8 || size > end - at) break
            found += Box(bytes.decodeToString(at + 4, at + 8), at + 8, at + size); at += size
        }
        return found
    }

    /** Rate and depth out of FLAC's own description. */
    private fun flac(bytes: ByteArray, at: Int): SoundFacts {
        fun b(index: Int) = bytes[at + index].toInt() and 0xFF
        return SoundFacts("flac", ((b(10) shl 12) or (b(11) shl 4) or (b(12) shr 4)).takeIf { it > 0 }, ((b(12) and 1 shl 4) or (b(13) shr 4)) + 1)
    }

    private fun length(info: ByteArray, samples: Long) {
        if (samples !in 1..0xFFFFFFFFFL) return
        info[13] = ((info[13].toInt() and 0xF0) or (samples shr 32).toInt()).toByte()
        for (index in 0..3) info[14 + index] = (samples shr (24 - 8 * index)).toByte()
    }

    // ---- MPEG-TS -----------------------------------------------------------

    private inner class Ts {
        private var rest = NOTHING
        private var table = -1
        private var sound = -1
        private var other: String? = null

        fun push(bytes: ByteArray): ByteArray {
            val all = if (rest.isEmpty()) bytes else rest + bytes
            val out = Bytes(all.size)
            var at = 0
            while (at + 188 <= all.size) {
                if (all[at] != 0x47.toByte()) { at++; continue }
                packet(all, at, out); at += 188
            }
            rest = all.copyOfRange(at, all.size)
            if (sound < 0) other?.let { throw ManifestException("The pieces hold $it") }
            return out.take()
        }

        private fun packet(bytes: ByteArray, at: Int, out: Bytes) {
            fun b(index: Int) = bytes[at + index].toInt() and 0xFF
            val starts = b(1) and 0x40 != 0
            val id = (b(1) and 0x1F shl 8) or b(2)
            if (b(3) and 0xC0 != 0) throw ManifestException("The song is protected")
            var from = 4
            if (b(3) and 0x20 != 0) from += 1 + b(4)
            if (b(3) and 0x10 == 0 || from >= 188) return
            when (id) {
                0 -> if (starts) { from += 1 + b(from) + 8; while (from + 4 <= 184) { val program = (b(from) shl 8) or b(from + 1); if (program != 0) { table = (b(from + 2) and 0x1F shl 8) or b(from + 3); break }; from += 4 } }
                table -> if (starts && sound < 0) {
                    from += 1 + b(from)
                    val end = minOf(188, from + 3 + ((b(from + 1) and 0x0F shl 8) or b(from + 2)) - 4)
                    from += 12 + ((b(from + 10) and 0x0F shl 8) or b(from + 11))
                    while (from + 5 <= end) {
                        val kind = b(from); val stream = (b(from + 1) and 0x1F shl 8) or b(from + 2)
                        when (kind) {
                            0x0F -> { sound = stream; extension = "aac"; facts = SoundFacts("aac") }
                            0x03, 0x04 -> { sound = stream; extension = "mp3"; facts = SoundFacts("mp3") }
                            0x11 -> other = "a kind of AAC the engine cannot unpack"
                            0x81, 0x87, 0xC1, 0xC2 -> other = "Dolby only"
                        }
                        if (sound >= 0) break
                        from += 5 + ((b(from + 3) and 0x0F shl 8) or b(from + 4))
                    }
                }
                sound -> {
                    if (starts) { if (from + 9 > 188) return; from += 9 + b(from + 8) }
                    if (from < 188) out.add(bytes, at + from, 188 - from)
                }
            }
        }
    }

    private companion object {
        val NOTHING = ByteArray(0)
        const val MAX_BOX = 16L * 1024 * 1024
        val RATES = listOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)
    }
}

private fun ByteArray.int(at: Int): Int =
    (this[at].toInt() shl 24) or (this[at + 1].toInt() and 0xFF shl 16) or (this[at + 2].toInt() and 0xFF shl 8) or (this[at + 3].toInt() and 0xFF)

private class Bytes(size: Int) {
    private var all = ByteArray(size)
    private var count = 0
    fun add(bytes: ByteArray, from: Int = 0, length: Int = bytes.size) {
        if (count + length > all.size) all = all.copyOf(maxOf(all.size * 2, count + length))
        bytes.copyInto(all, count, from, from + length); count += length
    }
    fun take(): ByteArray = all.copyOf(count)
}
