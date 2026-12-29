#if os(iOS)
import BackgroundTasks
import BitChordShared
import Foundation
import UIKit

/// The lyrics in the kind of Live Activity iOS draws for a download: the sung
/// line as its title, the coming one under it, and the song as the progress.
///
/// Off until asked for. It is how Brave shows its downloads, and it stays open
/// where an app's own activity closes at a touch. What it looks like is up to
/// iOS, and so is when it ends. It has one row for each of the two, so a longer
/// line comes in pieces as it is sung.
///
/// iOS leaves a failed task standing with a warning sign, and an app has no way
/// to take it down. It calls one failed when its progress stands still for about
/// half a minute, so this one always moves, whatever the song does; and when it
/// ends the task by itself, it is told at once that all went well.
///
/// Its one documented control is Stop, which iOS tells apart from its own ending
/// of the task by nothing (Apple says so itself: developer.apple.com/forums/
/// thread/818889). Pressed over another app it pauses the song, as a stop button
/// over a song is taken to; with the phone locked or BitChord open nobody can have
/// pressed it, and the song plays on.
///
/// Made small by the listener, one stays small for as long as it lives, and an
/// app is not told. So each time BitChord is opened it is ended and another
/// begins, open again over the next app: before, only a restart brought that.
///
/// There is one at a time, always under the same name, as Brave has it. With a
/// name for each, and the next begun before the last had ended, iOS kept the rows
/// of all that were done, and "Completed" stood beside the words.
@MainActor
final class LyricProgressTask {
    static let shared = LyricProgressTask()
    static let settingKey = "lyrics_island_progress"

    /// `BGContinuedProcessingTask`, which is newer than the oldest iOS here.
    private var task: BGTask?
    private weak var player: PlaybackController?
    private let reader = SungLineReader()
    /// When iOS was last asked for the task, until it begins.
    private var asked: Date?
    private var retryAfter = Date.distantPast
    /// How often in a row iOS said no.
    private var refusals = 0
    private var stillSince: Date?
    /// The song went on again with the app away, where iOS may refuse a new task:
    /// it is asked for once, and otherwise when the app is next open.
    private var asksAway = false
    /// BitChord was left since the task began, and once it is open again the task
    /// is due to be followed by a new one.
    private var wasAway = false
    private var openSince: Date?
    private var shown: (title: String, subtitle: String)?
    /// What the progress counts for the song playing: it only ever goes up, from
    /// one song to the next as well.
    private var stretch: (song: String, from: Int64, span: Int64)?
    private var movedAt = Date.distantPast
    /// Why there is nothing to see, for the menu to say.
    private(set) var problem: String?

    /// The row iOS gives the title in the Dynamic Island, and its type.
    private static let room = 178.0
    private static let font = UIFont.systemFont(ofSize: 17, weight: .semibold)

    /// How long it outlives the song.
    private static let pauseSeconds = 5.0
    /// Between one that ended and the next: under the same name, iOS could take
    /// the new one for the old.
    private static let gap = 1.0
    /// A look into BitChord shorter than this leaves the words as they are: a
    /// new task may only be asked for with the app open.
    private static let look = 2.0
    /// How often the progress moves.
    private static let step = 3.0

    /// The words are in the island.
    var shows: Bool { task != nil }

    /// One of the two at a time: the app's own activity goes first.
    var on: Bool {
        PlatformSettings.shared.getBoolean(key: Self.settingKey, default: false) && !LyricActivityController.shared.on
    }

    func set(_ on: Bool) {
        PlatformSettings.shared.putBoolean(key: Self.settingKey, value: on)
        retryAfter = .distantPast
        refusals = 0
        problem = nil
        if !on { finish() }
    }

    // MARK: - With iOS

    static var supported: Bool {
        if #available(iOS 26.0, *) { return true }
        return false
    }

    /// The name the app declares for the task. It has to begin with the app's own,
    /// which a signing app may have changed.
    private static let identifier: String? = {
        guard let app = Bundle.main.bundleIdentifier,
              let declared = Bundle.main.object(forInfoDictionaryKey: "BGTaskSchedulerPermittedIdentifiers") as? [String]
        else { return nil }
        return declared.first { $0 == app + ".lyrics" }
    }()
    private static var registered = false

    /// From the app's init, once.
    static func register() {
        guard #available(iOS 26.0, *), !registered, let identifier else { return }
        registered = BGTaskScheduler.shared.register(forTaskWithIdentifier: identifier, using: .main) { task in
            MainActor.assumeIsolated {
                guard let task = task as? BGContinuedProcessingTask else { return task.setTaskCompleted(success: true) }
                shared.began(task)
            }
        }
    }

    @available(iOS 26.0, *)
    private func ask(title: String, subtitle: String, away: Bool) {
        guard Self.registered, let identifier = Self.identifier else {
            refused(String(localized: "This copy was signed under another name, so iOS does not allow it"))
            return
        }
        let request = BGContinuedProcessingTaskRequest(identifier: identifier, title: title, subtitle: subtitle)
        do {
            try BGTaskScheduler.shared.submit(request)
            asked = Date()
        } catch {
            if away {
                PlaybackDebugLog.shared.record("lyric task refused with the app away: \(error.localizedDescription)")
            } else {
                refused(error.localizedDescription)
            }
        }
    }

    private func refused(_ why: String) {
        asked = nil
        refusals += 1
        retryAfter = Date().addingTimeInterval(refusals < 4 ? 8 : 60)
        if problem != why { PlaybackDebugLog.shared.record("lyric task refused: \(why)") }
        problem = why
    }

