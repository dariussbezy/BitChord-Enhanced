package com.music.bitchord.data.sources.addon

import com.music.bitchord.data.sources.segments.AudioManifest
import com.music.bitchord.data.sources.segments.ManifestKind
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * Port of upstream `data/sources/addon/AddonModels.kt` — the documents an addon
 * server exchanges with the app.
 *
 * Everything here is what the *server* says, kept deliberately separate from
 * [com.music.bitchord.data.sources.StreamFormat]: a source's claims and the
 * decoder's own measurements are different evidence, and merging them is how a
 * "24-bit 192kHz" badge ends up describing a 16/48 stream.
 */

@Serializable
data class AddonManifest(
    @Serializable(with = LooseText::class) val id: String = "",
    @Serializable(with = LooseText::class) val name: String = "",
    @Serializable(with = LooseText::class) val version: String = "",
    @Serializable(with = LooseText::class) val description: String = "",
    /** What the addon says it can be asked. Saying nothing is not a refusal: see [isPlayable]. */
    val resources: JsonElement? = null,
    val settings: List<AddonSetting> = emptyList(),
    /** An older way of declaring the same two resources. */
    val search: JsonElement? = null,
    val stream: JsonElement? = null,
    /**
     * `allowDownloads` (upstream v1.8) — whether the addon lets its streams be
     * saved. `0`/`false` keeps it to playback: a download skips it and takes the
     * next source. Absent means allowed.
     */
    val allowDownloads: JsonElement? = null,
    /**
     * `checkValidLossless` (upstream v1.8) — the addon is only to be used when
     * the output can carry lossless audio (wired, USB, built-in, AirPlay; not a
     * Bluetooth AAC link). Absent means no such requirement.
     */
    val checkValidLossless: JsonElement? = null,
    /**
     * `bitchordAuth` — the addon answers only the app its makers signed, which
     * proves itself with that signature. This app is another one and has no such
     * proof to give, so it says so instead of failing song by song.
     */
    val bitchordAuth: JsonElement? = null,
) {
    /** What the sources screen shows. Never blank, even for a terse manifest. */
    val displayName: String get() = name.ifBlank { id.ifBlank { "Addon" } }

    val downloadsAllowed: Boolean get() = allowDownloads.asFlag() ?: true

    val requiresLosslessOutput: Boolean get() = checkValidLossless.asFlag() ?: false

    val requiresOfficialApp: Boolean get() = bitchordAuth.asFlag() ?: false

    val declared: List<String> get() = when (resources) {
        is JsonArray -> resources.mapNotNull { one -> (one as? JsonPrimitive)?.content ?: ((one as? JsonObject)?.get("name") as? JsonPrimitive)?.content }
        is JsonPrimitive -> listOfNotNull(resources.content.takeIf { resources !is JsonNull && it.isNotBlank() })
        else -> emptyList()
    }

    private fun stated(endpoint: JsonElement?): Boolean = endpoint != null && endpoint !is JsonNull && endpoint.asFlag() != false

    /**
     * Whether this addon is worth asking anything.
     *
     * Only `search` is required, and only of an addon that said what it does at
     * all. Every question starts by looking a song up by name. One that does not
     * declare `stream` may still work, because a search row may carry its own
     * address; one that declares nothing is judged by whether it answers.
     */
    val isPlayable: Boolean get() = declared.isEmpty() || stated(search) || declared.any { it.equals("search", ignoreCase = true) }

    /**
     * The copies the listener can choose between, from a declared `quality`
     * setting. Empty when there is no choice to offer.
     */
    val qualityOptions: List<AddonQualityOption>
        get() = settings.firstOrNull { it.key == "quality" }?.options.orEmpty()
            .mapNotNull { option -> option.stringValue?.let { AddonQualityOption(it, option.labelText ?: it) } }
            .distinctBy { it.value }.takeIf { it.size > 1 }.orEmpty()
}

/** One entry of an addon's quality picker, as kept with the source. */
@Serializable
data class AddonQualityOption(val value: String, val label: String)

@Serializable
data class AddonSetting(
    @Serializable(with = LooseText::class) val key: String = "",
    val default: JsonElement? = null,
    val options: List<AddonOption> = emptyList(),
) {
    val defaultValue: String? get() = default.asQueryValue()
}

