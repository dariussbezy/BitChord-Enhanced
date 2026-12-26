#if os(iOS)
import SwiftUI
import UIKit

/// Leaves a picture of the player in its place while the app is being left.
///
/// As the app switcher opens, iOS moves and shrinks what the app has on screen,
/// and draws all of it again for every frame: the glass, the blurred lines, the
/// covers melting into their backdrops. That is far more than it can do in time,
/// and the whole phone stuttered until the app was gone and iOS had a picture of
/// its own. With the picture there from the start it moves one flat image.
@MainActor
final class SwitcherPicture {
    static let shared = SwitcherPicture()

    private var picture: UIView?
    private var hidden: [UIView] = []
    private var watching = false
    private var giveUp: Task<Void, Never>?

    /// From the app's first frame.
    func start() {
        guard !watching, UIDevice.current.userInterfaceIdiom == .phone else { return }
        watching = true
        let center = NotificationCenter.default
        // These live as long as the app, so the observers are never removed.
        _ = center.addObserver(forName: UIApplication.willResignActiveNotification, object: nil, queue: .main) { _ in
            MainActor.assumeIsolated { SwitcherPicture.shared.put() }
        }
        for name in [UIApplication.willEnterForegroundNotification, UIApplication.didBecomeActiveNotification] {
            _ = center.addObserver(forName: name, object: nil, queue: .main) { _ in
                MainActor.assumeIsolated { SwitcherPicture.shared.take() }
            }
        }
    }

    private func put() {
        // A window that goes on in other apps is taken from what is on screen.
        guard picture == nil, AppServices.shared.appModel.nowPlayingPresented,
              !LyricsWindow.shared.on, !VideoPlayback.shared.presents,
              let window = UIApplication.shared.connectedScenes
                  .compactMap({ ($0 as? UIWindowScene)?.keyWindow }).first,
              let made = window.snapshotView(afterScreenUpdates: false) else { return }
        made.frame = window.bounds
        made.backgroundColor = .black
        made.isUserInteractionEnabled = false
        hidden = window.subviews.filter { !$0.isHidden }
        window.addSubview(made)
        for view in hidden { view.isHidden = true }
        picture = made
        // Control Center, a call or a question of the system's can lie over the
        // app for longer. The player goes on under it then.
        giveUp = Task { [weak self] in
            try? await Task.sleep(for: .seconds(3))
            guard !Task.isCancelled, UIApplication.shared.applicationState != .background else { return }
            self?.take()
        }
    }

    private func take() {
        giveUp?.cancel()
        giveUp = nil
        for view in hidden { view.isHidden = false }
        hidden = []
        picture?.removeFromSuperview()
        picture = nil
    }
}
#endif
