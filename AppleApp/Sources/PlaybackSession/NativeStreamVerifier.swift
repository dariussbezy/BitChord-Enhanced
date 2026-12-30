import Foundation
import BitChordShared

/// Bounded worker admission: slow providers cannot create an unbounded probe queue.
final class NativeStreamVerifier: StreamVerificationVerifier, @unchecked Sendable {
    static let shared = NativeStreamVerifier()
    private let slots = DispatchSemaphore(value: 6)
    private let probe = PlayerEngine()

    static func verifyCachedFile(_ path: String) -> VerifiedAudioSourceRec? {
        try? shared.probe.verifyAudioSource(source: path, headers: nil)
    }

    static func install() {
        StreamVerification.shared.register(verifier: shared)
        SourceActivity.shared.listen(to: ActivityLog())
    }

    /// What the addons did for a song, in the report the listener can send.
    private final class ActivityLog: SourceActivityListener {
        func onLine(line: String) { PlaybackDebugLog.shared.record(line) }
    }

    func verify(url: String, headers: [String: String], callback: StreamVerificationCallback) {
        DispatchQueue.global(qos: .userInitiated).async { [self] in
            // A slow server keeps its turn for seconds. The next waits a little
            // rather than being taken for a file nobody can read.
            guard slots.wait(timeout: .now() + 5) == .success else {
                callback.onResult(codec: nil, kbps: nil, sampleRateHz: nil, bitDepth: nil)
                return
            }
            defer { slots.signal() }
            do {
                let result = try probe.verifyAudioSource(source: url, headers: headers)
                callback.onResult(
                    codec: result.format.codec,
                    kbps: result.estimatedKbps.map { KotlinInt(value: Int32(clamping: $0)) },
                    sampleRateHz: KotlinInt(value: Int32(clamping: result.format.sampleRate)),
                    bitDepth: KotlinInt(value: Int32(clamping: result.format.bitDepth))
                )
            } catch {
                PlaybackDebugLog.shared.record("a source's file could not be read: \(error)")
                callback.onResult(codec: nil, kbps: nil, sampleRateHz: nil, bitDepth: nil)
            }
        }
    }
}
