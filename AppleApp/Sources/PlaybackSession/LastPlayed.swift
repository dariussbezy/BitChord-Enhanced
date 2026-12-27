import Foundation

/// Queue snapshot so a cold start opens on the track that was current —
/// upstream `LastPlayed`. Restored idle: no stream resolve until Play.
enum LastPlayed {
    struct Snapshot {
        var tracks: [QueueEntry]
        var index: Int
        var position: Double
        var repeatMode: PlaybackController.RepeatMode
        var shuffleEnabled: Bool
        var volume: Double
        var contextID: String?
        var contextTitle: String?
        var contextEntries: [QueueEntry]
        var orderedContextEntries: [QueueEntry]
        var contextContinuation: String?
        var contextCursor: Int
        var contextBaseIndex: Int
    }

    private static let key = "bitchord_last_played"
    private static let backupKey = "bitchord_last_played_previous"
    private static let positionKey = "bitchord_last_played_position"
    private static let keepBehind = 10
    private static let maxTracks = 60

    static func save(
        tracks: [QueueEntry],
        index: Int,
        position: Double,
        repeatMode: PlaybackController.RepeatMode,
        shuffleEnabled: Bool,
        volume: Double,
        contextID: String? = nil,
        contextTitle: String? = nil,
        contextEntries: [QueueEntry] = [],
        orderedContextEntries: [QueueEntry] = [],
        contextContinuation: String? = nil,
        contextCursor: Int = 0,
        contextBaseIndex: Int = 0,
        defaults: UserDefaults = .standard
    ) {
        guard !tracks.isEmpty, tracks.indices.contains(index) else { return }
        let start = max(0, min(index - keepBehind, max(0, tracks.count - maxTracks)))
        let end = min(tracks.count, start + maxTracks)
        let window = Array(tracks[start..<end])
        let safeSeconds = position.isFinite ? min(max(0, position), Double(Int64.max / 4) / 1000) : 0
        let droppedContextRows = tracks.prefix(start).filter { $0.contextOrder != nil }.count
        let make = { @Sendable in
            Stored(
                tracks: window.map(StoredTrack.init),
                index: (index - start).clamped(to: 0...max(0, window.count - 1)),
                positionMs: Int64(safeSeconds * 1000),
                repeatMode: repeatMode.rawValue,
                shuffle: shuffleEnabled,
                volume: boundedVolume(volume),
                contextID: contextID,
                contextTitle: contextTitle,
                contextEntries: contextEntries.map(StoredTrack.init),
                orderedContextEntries: orderedContextEntries.map(StoredTrack.init),
                contextContinuation: contextContinuation,
                contextCursor: contextCursor,
                contextBaseIndex: max(0, contextBaseIndex) + droppedContextRows
            )
        }
        guard defaults === UserDefaults.standard else { return write(make(), to: defaults) }
        writer.want(make)
    }

    /// Puts what is still waiting on disk. For the moment the app goes away.
    static func flush() { writer.flush() }

    /// Writes the queue away from the main thread, and once for the handful of
    /// times a change of song asks for it. With a playlist of thousands behind
    /// the queue each of those wrote all of it out twice, and read the last one
    /// back, while the screen waited.
    private final class Writer: @unchecked Sendable {
        private let queue = DispatchQueue(label: "bitchord.last-played", qos: .utility)
        // Touched on `queue` only.
        private var wanted: (@Sendable () -> Stored)?
        private var waiting = false

        func want(_ make: @escaping @Sendable () -> Stored) {
            queue.async { [self] in
                wanted = make
                guard !waiting else { return }
                waiting = true
                queue.asyncAfter(deadline: .now() + 0.8) { [self] in
                    waiting = false
                    write()
                }
            }
        }

        func flush() { queue.sync { write() } }

        private func write() {
            guard let make = wanted else { return }
            wanted = nil
            LastPlayed.write(make(), to: .standard)
        }
    }
    private static let writer = Writer()

    /// The queue the app was opened with stays as the one to fall back on.
    nonisolated(unsafe) private static var backedUp = false

    /// A file of its own. Among the settings, the lists of a long playlist were
    /// megabytes that went to disk again with every setting changed, the place
    /// in the song every few seconds among them, and past four megabytes iOS
    /// does not keep them at all.
    private static let folder = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        .appendingPathComponent("BitChord", isDirectory: true)
    private static let file = folder.appendingPathComponent("LastPlayed.json")
    private static let previousFile = folder.appendingPathComponent("LastPlayed.previous.json")

    private static func write(_ stored: Stored, to defaults: UserDefaults) {
        guard let data = try? JSONEncoder().encode(stored) else { return }
        guard defaults === UserDefaults.standard else {
            if let previous = defaults.data(forKey: key), decoded(previous) != nil { defaults.set(previous, forKey: backupKey) }
            defaults.set(data, forKey: key)
            defaults.removeObject(forKey: positionKey)
            return
        }
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        if !backedUp, let previous = try? Data(contentsOf: file), decoded(previous) != nil {
            try? previous.write(to: previousFile, options: .atomic)
        }
        backedUp = true
        do { try data.write(to: file, options: .atomic) } catch { return }
        defaults.removeObject(forKey: positionKey)
        // Where it was kept before.
        for old in [key, backupKey] where defaults.object(forKey: old) != nil { defaults.removeObject(forKey: old) }
    }

