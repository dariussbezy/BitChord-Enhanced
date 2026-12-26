#if os(iOS)
import Foundation
import Observation

/// How the lyrics show in the Dynamic Island, for everything that shows or
/// changes it: the menu used to go on saying "on" after they were switched off.
@MainActor
@Observable
final class IslandLyrics {
    static let shared = IslandLyrics()

    enum Style: CaseIterable, Identifiable {
        case off, animated, progress

        var id: Self { self }
        var title: String {
            switch self {
            case .off: String(localized: "Off")
            case .animated: String(localized: "Animated")
            case .progress: String(localized: "Like a Download")
            }
        }

        @MainActor static var offered: [Style] { LyricProgressTask.supported ? allCases : [.off, .animated] }
    }

    private(set) var style: Style

    private static let explainedKey = "lyrics_island_explained"

    private init() {
        style = LyricActivityController.shared.on ? .animated : LyricProgressTask.shared.on ? .progress : .off
    }

    func use(_ style: Style, controller: PlaybackController) {
        self.style = style
        LyricActivityController.shared.set(style == .animated)
        LyricProgressTask.shared.set(style == .progress)
        controller.audioPolicyChanged()
    }

    /// Stop, beside the words drawn like a download, pauses the song.
    nonisolated static var stopPauses: Bool {
        get { UserDefaults.standard.object(forKey: "lyrics_island_stop_pauses") as? Bool ?? true }
        set { UserDefaults.standard.set(newValue, forKey: "lyrics_island_stop_pauses") }
    }

    /// Whether the listener has read what to expect. Told once, and again when
    /// asked for.
    var explained: Bool {
        get { UserDefaults.standard.bool(forKey: Self.explainedKey) }
        set { UserDefaults.standard.set(newValue, forKey: Self.explainedKey) }
    }
}
#endif
