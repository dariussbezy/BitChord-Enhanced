import BitChordShared
import CryptoKit
import Foundation
import Observation

/// The lyrics that were written from a song, corrected ones included. A file a
/// song: they took a listen to make, and nobody else has them.
@MainActor
@Observable
final class WrittenLyrics {
    static let shared = WrittenLyrics()
    /// What the player says of where such a lyric is from.
    static let label = "BitChord"

    struct Line: Codable, Hashable, Identifiable, Sendable {
        var id = UUID()
        var startMs: Int64
        var endMs: Int64
        var text: String

        private enum CodingKeys: String, CodingKey { case startMs = "s", endMs = "e", text = "t" }
    }

    struct Song: Codable, Identifiable, Sendable {
        var id: String, title: String, artist: String, art: String?
        var lines: [Line]
        var date: Date
    }

    /// Raised with every change, for the views that list them.
    private(set) var changes = 0
    @ObservationIgnored private var held: Song?

    func song(_ id: String) -> Song? {
        _ = changes
        if held?.id == id { return held }
        guard let data = try? Data(contentsOf: Self.file(id)), let song = try? JSONDecoder().decode(Song.self, from: data) else { return nil }
        held = song
        return song
    }

    func keep(_ song: Song) {
        held = song
        try? FileManager.default.createDirectory(at: Self.folder, withIntermediateDirectories: true)
        try? JSONEncoder().encode(song).write(to: Self.file(song.id), options: .atomic)
        changes += 1
    }

    func remove(_ id: String) {
        held = nil
        try? FileManager.default.removeItem(at: Self.file(id))
        changes += 1
    }

    func all() -> [Song] {
        _ = changes
        let files = (try? FileManager.default.contentsOfDirectory(at: Self.folder, includingPropertiesForKeys: nil)) ?? []
        return files.compactMap { try? JSONDecoder().decode(Song.self, from: Data(contentsOf: $0)) }.sorted { $0.date > $1.date }
    }

    func lines(for id: String) -> [LyricLineDto]? { song(id).map { Self.lyric($0.lines) } }

    /// Whether the lyric of `id` has breaks, second voices or words that
    /// `lines`, kept from an earlier time, do not.
    func isNewer(_ id: String, than lines: [LyricLineDto]) -> Bool {
        WrittenLyricBreaks.shared.outdated(kept: lines, fresh: self.lines(for: id) ?? lines)
    }

    /// With the breaks nobody sings in, which are three dots like in any other
    /// lyric, and second voices under the lines they answer.
    static func lyric(_ lines: [Line]) -> [LyricLineDto] {
        let sung = lines.filter { !$0.text.trimmingCharacters(in: .whitespaces).isEmpty }.sorted { $0.startMs < $1.startMs }
        return WrittenLyricBreaks.shared.marked(lines: sung.map {
            LyricLineDto(
                timeMs: max(1, $0.startMs), text: $0.text, words: [], sungUntilMs: KotlinLong(value: $0.endMs),
                background: nil, alignment: .start
            )
        })
    }

    private static let folder: URL = {
        let root = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        return root.appendingPathComponent("BitChord/WrittenLyrics", isDirectory: true)
    }()

    private static func file(_ id: String) -> URL {
        let name = SHA256.hash(data: Data(id.utf8)).prefix(16).map { String(format: "%02x", $0) }.joined()
        return folder.appendingPathComponent(name + ".json")
    }
}

/// Has what is sung in a song written down, where no source has a lyric for it,
/// by a service in the cloud the listener has a key for.
///
/// Only when it is asked to, by the button where the lyrics would be or by the
/// switch in Settings: the song is sent there, and it is the listener's bill.
@MainActor
@Observable
final class LyricWriting {
    static let shared = LyricWriting()
    static let automaticKey = "write_missing_lyrics"
    static let writerKey = "lyric_writer_by"
    static let readerKey = "lyric_writer_checked_by"

    /// Those that listen, and have a key.
    static var writers: [AiKind] { AiKind.everyone.filter { $0.hears && AiKeys.shared.has($0) } }
    /// The one that was chosen, or else the first there is.
    static var writer: AiKind? {
        let all = writers
        return AiKind(id: UserDefaults.standard.string(forKey: writerKey) ?? "").flatMap { all.contains($0) ? $0 : nil } ?? all.first
    }

    static var readers: [AiKind] { [.gemini, .claude, .openAi, .groq].filter { AiKeys.shared.has($0) } }
    /// Who reads over what a service heard. Nobody, if the listener wants it so.
    static var reader: AiKind? {
        let chosen = UserDefaults.standard.string(forKey: readerKey) ?? ""
        if chosen == "nobody" { return nil }
        return AiKind(id: chosen).flatMap { AiKeys.shared.has($0) ? $0 : nil } ?? readers.first
    }

    /// Whether there is anything to write with.
    static var ready: Bool { writer != nil }

    enum State: Equatable { case idle, writing(Double), nothingSung, failed(String) }

