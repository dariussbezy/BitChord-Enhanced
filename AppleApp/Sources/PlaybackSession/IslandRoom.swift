#if os(iOS)
import Foundation
import UIKit

/// Leaves the Dynamic Island to the lyrics for as long as they are switched on.
///
/// iOS shows one of the two things an app has in the island at full width, and
/// the player wins it over the words at the first touch. The only way for an app
/// to have no player there is to play alongside other apps, and then the Lock
/// Screen and the headphone buttons have none either.
///
/// It used to be done only while the words were up over another app, and taken
/// back each time the phone was locked, the song stopped or BitChord was opened.
/// iOS did not always follow: the player stayed, or came back beside the words.
/// Now it changes with the switch and with nothing else.
@MainActor
final class IslandRoom {
    static let shared = IslandRoom()

    private static let state = Flag(Customize.islandHasOnlyLyrics)
    /// Read by the audio session's own queue.
    nonisolated static var cleared: Bool { state.value }

    private final class Flag: @unchecked Sendable {
        private let lock = NSLock()
        private var on: Bool
        init(_ on: Bool) { self.on = on }
        var value: Bool {
            get { lock.withLock { on } }
            set { lock.withLock { on = newValue } }
        }
    }

    /// iOS did not let the player come back with the app away: it does when the
    /// app is opened.
    private var stuck = false

    /// On the player's own tick.
    func tick(_ player: PlaybackController) {
        let wanted = Customize.islandHasOnlyLyrics
        guard wanted != Self.cleared else {
            // As it was when the app began, too.
            if !stuck, player.nowPlayingHidden != wanted { player.nowPlayingHidden = wanted }
            return
        }
        guard wanted || !stuck else { return }
        // Another app's sound would be cut off by the player coming back.
        if !wanted, UIApplication.shared.applicationState == .background, AudioSessionManager.isOtherAudioPlaying { return }
        set(wanted, player)
    }

    /// The app is open again, and about to take the audio session up.
    func opened(_ player: PlaybackController) {
        stuck = false
        tick(player)
    }

    private func set(_ cleared: Bool, _ player: PlaybackController) {
        guard cleared || !stuck else { return }
        let gone = UIApplication.shared.applicationState == .background
        Self.state.value = cleared
        player.nowPlayingHidden = cleared
        Task { [weak self] in
            var done = await AudioSessionManager.changeMixing()
            if !done, cleared {
                // Said no in passing, as in the middle of a change of output.
                try? await Task.sleep(for: .seconds(2))
                if Self.cleared { done = await AudioSessionManager.changeMixing() }
            }
            guard !done, !cleared, gone, let self, !Self.cleared else { return }
            self.giveUp()
        }
    }

    /// iOS stopped the song for wanting the player back with the app away. True
    /// when that is what it was: the song goes on, and the player waits.
    func tookBack(_ player: PlaybackController) -> Bool {
        guard !Self.cleared, !stuck, AudioSessionManager.sharingJustChanged,
              UIApplication.shared.applicationState == .background, Customize.islandHasOnlyLyrics else { return false }
        giveUp()
        player.outputRouteChanged()
        return true
    }

    private func giveUp() {
        PlaybackDebugLog.shared.record("island: iOS keeps the player hidden until the app is opened")
        stuck = true
        Self.state.value = true
    }
}
#endif