/** One choice, written as an object or as the bare value. */
@Serializable(with = AddonOptionSerializer::class)
data class AddonOption(val stringValue: String? = null, val labelText: String? = null)

object AddonOptionSerializer : KSerializer<AddonOption> {
    override val descriptor = PrimitiveSerialDescriptor("AddonOption", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: AddonOption) = encoder.encodeString(value.stringValue.orEmpty())
    override fun deserialize(decoder: Decoder): AddonOption = when (val element = (decoder as JsonDecoder).decodeJsonElement()) {
        is JsonObject -> {
            val label = element["label"].asQueryValue()
            AddonOption(element["value"].asQueryValue() ?: label, label)
        }
        else -> AddonOption(element.asQueryValue())
    }
}

@Serializable
data class AddonSearchResponse(
    val tracks: List<AddonTrack> = emptyList(),
)

@Serializable
data class AddonTrack(
    @Serializable(with = LooseText::class) val id: String = "",
    @Serializable(with = LooseText::class) val title: String = "",
    @Serializable(with = LooseText::class) val artist: String = "",
    @Serializable(with = LooseText::class) val album: String? = null,
    @Serializable(with = LooseSeconds::class) val durationSec: Double? = null,
    @Serializable(with = LooseSeconds::class) val duration: Double? = null,
    @Serializable(with = LooseSeconds::class) val durationSeconds: Double? = null,
    @Serializable(with = LooseNumber::class) val durationMs: Double? = null,
    @SerialName("duration_ms") @Serializable(with = LooseNumber::class) val durationMillis: Double? = null,
    @Serializable(with = LooseText::class) val artworkUrl: String? = null,
    @Serializable(with = LooseText::class) val artworkURL: String? = null,
    @Serializable(with = LooseText::class) val albumArtworkURL: String? = null,
    @Serializable(with = LooseText::class) val codec: String? = null,
    @Serializable(with = LooseText::class) val format: String? = null,
    @Serializable(with = LooseText::class) val audioQuality: String? = null,
    /** `STEREO`, `DOLBY_ATMOS`: for some catalogues the only thing that tells the two apart. */
    @Serializable(with = LooseText::class) val audioMode: String? = null,
    @Serializable(with = LooseText::class) val audioModes: String? = null,
    val atmos: JsonElement? = null,
    @Serializable(with = LooseNumber::class) val bitrateKbps: Double? = null,
    @Serializable(with = LooseNumber::class) val sampleRateHz: Double? = null,
    @Serializable(with = LooseNumber::class) val bitDepth: Double? = null,
    val explicit: JsonElement? = null,
    val lossless: JsonElement? = null,
    /** The row's own address, for an addon that needs no second question. */
    @Serializable(with = LooseText::class) val streamURL: String? = null,
) {
    val effectiveDurationSec: Int? get() = durationSec?.positiveInt() ?: duration?.positiveInt() ?: durationSeconds?.positiveInt()
        ?: (durationMs ?: durationMillis)?.let { (it / 1000).positiveInt() }
    val effectiveArtworkUrl: String? get() = artworkUrl?.ifBlank { null }
        ?: artworkURL?.ifBlank { null } ?: albumArtworkURL?.ifBlank { null }
    val effectiveCodec: String? get() = codec?.ifBlank { null } ?: format?.ifBlank { null }
    private val label get() = "${audioQuality.orEmpty()} ${format.orEmpty()} ${codec.orEmpty()}"

    val isExplicit: Boolean get() = explicit.asFlag() == true

    /**
     * Whether this row is the immersive mix. Read before any quality label:
     * a catalogue may file such rows under its lowest one.
     */
    val isDolbyAtmos: Boolean get() = atmos.asFlag() == true ||
        ATMOS.containsMatchIn("$label ${audioMode.orEmpty()} ${audioModes.orEmpty()}")

    val isHiRes: Boolean get() = !isDolbyAtmos && (HI_RES.containsMatchIn(label) || (bitDepth ?: 0.0) > 16 || (sampleRateHz ?: 0.0) > 48_000)

    /**
     * What this row claims about itself, for the resolver's ranking.
     *
     * Read from the row's own fields rather than trusted wholesale: an addon that
     * sets `lossless` but names an mp3 codec is describing a transcode it has not
     * performed, and ranking it as bit-exact would put it above a real FLAC.
     */
    val claimsLossless: Boolean
        get() = !isDolbyAtmos && (effectiveCodec?.lowercase() in LOSSLESS_CODECS ||
            (effectiveCodec?.lowercase() in SILENT_CODECS && (lossless.asFlag() == true || qualityTier(label) == LOSSLESS)) ||
            (codec.isNullOrBlank() && qualityTier(format.orEmpty()) == LOSSLESS))

    /** `LOSSLESS`, `HIGH`, `LOW`, `DOLBY` or nothing: the words the resolver and the badge read. */
    val tier: String? get() = when {
        isDolbyAtmos -> DOLBY
        claimsLossless -> LOSSLESS
        else -> qualityTier(codec.orEmpty())?.takeIf { it != LOSSLESS } ?: qualityTier(label)?.takeIf { it != LOSSLESS } ?: bitrateKbps?.positiveInt()?.let { if (it > 160) HIGH else LOW }
    }
}

