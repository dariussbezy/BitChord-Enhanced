import BitChordShared
import Foundation
#if os(iOS)
import UIKit
#endif

/// Music that starts or goes on after a pause comes up from silence over a
/// moment instead of being there at its full level at once.
enum StartFade {
    static let switchKey = "start_fade"
    static let secondsKey = "start_fade_seconds"
    /// Soft without being waited for.
    static let usual = 0.8
    static let range = 0.2...5.0

    static var isOn: Bool { UserDefaults.standard.object(forKey: switchKey) as? Bool ?? true }

    /// Zero when it is switched off.
    static var seconds: Double {
        guard isOn else { return 0 }
        let kept = UserDefaults.standard.object(forKey: secondsKey) as? Double ?? usual
        return min(max(kept, range.lowerBound), range.upperBound)
    }
}

#if os(iOS)
/// Asks iOS to let the app finish something with the screen off. Without a name
/// it asks for nothing.
final class BackgroundHold: @unchecked Sendable {
    private let lock = NSLock()
    private var id = UIBackgroundTaskIdentifier.invalid

    @MainActor
    init(_ name: String?) {
        guard let name else { return }
        let made = UIApplication.shared.beginBackgroundTask(withName: name) { [weak self] in self?.end() }
        lock.withLock { id = made }
    }

    func end() {
        let ending = lock.withLock { () -> UIBackgroundTaskIdentifier in
            defer { id = .invalid }
            return id
        }
        guard ending != .invalid else { return }
        Task { @MainActor in UIApplication.shared.endBackgroundTask(ending) }
    }
}
#endif
