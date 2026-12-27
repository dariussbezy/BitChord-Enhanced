import Foundation

/// Why songs did not play. Kept for the reports, and to tell a failure that a
/// second ask gets past from one that it does not.
@MainActor
enum PlaybackFailures {
    private static var last: [(at: Date, title: String, why: String)] = []
    /// Songs asked for again by themselves, and when.
    private static var retried: [String: Date] = [:]

    static func note(_ title: String, _ error: Error) {
        note(title, why: (error as? InnertubeStreamResolver.StreamError)?.raw ?? error.localizedDescription)
    }

    static func note(_ title: String, why: String) {
        last.append((Date(), title, String(PlaybackDebugLog.sanitize(why).prefix(240))))
        if last.count > 12 { last.removeFirst(last.count - 12) }
    }

    /// Once a minute for a song, and not what a second ask makes worse or
    /// cannot change.
    static func worthAnotherTry(_ entry: QueueEntry, after error: Error) -> Bool {
        guard NetworkQuality.shared.connected, !OfflinePlaybackPolicy.isEnabled, !entry.isLocal,
              !(error is CancellationError), !InnertubeStreamResolver.StreamError.isBotCheck(error) else { return false }
        if let at = retried[entry.id], Date().timeIntervalSince(at) < 60 { return false }
        if retried.count > 64 { retried.removeAll() }
        retried[entry.id] = Date()
        return true
    }

    static var report: [String] {
        let files = OpenFiles.count()
        let free = (try? URL(fileURLWithPath: NSHomeDirectory())
            .resourceValues(forKeys: [.volumeAvailableCapacityForImportantUsageKey]))?.volumeAvailableCapacityForImportantUsage
        var out = ["open files: \(files.open) of \(files.limit), free space: "
            + (free.map { String(format: "%.1f GB", Double($0) / 1e9) } ?? "-")]
        let clock = DateFormatter()
        clock.dateFormat = "HH:mm:ss"
        for one in last { out.append("did not play \(clock.string(from: one.at)): \(one.title): \(one.why)") }
        return out
    }
}

/// The files and connections the app has open. iOS allows 256 unless asked for
/// more, and past that no song, download or request can be begun.
enum OpenFiles {
    static func allowMore() {
        var limit = rlimit()
        guard getrlimit(RLIMIT_NOFILE, &limit) == 0 else { return }
        let wanted = min(limit.rlim_max, 4096)
        guard limit.rlim_cur < wanted else { return }
        limit.rlim_cur = wanted
        setrlimit(RLIMIT_NOFILE, &limit)
    }

    static func count() -> (open: Int, limit: Int) {
        var limit = rlimit()
        guard getrlimit(RLIMIT_NOFILE, &limit) == 0 else { return (0, 0) }
        let most = Int32(min(limit.rlim_cur, 4096))
        return ((0..<most).reduce(0) { $0 + (fcntl($1, F_GETFD) != -1 ? 1 : 0) }, Int(most))
    }

    /// Songs half arrived when the app was last closed lie in the temporary
    /// folder until iOS runs short of room.
    static func clearLeftovers(before launch: Date) {
        let files = FileManager.default
        let folder = files.temporaryDirectory
        try? files.createDirectory(at: folder, withIntermediateDirectories: true)
        let ours = ["bitchord-", "cast-", "mix-preview-", "recap-music-", "BitChordVideoAlignment-"]
        for file in (try? files.contentsOfDirectory(at: folder, includingPropertiesForKeys: [.contentModificationDateKey])) ?? []
        where ours.contains(where: file.lastPathComponent.hasPrefix) {
            let changed = (try? file.resourceValues(forKeys: [.contentModificationDateKey]))?.contentModificationDate
            if let changed, changed < launch { try? files.removeItem(at: file) }
        }
    }
}