@Serializable
data class AddonStream(
    @Serializable(with = LooseText::class) val url: String = "",
    @Serializable(with = LooseText::class) val codec: String? = null,
    @Serializable(with = LooseText::class) val fileCodec: String? = null,
    /** Free text: `mp3`, `flac`, `dash`. */
    @Serializable(with = LooseText::class) val format: String? = null,
    @Serializable(with = LooseText::class) val quality: String? = null,
    @Serializable(with = LooseText::class) val streamQuality: String? = null,
    @Serializable(with = LooseText::class) val audioQuality: String? = null,
    @Serializable(with = LooseText::class) val container: String? = null,
    @Serializable(with = LooseText::class) val containerFormat: String? = null,
    /** `none`, `hls` or `dash`: what the address leads to. */
    @Serializable(with = LooseText::class) val manifest: String? = null,
    @Serializable(with = LooseText::class) val mediaType: String? = null,
    @Serializable(with = LooseNumber::class) val bitrateKbps: Double? = null,
    @Serializable(with = LooseNumber::class) val bitrate: Double? = null,
    @Serializable(with = LooseNumber::class) val sampleRateHz: Double? = null,
    @Serializable(with = LooseNumber::class) val sampleRate: Double? = null,
    @Serializable(with = LooseNumber::class) val bitDepth: Double? = null,
    @Serializable(with = LooseText::class) val mimeType: String? = null,
    @Serializable(with = LooseText::class) val audioMode: String? = null,
    @Serializable(with = LooseText::class) val audioModes: String? = null,
    val headers: Map<String, String> = emptyMap(),
    /** The protocol allows a Boolean or the name of a DRM scheme. */
    val encrypted: JsonElement? = null,
    /**
     * Whether this answer is worse than was asked for.
     *
     * An addon says so itself rather than the app inferring it from a bitrate,
     * because "320kbps because that is all I have" and "320kbps because you asked
     * for 320kbps" are the same bytes and different news.
     */
    val belowRequest: JsonElement? = null,
    @Serializable(with = LooseSeconds::class) val durationSec: Double? = null,
    /** Why there is no address, from the addons that answer 200 and say so here. */
    @Serializable(with = LooseText::class) val error: String? = null,
) {
    private val label get() = "${quality.orEmpty()} ${streamQuality.orEmpty()} ${audioQuality.orEmpty()} ${format.orEmpty()}"

    /**
     * The coder, by how much each claim is worth: the stated one, a container
     * that can hold only one, the mime type, the quality label, and last the
     * address's own ending. Null when none of them knows.
     */
    val effectiveCodec: String? get() {
        fun String?.known(all: Set<String>) = this?.trim()?.lowercase()?.takeIf { it in all }
        fun String?.stated() = this?.trim()?.ifEmpty { null }?.lowercase()?.takeIf { it !in TRANSPORTS && it !in SILENT_CODECS }
        return (codec.stated() ?: fileCodec.stated())
            ?: container.known(TELLING_CONTAINERS) ?: containerFormat.known(TELLING_CONTAINERS)
            ?: (if (isDolbyAtmos) "eac3-joc" else null)
            ?: format.known(CODECS)
            ?: mimeType?.substringBefore(';')?.substringAfterLast('/')?.removePrefix("x-").known(CODECS)
            ?: (if (qualityTier(label) == LOSSLESS) "flac" else null)
            ?: url.substringBefore('?').substringAfterLast('.').known(CODECS)
            ?: format?.trim()?.ifEmpty { null }?.takeIf { it.lowercase() !in TRANSPORTS && ' ' !in it }
    }

    /** Canonical fields already have units; only aliases need conversion. */
    val effectiveSampleRateHz: Int? get() = sampleRateHz?.positiveInt() ?: sampleRate?.let {
        (if (it < 1000) it * 1000 else it).positiveInt()
    } ?: KHZ_LABEL.find(label)?.groupValues?.get(1)?.toDoubleOrNull()?.let { (it * 1000).positiveInt() }
    val effectiveBitDepth: Int? get() = bitDepth?.positiveInt()
        ?: BITS_LABEL.find(label)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 8..32 }
    val effectiveBitrateKbps: Int? get() = bitrateKbps?.positiveInt() ?: bitrate?.let {
        (if (it >= 10_000) it / 1000 else it).positiveInt()
    } ?: KBPS_LABEL.find(label)?.groupValues?.get(1)?.toIntOrNull()

    /** Whether the address leads to a DASH or HLS document, as the addon says or as it looks. */
    val inPieces: Boolean get() = transport != null || AudioManifest.looksLikeOne(url)

    internal val transport: ManifestKind? get() {
        val stated = (manifest?.ifBlank { null } ?: mediaType?.ifBlank { null } ?: format?.ifBlank { null })?.lowercase()?.takeIf { it in TRANSPORTS }
            ?: mimeType?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it in TRANSPORTS } ?: return null
        return if ("dash" in stated || stated == "mpd") ManifestKind.DASH else ManifestKind.HLS
    }

    val isBelowRequest: Boolean get() = belowRequest.asFlag() == true

    val isEncrypted: Boolean
        get() {
            val value = encrypted ?: return false
            if (value is JsonNull) return false
            val primitive = value as? JsonPrimitive ?: return true
            primitive.booleanOrNull?.let { return it }
            return primitive.content.isNotBlank() &&
                !primitive.content.equals("false", ignoreCase = true) &&
                !primitive.content.equals("none", ignoreCase = true)
        }

    /** Dolby Atmos, from every spelling an addon might send. */
    val isDolbyAtmos: Boolean
        get() = ATMOS.containsMatchIn("$label ${audioMode.orEmpty()} ${audioModes.orEmpty()} ${codec.orEmpty()} ${fileCodec.orEmpty()}")
}

