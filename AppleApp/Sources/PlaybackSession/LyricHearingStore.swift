import CryptoKit
import Foundation

/// What the word timing model heard of the songs played lately, kept between
/// launches.
///
/// A song used to be worth keeping only once it was heard to its end, which a
/// warm phone seldom gets to, so nearly every one was listened to again each time
/// it played. Its parts are kept as they come now, a small file for each half
/// minute, until the song's words are done.
enum LyricHearingStore {
    private static let version: UInt32 = 1
    /// About half a megabyte each.
    private static let keptSongs = 120
    private static let queue = DispatchQueue(label: "app.bitchord.lyric-hearing", qos: .utility)

    private static var root: URL {
        let caches = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        return caches.appendingPathComponent("BitChord/LyricHeard", isDirectory: true)
    }

    private static func folder(_ song: String) -> URL {
        let name = SHA256.hash(data: Data(song.utf8)).hex
        return root.appendingPathComponent(name, isDirectory: true)
    }

    private static func prefix(_ seconds: Int, _ ear: LyricListener.Ear) -> String { "\(seconds)-\(ear.rate)-" }

    /// Every part known of a song, by the letters they were kept for.
    static func read(song: String, seconds: Int, ear: LyricListener.Ear) -> [(columns: [[Int]], parts: [Int: Data])] {
        let folder = folder(song), prefix = prefix(seconds, ear)
        guard let names = try? FileManager.default.contentsOfDirectory(atPath: folder.path) else { return [] }
        var found: [[[Int]]: [Int: Data]] = [:]
        for name in names where name.hasPrefix(prefix) {
            guard let window = Int(name.dropFirst(prefix.count).prefix { $0.isNumber }),
                  let data = try? Data(contentsOf: folder.appendingPathComponent(name)),
                  let (columns, part) = LyricHearingFile.unpack(data, version: version) else { continue }
            found[columns, default: [:]][window] = part
        }
        guard !found.isEmpty else { return [] }
        // The songs played last are the ones to keep.
        try? FileManager.default.setAttributes([.modificationDate: Date()], ofItemAtPath: folder.path)
        return found.map { ($0.key, $0.value) }
    }

    static func write(_ part: Data, window: Int, columns: [[Int]], song: String, seconds: Int, ear: LyricListener.Ear) {
        queue.async {
            let folder = folder(song)
            let new = !FileManager.default.fileExists(atPath: folder.path)
            try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            // One for each set of letters: another lyric can have other ones.
            let letters = columns.reduce(into: UInt32(5381)) { sum, same in
                for one in same { sum = sum &* 33 &+ UInt32(truncatingIfNeeded: one) }
            }
            let file = folder.appendingPathComponent(prefix(seconds, ear) + "\(window)-\(letters).bin")
            try? LyricHearingFile.pack(part, columns: columns, version: version)?.write(to: file, options: .atomic)
            if new { prune() }
        }
    }

    static func remove(song: String) {
        queue.async { try? FileManager.default.removeItem(at: folder(song)) }
    }

    static func removeAll() {
        queue.async { try? FileManager.default.removeItem(at: root) }
    }

    private static func prune() {
        guard let songs = try? FileManager.default.contentsOfDirectory(
            at: root, includingPropertiesForKeys: [.contentModificationDateKey]
        ), songs.count > keptSongs else { return }
        let dated = songs.map { ($0, (try? $0.resourceValues(forKeys: [.contentModificationDateKey]))?.contentModificationDate ?? .distantPast) }
        for (old, _) in dated.sorted(by: { $0.1 < $1.1 }).prefix(songs.count - keptSongs) {
            try? FileManager.default.removeItem(at: old)
        }
    }
}

/// How a part is written down: for every frame the likeliest letter's score, and
/// how far below it each of the others is, in eighths. Finer than that changed
/// nothing about where words fell.
enum LyricHearingFile {
    private static let steps: Float = 8

    static func pack(_ part: Data, columns: [[Int]], version: UInt32) -> Data? {
        let width = columns.count
        guard width > 0, part.count % (width * 4) == 0 else { return nil }
        let rows = part.count / (width * 4)
        var out = Data(capacity: 16 + rows * (width + 4))
        func put(_ value: UInt32) { withUnsafeBytes(of: value.littleEndian) { out.append(contentsOf: $0) } }
        put(version)
        put(UInt32(width))
        put(UInt32(rows))
        for same in columns {
            put(UInt32(same.count))
            for one in same { put(UInt32(truncatingIfNeeded: one)) }
        }
        part.withUnsafeBytes { raw in
            for row in 0..<rows {
                func value(_ column: Int) -> Float {
                    raw.loadUnaligned(fromByteOffset: (row * width + column) * 4, as: Float.self)
                }
                var top = -Float.infinity
                for column in 0..<width { top = max(top, value(column)) }
                if !top.isFinite { top = 0 }
                put(top.bitPattern)
                for column in 0..<width {
                    let below = ((top - value(column)) * steps).rounded()
                    out.append(below.isFinite ? UInt8(min(255, max(0, below))) : 255)
                }
            }
        }
        return out
    }

    static func unpack(_ data: Data, version: UInt32) -> (columns: [[Int]], part: Data)? {
        data.withUnsafeBytes { raw -> ([[Int]], Data)? in
            var at = 0
            func take() -> UInt32? {
                guard at + 4 <= raw.count else { return nil }
                defer { at += 4 }
                return UInt32(littleEndian: raw.loadUnaligned(fromByteOffset: at, as: UInt32.self))
            }
            guard take() == version, let width = take().map(Int.init), let rows = take().map(Int.init),
                  width > 0, width < 4_000, rows < 100_000 else { return nil }
            var columns: [[Int]] = []
            columns.reserveCapacity(width)
            for _ in 0..<width {
                guard let count = take().map(Int.init), count < 4_000 else { return nil }
                var same: [Int] = []
                for _ in 0..<count {
                    guard let one = take() else { return nil }
                    same.append(Int(one))
                }
                columns.append(same)
            }
            guard raw.count == at + rows * (width + 4) else { return nil }
            var out = [Float](repeating: 0, count: rows * width)
            for row in 0..<rows {
                guard let bits = take() else { return nil }
                let top = Float(bitPattern: bits)
                for column in 0..<width { out[row * width + column] = top - Float(raw[at + column]) / steps }
                at += width
            }
            return (columns, out.withUnsafeBufferPointer { Data(buffer: $0) })
        }
    }
}
