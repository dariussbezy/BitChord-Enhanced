import BitChordShared
import Foundation

extension PlaybackController {
    /// The settings and the state of things that decide what a song plays from,
    /// for the top of a diagnostic report. Nothing here names an account or an
    /// address.
    func diagnosticFacts() async -> String {
        let settings = PlatformSettings.shared
        func on(_ value: Bool) -> String { value ? "on" : "off" }
        func size(_ bytes: Int64) -> String { ByteCountFormatter.string(fromByteCount: bytes, countStyle: .file) }

        let kept = await StreamFileCache.shared.entries()
        let lossless = kept.filter { QualityUpgrade.Format.isLosslessCodec($0.codec) }
        let limit = settings.getLong(key: "audio_cache_limit_bytes", default: AppSettings.shared.USUAL_CACHE_LIMIT_BYTES)
        let free = (try? URL(fileURLWithPath: NSHomeDirectory())
            .resourceValues(forKeys: [.volumeAvailableCapacityForImportantUsageKey]).volumeAvailableCapacityForImportantUsage) ?? 0
        let heat: String
        switch ProcessInfo.processInfo.thermalState {
        case .nominal: heat = "cool"
        case .fair: heat = "warm"
        case .serious: heat = "hot, iOS slows the app down"
        case .critical: heat = "very hot, iOS slows the app down"
        @unknown default: heat = "unknown"
        }

        var lines = [
            "  Quality wanted: \(AppSettings.shared.effectiveAudioQuality(metered: NetworkQuality.shared.metered).name.lowercased())"
                + " (\(NetworkQuality.shared.connected ? (NetworkQuality.shared.metered ? "on mobile data" : "on Wi-Fi") : "no connection"))",
            "  AutoPlay \(on(autoplayEnabled)), AutoMix \(on(automixEnabled)), offline mode \(on(OfflinePlaybackPolicy.isEnabled))",
            "  Songs kept to play again: \(kept.count), \(lossless.count) of them lossless, \(size(kept.reduce(0) { $0 + $1.bytes }))"
                + " of \(limit == Int64.max ? "unlimited" : size(limit))",
            "  Free space: \(size(free)). Phone: \(heat)\(ProcessInfo.processInfo.isLowPowerModeEnabled ? ", low power mode" : "")",
        ]
        if LyricModelFile.wanted {
            let model = await LyricListener.shared.stateNow
            let timed = lyrics.filter { !$0.words.isEmpty }.count
            lines.append(
                "  Word timing: \(LyricModelFile.compiled == nil ? "the model is not on the phone" : model)"
                    + ". This song: \(lyricsAlignmentState), \(timed) of \(lyrics.filter { !$0.isGap }.count) lines have words timed"
                    + (lyricsAlignmentTask == nil ? "" : ", still listening")
                    + String(format: ". Clock of the words %.1f s, of the song %.1f s", livePosition(at: Date()), playbackPosition)
            )
        }
        let sources = SourceListState.shared
        let addons = sources.configs.filter { $0.kind == "ADDON" }
        if addons.isEmpty {
            lines.append("  Addons: \(sources.hasLoaded ? "none" : "the Addons & Sources page has not been opened since the start")")
        }
        for addon in addons {
            let health = sources.health[addon.id]
            var state = "not checked"
            if !addon.enabled { state = "off" }
            else if health?.name == "ok" { state = "answers" }
            else if health?.name == "unreachable" { state = "cannot be reached (\(health?.detail ?? ""))" }
            else if health?.name == "rejected" { state = "refuses (\(health?.detail ?? ""))" }
            lines.append("  Addon \(addon.displayName): \(state)")
        }
        return lines.joined(separator: "\n")
    }
}
