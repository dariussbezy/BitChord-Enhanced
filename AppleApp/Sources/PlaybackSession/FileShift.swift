import Foundation

/// How much sooner or later a better copy begins than the song it stands in for,
/// kept beside the file. The engine reads it whenever it opens one: song time `t`
/// is the file's `t + seconds`, so the lyrics, the mix and the playhead go on by
/// the song's own time.
enum FileShift {
    /// A copy may bring this much of its own before the song begins,
    static let mostBefore = 15.0
    /// and lack this little of its beginning, which is silence then.
    static let mostMissing = 1.5
    /// Below this nobody can tell, and the engine lines the two up by itself.
    static let least = 0.03

    private static func url(_ path: String) -> URL { URL(fileURLWithPath: path + ".shift") }

    static func of(_ path: String) -> Double {
        (try? String(contentsOf: url(path), encoding: .utf8))
            .flatMap { Double($0.trimmingCharacters(in: .whitespacesAndNewlines)) } ?? 0
    }

    /// `offset` as measured on the file the way it is read now. False when it is
    /// more than another beginning.
    static func add(_ offset: Double, to path: String) -> Bool {
        guard abs(offset) >= least else { return true }
        let whole = of(path) + offset
        guard whole <= mostBefore, whole >= -mostMissing else { return false }
        return (try? String(format: "%.4f", locale: Locale(identifier: "en_US_POSIX"), whole)
            .write(to: url(path), atomically: true, encoding: .utf8)) != nil
    }

    /// The same bytes under another name keep it.
    static func carry(from path: String, to other: String) {
        guard path != other else { return }
        let files = FileManager.default
        try? files.removeItem(at: url(other))
        if files.fileExists(atPath: path + ".shift") { try? files.copyItem(at: url(path), to: url(other)) }
    }

    static func remove(_ path: String) { try? FileManager.default.removeItem(at: url(path)) }
}