    /// What is on disk, for the self-checks that put the listener's queue back.
    static var kept: Data? {
        get {
            flush()
            return (try? Data(contentsOf: file)) ?? UserDefaults.standard.data(forKey: key)
        }
        set {
            flush()
            if let newValue { try? newValue.write(to: file, options: .atomic) } else { try? FileManager.default.removeItem(at: file) }
        }
    }

    private static func decoded(_ data: Data) -> Stored? {
        guard let stored = try? JSONDecoder().decode(Stored.self, from: data), !stored.tracks.isEmpty else { return nil }
        return stored
    }

    /// Where the playing song has got to since the last full save. Kept apart,
    /// so the whole queue is not written again every few seconds.
    static func savePosition(_ position: Double, of id: String, defaults: UserDefaults = .standard) {
        guard position.isFinite, position >= 0 else { return }
        defaults.set(["id": id, "seconds": position] as [String: Any], forKey: positionKey)
    }

    static func load(defaults: UserDefaults = .standard) -> Snapshot? {
        flush()
        let files = defaults === UserDefaults.standard ? [file, previousFile] : []
        let stored = files.lazy.compactMap { try? Data(contentsOf: $0) }.compactMap(decoded).first
            ?? [key, backupKey].lazy.compactMap { defaults.data(forKey: $0) }.compactMap(decoded).first
        guard let stored else { return nil }
        let tracks = stored.tracks.map(\.entry)
        let index = stored.index.clamped(to: 0...max(0, tracks.count - 1))
        var position = Double(max(0, stored.positionMs)) / 1000
        if let later = defaults.dictionary(forKey: positionKey), later["id"] as? String == tracks[index].id,
           let seconds = later["seconds"] as? Double {
            position = seconds
        }
        return Snapshot(
            tracks: tracks,
            index: index,
            position: position,
            repeatMode: PlaybackController.RepeatMode(rawValue: stored.repeatMode) ?? .off,
            shuffleEnabled: stored.shuffle,
            volume: boundedVolume(stored.volume),
            contextID: stored.contextID,
            contextTitle: stored.contextTitle,
            contextEntries: stored.contextEntries?.map(\.entry) ?? [],
            orderedContextEntries: stored.orderedContextEntries?.map(\.entry) ?? [],
            contextContinuation: stored.contextContinuation,
            contextCursor: stored.contextCursor ?? 0,
            contextBaseIndex: stored.contextBaseIndex ?? 0
        )
    }

    private static func boundedVolume(_ value: Double) -> Double {
        value.isFinite ? min(max(value, 0), 1) : 0.9
    }

    private struct Stored: Codable {
        var tracks: [StoredTrack]
        var index: Int
        var positionMs: Int64
        var repeatMode: Int
        var shuffle: Bool
        var volume: Double
        var contextID: String?
        var contextTitle: String?
        var contextEntries: [StoredTrack]?
        var orderedContextEntries: [StoredTrack]?
        var contextContinuation: String?
        var contextCursor: Int?
        var contextBaseIndex: Int?
    }

    private struct StoredTrack: Codable {
        var id: String
        var title: String
        var artist: String
        var source: String
        var thumbnailUrl: String?
        var durationText: String?
        var albumName: String?
        var isLocal: Bool
        var fromAutoplay: Bool
        var artistId: String?
        var albumId: String?
        var setVideoId: String?
        var contextOrder: Int?
        var isVideo: Bool?
        var isExplicit: Bool?

        init(_ entry: QueueEntry) {
            id = entry.id
            title = entry.title
            artist = entry.artist
            source = entry.source
            thumbnailUrl = entry.thumbnailUrl
            durationText = entry.durationText
            albumName = entry.albumName
            isLocal = entry.isLocal
            fromAutoplay = entry.fromAutoplay
            artistId = entry.artistId
            albumId = entry.albumId
            setVideoId = entry.setVideoId
            contextOrder = entry.contextOrder
            isVideo = entry.isVideo
            isExplicit = entry.isExplicit
        }

        var entry: QueueEntry {
            QueueEntry(
                id: id, title: title, artist: artist, source: source,
                thumbnailUrl: thumbnailUrl, durationText: durationText,
                albumName: albumName, artworkData: nil, isLocal: isLocal,
                fromAutoplay: fromAutoplay, artistId: artistId, albumId: albumId,
                setVideoId: setVideoId, contextOrder: contextOrder, isExplicit: isExplicit, isVideo: isVideo ?? false
            )
        }
    }
}

private extension Int {
    func clamped(to range: ClosedRange<Int>) -> Int { Swift.min(Swift.max(self, range.lowerBound), range.upperBound) }
}