    /// The song at hand, and how it goes with it.
    private(set) var songID: String?
    private(set) var state = State.idle
    @ObservationIgnored private var writer: SongWriter?
    @ObservationIgnored private var task: Task<Void, Never>?
    /// The song has been heard, and somebody reads it over.
    private(set) var reading = false
    @ObservationIgnored private var unasked = false
    /// A key that is not taken, or a limit, is the same for every song after.
    @ObservationIgnored private var halted = false

    func state(for id: String?) -> State { id != nil && id == songID ? state : .idle }

    /// The search for `entry`'s lyric came back with none.
    func nothingFound(for entry: QueueEntry, controller: PlaybackController) {
        guard UserDefaults.standard.bool(forKey: Self.automaticKey), Self.ready, state(for: entry.id) == .idle, !halted
        else { return }
        write(entry, controller: controller, unasked: true)
    }

    func write(_ entry: QueueEntry, controller: PlaybackController, unasked: Bool = false) {
        guard let source = controller.loadedSourcePath, !source.isEmpty, let kind = Self.writer,
              let hears = AiKeys.shared.service(kind) else { return }
        let reads = Self.reader.flatMap { AiKeys.shared.service($0) }
        stop()
        let seconds = controller.duration > 0 ? controller.duration : entry.durationSeconds
        guard seconds > 5 else { return }
        let headers = controller.loadedSourceHeaders
        let writer = SongWriter()
        self.writer = writer
        self.unasked = unasked
        songID = entry.id
        state = .writing(0)
        reading = false
        PlaybackDebugLog.shared.record("lyrics: writing them down, \(kind.id)", about: entry.id)
        task = Task { [weak self, weak controller] in
            // All of the song first, where it still arrives.
            for _ in 0..<120 where !PlaybackController.fileSettled(source) {
                try? await Task.sleep(for: .seconds(1))
                if Task.isCancelled { return }
            }
            // The lines come in as they are heard.
            var shown = 0
            let watch = Task { @MainActor in
                while !Task.isCancelled {
                    try? await Task.sleep(for: .milliseconds(700))
                    guard !Task.isCancelled, let self, self.writer === writer else { return }
                    self.state = .writing(writer.progress())
                    if self.reading != writer.reading() { self.reading = writer.reading() }
                    let lines = writer.soFar()
                    guard lines.count != shown, let controller, controller.current?.id == entry.id, shown > 0 || controller.lyrics.isEmpty else { continue }
                    shown = lines.count
                    controller.showWriting(WrittenLyrics.lyric(lines.map(Self.line)))
                }
            }
            let title = entry.title, artist = entry.artist
            let result = await AiKeys.offTheMainThread {
                Result {
                    try writer.write(
                        hears: hears, reads: reads, title: title, artist: artist, source: source, headers: headers, seconds: seconds
                    )
                }
            }
            watch.cancel()
            MemoryRelief.soon()
            guard let self, self.writer === writer, !Task.isCancelled else { return }
            self.writer = nil
            switch result {
            case .success(let lines) where lines.isEmpty:
                self.state = .nothingSung
            case .success(let lines):
                self.state = .idle
                WrittenLyrics.shared.keep(.init(
                    id: entry.id, title: entry.title, artist: entry.artist, art: entry.thumbnailUrl, lines: lines.map(Self.line), date: Date()
                ))
                controller?.writtenLyricsChanged(for: entry)
            case .failure(let error):
                let error = error as? AiError ?? .Failed(why: error.localizedDescription)
                self.state = .failed(error.said(by: kind))
                if unasked, error.lasts { self.halted = true }
                PlaybackDebugLog.shared.record("lyrics: not written, \(error.said(by: kind))", about: entry.id)
            }
        }
    }

    func keysChanged() { halted = false }

    /// Another song plays. What was asked for is finished all the same.
    func songChanged(to id: String?) {
        if unasked, songID != id { stop() }
    }

    func stop() {
        writer?.stop()
        writer = nil
        task?.cancel()
        task = nil
        if case .writing = state { state = .idle }
    }

    nonisolated private static func line(_ line: WrittenLineRec) -> WrittenLyrics.Line {
        .init(startMs: line.startMs, endMs: line.endMs, text: line.text)
    }
}

extension PlaybackController {
    /// What has been written so far, without looking for its words yet.
    func showWriting(_ lines: [LyricLineDto]) {
        guard lyrics.isEmpty || lyricsSourceLabel == WrittenLyrics.label else { return }
        lyricsSourceLabel = WrittenLyrics.label
        lyrics = LyricFitter.filled(lines)
    }

    /// A lyric was written, corrected or thrown away.
    func writtenLyricsChanged(for entry: QueueEntry) {
        LyricsAlignmentCache.forget(entry.id, settings: Self.lyricsSettings(for: entry.id))
        guard current?.id == entry.id, lyrics.isEmpty || lyricsSourceLabel == WrittenLyrics.label else { return }
        lyricsRequestGeneration &+= 1
        applyLyrics(
            WrittenLyrics.shared.lines(for: entry.id) ?? [], label: WrittenLyrics.label, entry: entry, generation: lyricsRequestGeneration
        )
    }
}