    @available(iOS 26.0, *)
    private func began(_ task: BGContinuedProcessingTask) {
        asked = nil
        guard on, let player, let song = player.current else { return Self.complete(task) }
        if let before = self.task as? BGContinuedProcessingTask, before !== task { Self.complete(before) }
        self.task = task
        refusals = 0
        problem = nil
        shown = nil
        stretch = nil
        movedAt = .distantPast
        PlaybackDebugLog.shared.record("lyric task began")
        task.expirationHandler = { [weak self, weak task] in
            // Before this returns: a task still open by then has failed, to iOS.
            guard let task else { return }
            Self.complete(task)
            let ended = ObjectIdentifier(task)
            Task { @MainActor in
                // Not one that has been followed by another since.
                guard let self, let now = self.task, ObjectIdentifier(now) == ended else { return }
                self.stopped()
            }
        }
        update(task, song, player)
    }

    /// Done, down to its last step: one that ends short of it has failed, to iOS.
    @available(iOS 26.0, *)
    nonisolated private static func complete(_ task: BGContinuedProcessingTask) {
        if task.progress.totalUnitCount < 1 { task.progress.totalUnitCount = 1 }
        task.progress.completedUnitCount = task.progress.totalUnitCount
        task.setTaskCompleted(success: true)
    }

    /// Stop was pressed, or iOS wanted the task to end.
    private func stopped() {
        let app = UIApplication.shared
        let pressed = app.applicationState == .background && !LyricActivityController.shared.locking && IslandLyrics.stopPauses
        PlaybackDebugLog.shared.record("lyric task ended by iOS or its Stop button" + (pressed ? ", the song pauses" : ""))
        forget()
        // Back once the song plays again or BitChord is opened, but not at once
        // beside the row of the one that ended.
        retryAfter = Date().addingTimeInterval(pressed ? 2 : 15)
        refusals = 0
        asksAway = false
        if pressed, let player, player.isPlaying { player.togglePlayPause() }
    }

    private func finish() {
        if #available(iOS 26.0, *), asked != nil, let identifier = Self.identifier {
            BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: identifier)
        }
        asked = nil
        if #available(iOS 26.0, *), let task = task as? BGContinuedProcessingTask {
            // Ended here, and not by iOS as well a moment later.
            task.expirationHandler = nil
            Self.complete(task)
        }
        forget()
    }

    private func forget() {
        task = nil
        shown = nil
    }

    // MARK: - With the song

    /// On the player's own tick.
    func tick(_ player: PlaybackController) {
        guard #available(iOS 26.0, *) else { return }
        self.player = player
        guard on, let song = player.current else {
            if task != nil || asked != nil { finish() }
            return
        }
        if player.state == .stopped || player.state == .paused {
            let since = stillSince ?? Date()
            stillSince = since
            if task != nil || asked != nil, Date().timeIntervalSince(since) > Self.pauseSeconds { finish() }
            return
        }
        if stillSince != nil {
            stillSince = nil
            asksAway = task == nil
        }
        let open = UIApplication.shared.applicationState == .active
        if !open {
            openSince = nil
            if UIApplication.shared.applicationState == .background { wasAway = true }
        } else if wasAway {
            let since = openSince ?? Date()
            openSince = since
            if task == nil {
                wasAway = false
            } else if Date().timeIntervalSince(since) >= Self.look {
                wasAway = false
                finish()
                retryAfter = Date().addingTimeInterval(Self.gap)
                // Left again before that, it is still asked for, once.
                asksAway = true
            }
        }
        reader.read(player.lyrics)
        guard let task = task as? BGContinuedProcessingTask else {
            if let asked, Date().timeIntervalSince(asked) > 15 {
                finish()
                if open { refused(String(localized: "iOS did not start it")) }
            }
            guard asked == nil, reader.timed, player.isPlaying, Date() >= retryAfter, open || asksAway else { return }
            asksAway = false
            let words = self.words(song, player)
            ask(title: words.title, subtitle: words.subtitle, away: !open)
            return
        }
        update(task, song, player)
    }

    /// The song's name and artist stand in where there are no words.
    private func words(_ song: QueueEntry, _ player: PlaybackController) -> (title: String, subtitle: String) {
        guard reader.timed, reader.naming(song.id, by: player) == nil else { return (song.title, song.artist) }
        let sung = reader.sungInPieces(by: player, room: Self.room) { text in
            Double((text as NSString).size(withAttributes: [.font: Self.font]).width)
        }
        return (sung.line ?? "♪", sung.next ?? song.title)
    }

    @available(iOS 26.0, *)
    private func update(_ task: BGContinuedProcessingTask, _ song: QueueEntry, _ player: PlaybackController) {
        let words = self.words(song, player)
        if shown?.title != words.title || shown?.subtitle != words.subtitle {
            shown = words
            task.updateTitle(words.title, subtitle: words.subtitle)
        }
        let now = Date()
        guard stretch?.song != song.id || now.timeIntervalSince(movedAt) >= Self.step else { return }
        movedAt = now
        let progress = task.progress
        if stretch?.song != song.id {
            // A song after another begins a little way in: the count may not go
            // back, and this keeps most of the ring for the song.
            let from = progress.completedUnitCount
            let span = from < Int64.max / 100 ? max(60_000, from * 6) : 60_000
            stretch = (song.id, from, span)
            progress.totalUnitCount = from + span
        }
        guard let stretch else { return }
        let part = player.duration > 0 ? min(1, max(0, player.livePosition(at: now) / player.duration)) : 0
        // Never quite done, and never standing still: a stream that waits for the
        // network, a song gone back in, or one without an end moves a hair.
        let at = max(progress.completedUnitCount + 1, stretch.from + Int64(Double(stretch.span) * 0.98 * part))
        if at >= progress.totalUnitCount { progress.totalUnitCount = at + stretch.span / 50 }
        progress.completedUnitCount = at
    }
}
#endif