internal const val LOSSLESS = "LOSSLESS"
internal const val HIGH = "HIGH"
internal const val LOW = "LOW"
internal const val DOLBY = "DOLBY"

/** Which step of the ladder a free label describes, or null when it describes none. */
internal fun qualityTier(label: String): String? {
    val text = label.uppercase()
    return when {
        text.isBlank() -> null
        LOSSLESS_HINTS.any { it in text } -> LOSSLESS
        LOW_HINTS.any { it in text } -> LOW
        HIGH_HINTS.any { it in text } -> HIGH
        else -> null
    }
}

private val LOSSLESS_HINTS = listOf("LOSSLESS", "FLAC", "ALAC", "HI-RES", "HI_RES", "HIRES", "24-BIT", "24BIT", "16-BIT", "16BIT", "WAV")
private val LOW_HINTS = listOf("LOW", "128", "96KBPS", "64")
private val HIGH_HINTS = listOf("HIGH", "320", "MP3", "AAC", "M4A", "OPUS", "OGG")
private val LOSSLESS_CODECS = setOf("flac", "alac", "wav", "aiff", "ape", "wv", "dsf", "dff")
/** Words in a codec's place that say nothing about the coder. */
private val SILENT_CODECS = setOf(null, "", "mp4", "m4a", "none", "unknown", "auto")
private val TELLING_CONTAINERS = setOf("flac", "wav", "mp3", "aiff")
private val CODECS = setOf("flac", "alac", "wav", "aiff", "mp3", "mpeg", "aac", "he-aac", "m4a", "mp4", "ogg", "opus", "vorbis", "webm", "eac3-joc", "ec3-joc", "eac3", "ape", "wv", "dsf", "dff")
private val TRANSPORTS = setOf("hls", "m3u8", "application/x-mpegurl", "application/vnd.apple.mpegurl", "audio/mpegurl", "audio/x-mpegurl", "dash", "mpd", "application/dash+xml")
private val ATMOS = Regex("atmos|dolby|eac3[_-]?joc|ec-?3", RegexOption.IGNORE_CASE)
private val HI_RES = Regex("hi[-_ ]?res|24[-_ ]?bit", RegexOption.IGNORE_CASE)
private val KBPS_LABEL = Regex("(\\d{2,4})\\s*kbps", RegexOption.IGNORE_CASE)
private val KHZ_LABEL = Regex("(\\d+(?:\\.\\d+)?)\\s*kHz", RegexOption.IGNORE_CASE)
private val BITS_LABEL = Regex("(\\d{1,2})\\s*-?\\s*bit", RegexOption.IGNORE_CASE)

