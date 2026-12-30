package com.music.bitchord.data.sources.segments

import com.music.bitchord.data.DebugLog
import com.music.bitchord.data.http.HttpStatusException
import com.music.bitchord.data.proxy.ProxyHttpClients
import com.music.bitchord.data.sources.PlaybackCodecCapabilities
import com.music.bitchord.data.sources.SourceResolver
import com.music.bitchord.data.sources.StreamFormat
import com.music.bitchord.data.sources.StreamRequest
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.io.readByteArray

/** Fetches a song served in pieces and hands it over as one file, from its first piece on. */
internal object SegmentedAudio {
    private const val MAX_TEXT = 4L * 1024 * 1024
    private const val MAX_PIECE = 256L * 1024 * 1024
    private const val TRIES = 6

    /** Addresses found, or said by their add-on, to be documents and not files. */
    private val found = MutableStateFlow<Map<String, ManifestKind?>>(emptyMap())
    fun remember(url: String, kind: ManifestKind? = null) { found.update { (if (it.size > 500) emptyMap() else it) + (url to (kind ?: it[url])) } }
    fun known(url: String): Boolean = url in found.value || AudioManifest.looksLikeOne(url)
    fun kind(url: String): ManifestKind? = found.value[url] ?: if (!AudioManifest.looksLikeOne(url)) null
        else if (url.substringBefore('?').endsWith(".mpd", ignoreCase = true)) ManifestKind.DASH else ManifestKind.HLS

    /** What may be spent on the song that is playing. */
    fun playbackWish(): Wish = wish(SourceResolver.requestForNow()).let {
        if (PlaybackCodecCapabilities.allowLosslessSources) it else it.copy(lossless = false)
    }
    fun downloadWish(): Wish = wish(SourceResolver.requestForDownload())
    fun wish(request: StreamRequest): Wish = when (request) {
        is StreamRequest.Lossless -> Wish()
        is StreamRequest.Best -> Wish(lossless = false)
        is StreamRequest.Capped -> Wish(request.capKbps, lossless = false)
    }

    /** The pieces named by the document at [address]; [text] when it has been read already. */
    suspend fun open(address: String, headers: Map<String, String>, text: String? = null, wish: Wish = playbackWish()): Rendition {
        val (document, url) = text?.let { it to address } ?: this.text(address, headers)
        val found = when (AudioManifest.kindOf(document.encodeToByteArray(0, minOf(document.length, 2048)))) {
            ManifestKind.DASH -> AudioManifest.dash(document, url, wish)
            ManifestKind.HLS -> {
                val variant = AudioManifest.variant(document, url, wish)
                if (variant == null) AudioManifest.hls(document, url) else this.text(variant.url, headers).let { (list, at) -> AudioManifest.hls(list, at, variant) }
            }
            null -> throw ManifestException("Not a DASH or HLS document")
        }
        if (found.pieces.any { !it.url.startsWith("https://") && !it.url.startsWith("http://") }) throw ManifestException("A piece without a web address")
        return found
    }

