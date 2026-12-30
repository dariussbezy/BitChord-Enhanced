package com.music.bitchord.data.sources

import com.music.bitchord.data.sources.segments.SegmentedAudio
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.coroutines.resume

/** Host decoder evidence, collected before a provider answer participates in ranking. */
@OptIn(ExperimentalAtomicApi::class)
object StreamVerification {
    interface Verifier {
        fun verify(url: String, headers: Map<String, String>, callback: Callback)
    }
    fun interface Callback {
        fun onResult(codec: String?, kbps: Int?, sampleRateHz: Int?, bitDepth: Int?)
    }
    private val native = AtomicReference<Verifier?>(null)
    fun register(verifier: Verifier?) { native.store(verifier) }

    /** Opens a file and says what it holds, null when it cannot be read. */
    fun interface Opener { suspend fun open(stream: SourceStream): StreamFormat? }
    private val opener = AtomicReference<Opener?>(null)

    /** For a host without a [Verifier]: used only where a listener asks whether a source works. */
    fun registerOpener(to: Opener?) { opener.store(to) }

    /** What [stream] really holds. As it is where a verifier has already read it, or nothing here can. */
    internal suspend fun open(stream: SourceStream): SourceStream? {
        if (native.load() != null) return stream.takeIf {
            it.format.verified || SegmentedAudio.known(it.url) || PlaybackCodecCapabilities.canRenderDolby(it.format.codec, it.headers)
        }
        val by = opener.load() ?: return stream
        return by.open(stream)?.let { stream.copy(format = it) }
    }

    /**
     * [patient] when something plays meanwhile. A server that fetches the file
     * from somewhere else first takes seconds to its first byte, and a copy that
     * was found was thrown away for it.
     */
    internal suspend fun verify(stream: SourceStream, patient: Boolean = false): SourceStream? {
        if (PlaybackCodecCapabilities.canRenderDolby(stream.format.codec, stream.headers)) return stream
        // A song in pieces is a document to the decoder. What it holds is read from its first piece.
        if (SegmentedAudio.known(stream.url)) return pieces(stream)
        val verifier = native.load() ?: return stream // Other hosts retain their own playback verification.
        val format = withTimeoutOrNull(if (patient) 12_000 else 1_800) {
            suspendCancellableCoroutine { continuation ->
                val answered = AtomicReference(false)
                verifier.verify(stream.url, stream.headers) { codec, kbps, rate, depth ->
                    if (answered.compareAndSet(false, true) && continuation.isActive) {
                        continuation.resume(if (codec.isNullOrBlank() || rate == null || rate <= 0) null else
                            StreamFormat(codec, kbps?.takeIf { it > 0 }, rate, depth?.takeIf { it > 0 }, verified = true))
                    }
                }
            }
        }
        if (format == null) {
            pieces(stream)?.let { return it }
            SourceResolutionReport.record("verification_failed")
            return null
        }
        if (stream.format.isLossless == true && format.isLossless != true) {
            SourceResolutionReport.record("provider_lossy")
        }
        return stream.copy(format = format)
    }

    private suspend fun pieces(stream: SourceStream): SourceStream? {
        val format = withTimeoutOrNull(6_000) { SegmentedAudio.describe(stream.url, stream.headers) } ?: return null
        return stream.copy(format = format.copy(kbps = format.kbps ?: stream.format.kbps, bitDepth = format.bitDepth ?: stream.format.bitDepth))
    }
}