private fun Double.positiveInt(): Int? =
    takeIf { it.isFinite() && it > 0 && it <= Int.MAX_VALUE }?.toInt()?.takeIf { it > 0 }

/** `true`/`1`/`"1"`/`"true"` → true, `false`/`0` → false, anything else → null. */
internal fun JsonElement?.asFlag(): Boolean? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    primitive.booleanOrNull?.let { return it }
    return when (primitive.content.trim().lowercase()) {
        "1", "true", "yes", "on" -> true
        "0", "false", "no", "off" -> false
        else -> primitive.content.toDoubleOrNull()?.let { it != 0.0 }
    }
}

/** A plain value as it goes into an address: `320` stays `320`. */
internal fun JsonElement?.asQueryValue(): String? =
    (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.takeIf { it.isNotBlank() }

/**
 * Text, however it was written. A server that sends a number for an id, or a
 * list of artists where one name was expected, still said something useful, and
 * one such field must not cost the listener every row of the answer.
 */
object LooseText : KSerializer<String> {
    override val descriptor = PrimitiveSerialDescriptor("LooseText", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: String) = encoder.encodeString(value)
    override fun deserialize(decoder: Decoder): String = read((decoder as JsonDecoder).decodeJsonElement())
    private fun read(element: JsonElement): String = when (element) {
        is JsonNull -> ""
        is JsonPrimitive -> element.content
        is JsonArray -> element.map(::read).filter { it.isNotBlank() }.joinToString(", ")
        is JsonObject -> listOf("name", "title", "url").firstNotNullOfOrNull { key -> element[key]?.let(::read)?.ifBlank { null } }.orEmpty()
    }
}

/** A length, as seconds, as milliseconds or as `3:20`. NaN for nothing that can be read. */
object LooseSeconds : KSerializer<Double> {
    override val descriptor = PrimitiveSerialDescriptor("LooseSeconds", PrimitiveKind.DOUBLE)
    override fun serialize(encoder: Encoder, value: Double) = encoder.encodeDouble(value)
    override fun deserialize(decoder: Decoder): Double {
        val text = ((decoder as JsonDecoder).decodeJsonElement() as? JsonPrimitive)?.content?.trim() ?: return Double.NaN
        val clock = text.split(':').takeIf { it.size in 2..3 }?.map { it.trim().toIntOrNull() }
        if (clock != null) return if (null in clock) Double.NaN else clock.fold(0) { all, part -> all * 60 + part!! }.toDouble()
        val number = Regex("^\\d+(?:\\.\\d+)?").find(text)?.value?.toDoubleOrNull() ?: return Double.NaN
        return if (number >= MILLISECONDS_FROM) number / 1000 else number
    }

    /** No song lasts this many seconds; every song does this many milliseconds. */
    private const val MILLISECONDS_FROM = 36_000
}

/** A number, in quotes or not; not-a-number for anything else. */
object LooseNumber : KSerializer<Double> {
    override val descriptor = PrimitiveSerialDescriptor("LooseNumber", PrimitiveKind.DOUBLE)
    override fun serialize(encoder: Encoder, value: Double) = encoder.encodeDouble(value)
    override fun deserialize(decoder: Decoder): Double =
        ((decoder as JsonDecoder).decodeJsonElement() as? JsonPrimitive)?.content?.trim()?.let { text ->
            text.toDoubleOrNull() ?: Regex("^\\d+(?:\\.\\d+)?").find(text)?.value?.toDoubleOrNull()
        } ?: Double.NaN
}