    /** What the song really is, from its own header; null when it cannot be played from here. */
    suspend fun describe(url: String, headers: Map<String, String>, wish: Wish = playbackWish()): StreamFormat? = try {
        val rendition = open(url, headers, wish = wish)
        remember(url)
        val reader = Unwrap(rendition.seconds)
        for (piece in rendition.pieces.take(if (rendition.hasHeader) 2 else 1)) {
            reader.pieceStarts()
            // The header is small; of anything else the opening is enough.
            fetch(piece, headers, limit = 256 * 1024) { reader.push(it) }
            if (reader.facts != null) break
        }
        reader.facts?.takeIf { AudioManifest.rank(it.codec) > 0 }?.let { facts ->
            StreamFormat(facts.codec, rendition.kbps?.takeIf { it > 0 }, facts.sampleRateHz ?: rendition.sampleRateHz, facts.bitDepth, verified = true)
        }
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (failure: Throwable) { DebugLog.w("a song in pieces was not usable: ${failure.message}"); null }

    /**
     * The whole song, piece after piece. The next piece is on its way while one is
     * being written, or a hi-res song would wait at every seam.
     */
    suspend fun copy(
        rendition: Rendition, headers: Map<String, String>, awaitConnectivity: suspend () -> Unit = {},
        write: suspend (extension: String, bytes: ByteArray) -> Unit,
    ) = coroutineScope {
        val reader = Unwrap(rendition.seconds)
        suspend fun out(bytes: ByteArray) { if (bytes.isNotEmpty()) write(reader.extension ?: "m4a", bytes) }
        if (rendition.pieces.size == 1) {
            // One long file: written as it comes, and gone on with where the line broke.
            var at = 0L; var failures = 0
            while (true) {
                awaitConnectivity()
                try {
                    fetch(rendition.pieces[0], headers, skip = at) { at += it.size; failures = 0; out(reader.push(it)) }
                    break
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Throwable) { if (!again(failure, ++failures)) throw failure }
            }
        } else {
            val (small, large) = rendition.pieces.let { if (rendition.hasHeader) it.take(1) to it.drop(1) else emptyList<Piece>() to it }
            for (piece in small) { reader.pieceStarts(); out(reader.push(whole(piece, headers, awaitConnectivity))) }
            var next = async { whole(large[0], headers, awaitConnectivity) }
            for (index in large.indices) {
                val bytes = next.await()
                if (index + 1 < large.size) next = async { whole(large[index + 1], headers, awaitConnectivity) }
                currentCoroutineContext().ensureActive()
                reader.pieceStarts()
                out(reader.push(bytes))
            }
        }
        out(reader.finish())
    }

    private suspend fun whole(piece: Piece, headers: Map<String, String>, awaitConnectivity: suspend () -> Unit): ByteArray {
        var failures = 0
        while (true) {
            awaitConnectivity()
            try {
                val parts = mutableListOf<ByteArray>()
                fetch(piece, headers) { parts += it }
                val all = ByteArray(parts.sumOf { it.size }); var at = 0
                for (part in parts) { part.copyInto(all, at); at += part.size }
                return all
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Throwable) { if (!again(failure, ++failures)) throw failure }
        }
    }

    private suspend fun again(failure: Throwable, failures: Int): Boolean {
        if (failure is ManifestException || failure is IllegalStateException && failure !is HttpStatusException) return false
        if (failure is HttpStatusException && failure.status in 400..499 && failure.status !in listOf(408, 425, 429)) return false
        if (failures >= TRIES) return false
        delay(minOf(8000L, 250L shl minOf(failures, 5)))
        return true
    }

    /** A document, and where it was in the end. */
    private suspend fun text(url: String, headers: Map<String, String>): Pair<String, String> =
        ProxyHttpClients.clientFor(url).prepareGet(url) {
            headers.forEach { (key, value) -> header(key, value) }
            timeout { requestTimeoutMillis = 20_000; connectTimeoutMillis = 8_000; socketTimeoutMillis = 20_000 }
        }.execute { response ->
            if (response.status.value !in 200..299) throw HttpStatusException(response.status.value)
            val channel = response.bodyAsChannel()
            // Asked of an ordinary file too, which is not read any further than this.
            val head = channel.readRemaining(2048).readByteArray()
            if (AudioManifest.kindOf(head) == null) throw ManifestException("Not a DASH or HLS document")
            val bytes = head + channel.readRemaining(MAX_TEXT).readByteArray()
            if (bytes.size > MAX_TEXT) throw ManifestException("The document is too long")
            bytes.decodeToString() to response.call.request.url.toString()
        }

    private suspend fun fetch(piece: Piece, headers: Map<String, String>, skip: Long = 0, limit: Int? = null, take: suspend (ByteArray) -> Unit) {
        val from = (piece.from ?: 0L) + skip
        ProxyHttpClients.clientFor(piece.url).prepareGet(piece.url) {
            headers.forEach { (key, value) -> header(key, value) }
            if (from > 0 || piece.to != null) header(HttpHeaders.Range, "bytes=$from-${piece.to ?: ""}")
            timeout { requestTimeoutMillis = 15 * 60_000; connectTimeoutMillis = 15_000; socketTimeoutMillis = 30_000 }
        }.execute { response ->
            val code = response.status.value
            if (code !in 200..299) throw HttpStatusException(code)
            // A server that does not cut sends all of it from the start.
            var over = if (code == 206) 0L else from
            val wanted = piece.to?.let { it - from + 1 }
            val length = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()?.takeIf { response.headers[HttpHeaders.ContentEncoding].let { it == null || it == "identity" } }
            val channel = response.bodyAsChannel()
            val buffer = ByteArray(64 * 1024)
            var read = 0L; var given = 0L
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = channel.readAvailable(buffer, 0, buffer.size)
                if (count < 0) break
                read += count
                var start = 0; var end = count
                if (over > 0) { start = minOf(over, count.toLong()).toInt(); over -= start }
                if (wanted != null) end = minOf(end.toLong(), start + wanted - given).toInt()
                if (end > start) { given += end - start; if (given > MAX_PIECE && limit == null && piece.to != null) throw ManifestException("A piece is too long"); take(buffer.copyOfRange(start, end)) }
                if (wanted != null && given >= wanted || limit != null && given >= limit) return@execute
            }
            if (length != null && read < length) throw kotlinx.io.IOException("A piece ended early")
            if (given == 0L) throw kotlinx.io.IOException("An empty piece")
        }
    }
}
