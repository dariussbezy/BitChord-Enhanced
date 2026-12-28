import Foundation
import Observation

/// The songs the listener liked, kept on this device, so that liking one needs
/// no account. Signed in, YouTube Music is told as well.
@MainActor
@Observable
final class LikedSongs {
    static let shared = LikedSongs()

    /// The latest first.
    private(set) var songs: [QueueEntry] = []
    @ObservationIgnored private var keys: Set<String> = []

    private init() {
        guard let data = try? Data(contentsOf: Self.file),
              let kept = try? JSONDecoder().decode([QueueEntry].self, from: data) else { return }
        songs = kept
        keys = Set(kept.map(Self.key))
    }

    /// The same song from a list, the queue and the cache is one song.
    static func key(_ entry: QueueEntry) -> String { entry.videoId ?? entry.id }

    func holds(_ entry: QueueEntry) -> Bool {
        _ = songs.count
        return keys.contains(Self.key(entry))
    }

    func set(_ entry: QueueEntry, liked: Bool) {
        let key = Self.key(entry)
        guard keys.contains(key) != liked else { return }
        if liked {
            var kept = entry
            kept.fromAutoplay = false
            kept.contextOrder = nil
            kept.setVideoId = nil
            kept.feedbackToken = nil
            // A cover with an address is fetched again; one from a file is not.
            if kept.thumbnailUrl != nil { kept.artworkData = nil }
            keys.insert(key)
            songs.insert(kept, at: 0)
        } else {
            keys.remove(key)
            songs.removeAll { Self.key($0) == key }
        }
        save()
    }

    private func save() {
        let songs = songs
        Self.writer.async {
            guard let data = try? JSONEncoder().encode(songs) else { return }
            try? FileManager.default.createDirectory(at: Self.file.deletingLastPathComponent(), withIntermediateDirectories: true)
            try? data.write(to: Self.file, options: .atomic)
        }
    }

    /// One after the other, so that an older list is never written last.
    nonisolated private static let writer = DispatchQueue(label: "app.bitchord.liked-songs", qos: .utility)

    nonisolated private static var file: URL {
        let root = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        return root.appendingPathComponent("BitChord/LikedSongs.json")
    }
}
