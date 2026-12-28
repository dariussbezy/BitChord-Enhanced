import Foundation
import BitChordShared
#if os(iOS)
import UIKit
#else
import AppKit
#endif

/// What a touch *meant* — the shape of the buzz is this file's business.
/// Mirrors upstream `ui/haptics/Haptic` so the UI worker can call the same names.
enum Haptic {
    case tick, tap, select
    case toggleOn, toggleOff
    case skipNext, skipPrevious
    case resume, pause, expand
}

/// Tiny helper over `UIImpactFeedbackGenerator` / `NSHapticFeedbackManager`.
enum Haptics {
    /// The app-level switch, read from settings so a change takes effect
    /// without a relaunch. Upstream `HapticsSettings.enabled` /
    /// `AppSettings.hapticFeedbackEnabled` (`haptic_feedback_enabled`).
    static var isEnabled: Bool {
        PlatformSettings.shared.getBoolean(key: "haptic_feedback_enabled", default: true)
    }

    /// What a touch was for, each with a switch of its own.
    enum Kind: String, CaseIterable, Identifiable {
        case transport, skips, buttons, lists

        var id: String { rawValue }
        var title: String {
            switch self {
            case .transport: String(localized: "Play and Pause")
            case .skips: String(localized: "Next and Back")
            case .buttons: String(localized: "Buttons and Switches")
            case .lists: String(localized: "Lyrics and Opening Pages")
            }
        }
        var detail: String {
            switch self {
            case .transport: String(localized: "On the player and the small player")
            case .skips: String(localized: "Swipes on the small player included")
            case .buttons: String(localized: "Shuffle, repeat, AutoMix and the rest")
            case .lists: String(localized: "Choosing a line, opening the player")
            }
        }
        var example: Haptic {
            switch self {
            case .transport: .resume
            case .skips: .skipNext
            case .buttons: .toggleOn
            case .lists: .select
            }
        }
        fileprivate var key: String { "haptics_" + rawValue }

        fileprivate static func of(_ haptic: Haptic) -> Kind {
            switch haptic {
            case .resume, .pause: .transport
            case .skipNext, .skipPrevious: .skips
            case .tap, .toggleOn, .toggleOff: .buttons
            case .tick, .select, .expand: .lists
            }
        }
    }

    static func plays(_ kind: Kind) -> Bool { UserDefaults.standard.object(forKey: kind.key) as? Bool ?? true }
    static func set(_ kind: Kind, _ on: Bool) { UserDefaults.standard.set(on, forKey: kind.key) }

    static let strengthKey = "haptics_strength"
    static let usualStrength = 0.6
    static let strengths = 0.2...1.0
    private static var strength: Double {
        let kept = UserDefaults.standard.object(forKey: strengthKey) as? Double ?? usualStrength
        return min(max(kept, strengths.lowerBound), strengths.upperBound)
    }

#if os(iOS)
    /// Kept: one made for a single tap was gone again before the motor, which
    /// first has to wake up, had played it.
    @MainActor private static var generators: [UIImpactFeedbackGenerator.FeedbackStyle: UIImpactFeedbackGenerator] = [:]
#endif

    static func play(_ haptic: Haptic) {
        guard isEnabled, plays(.of(haptic)) else { return }
#if os(iOS)
        // How much of the whole each is, whatever the whole is set to.
        let share: Double
        switch haptic {
        case .tick: share = 0.5
        case .tap: share = 0.7
        case .toggleOff, .pause: share = 0.8
        case .select, .toggleOn, .resume, .expand, .skipNext, .skipPrevious: share = 1
        }
        let force = strength * share
        let sharp = haptic == .skipNext || haptic == .skipPrevious
        let style: UIImpactFeedbackGenerator.FeedbackStyle = force > 0.75 ? .heavy : sharp ? .rigid : force > 0.4 ? .medium : .light
        let intensity = min(1, 0.35 + force * 0.75)
        Task { @MainActor in
            let generator = generators[style] ?? UIImpactFeedbackGenerator(style: style)
            generators[style] = generator
            generator.impactOccurred(intensity: intensity)
            generator.prepare()
        }
#elseif os(macOS)
        let pattern: NSHapticFeedbackManager.FeedbackPattern
        switch haptic {
        case .tick, .tap:
            pattern = .alignment
        case .select, .toggleOn, .toggleOff, .resume, .pause, .expand:
            pattern = .generic
        case .skipNext, .skipPrevious:
            pattern = .levelChange
        }
        NSHapticFeedbackManager.defaultPerformer.perform(pattern, performanceTime: .now)
#endif
    }
}
