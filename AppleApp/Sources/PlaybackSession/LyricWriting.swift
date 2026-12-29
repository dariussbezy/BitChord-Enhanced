import BitChordShared
import CryptoKit
import Foundation
import Observation

/// The lyrics written on this device, corrected ones included. A file a song:
/// they took a listen to make, and nobody else has them.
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

    static func lyric(_ lines: [Line]) -> [LyricLineDto] {
        lines.filter { !$0.text.trimmingCharacters(in: .whitespaces).isEmpty }.map {
            LyricLineDto(
                timeMs: max(1, $0.startMs), text: $0.text, words: [], sungUntilMs: KotlinLong(value: $0.endMs),
                background: nil, alignment: .start
            )
        }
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

/// Writes down what is sung in a song that no source has a lyric for.
///
/// Only when it is asked to, by the button where the lyrics would be or by the
/// switch in Settings: it is most of a minute of work for the processor.
@MainActor
@Observable
final class LyricWriting {
    static let shared = LyricWriting()
    static let automaticKey = "write_missing_lyrics"
    nonisolated static let sizeKey = "lyric_writer_size"

    enum Size: String, CaseIterable, Identifiable {
        case small, large
        var id: String { rawValue }
        var title: String {
            switch self {
            case .small: String(localized: "Smaller")
            case .large: String(localized: "More Accurate")
            }
        }
        var models: [AutomixModelStore.ModelID] {
            switch self {
            case .small: [.writerEarSmall, .writerHandSmall]
            case .large: [.writerEar, .writerHand]
            }
        }
        /// The large one wants a gigabyte to work in.
        static var usual: Size { ProcessInfo.processInfo.physicalMemory > 7_000_000_000 ? .large : .small }
        static var chosen: Size { Size(rawValue: UserDefaults.standard.string(forKey: sizeKey) ?? "") ?? usual }
        /// Whether its halves are on the phone. The store answers on the main actor only.
        @MainActor var ready: Bool { models.allSatisfy { AutomixModelStore.shared.status(of: $0).isInstalled } }
    }

    enum State: Equatable { case idle, writing(Double), nothingSung, failed(String) }

    /// The song at hand, and how it goes with it.
    private(set) var songID: String?
    private(set) var state = State.idle
    @ObservationIgnored private var writer: SongWriter?
    @ObservationIgnored private var task: Task<Void, Never>?
    @ObservationIgnored private var unasked = false

    func state(for id: String?) -> State { id != nil && id == songID ? state : .idle }

    /// The search for `entry`'s lyric came back with none.
    func nothingFound(for entry: QueueEntry, controller: PlaybackController) {
        guard UserDefaults.standard.bool(forKey: Self.automaticKey), Size.chosen.ready, state(for: entry.id) == .idle,
              !ThermalRelief.shared.hot else { return }
        write(entry, controller: controller, unasked: true)
    }

    func write(_ entry: QueueEntry, controller: PlaybackController, unasked: Bool = false) {
        let size = Size.chosen
        guard size.ready, let source = controller.loadedSourcePath, !source.isEmpty,
              let ear = AutomixModelStore.shared.installedPath(size.models[0]),
              let hand = AutomixModelStore.shared.installedPath(size.models[1]) else { return }
        stop()
        let seconds = controller.duration > 0 ? controller.duration : entry.durationSeconds
        guard seconds > 5 else { return }
        let headers = controller.loadedSourceHeaders
        let from = controller.position
        let languages = MusicLanguages.chosen + ["en"]
        let writer = SongWriter()
        self.writer = writer
        self.unasked = unasked
        songID = entry.id
        state = .writing(0)
        PlaybackDebugLog.shared.record("lyrics: writing them down, \(size.rawValue)", about: entry.id)
        task = Task { [weak self, weak controller] in
            // All of the song first, where it still arrives.
            for _ in 0..<120 where !PlaybackController.fileSettled(source) {
                try? await Task.sleep(for: .seconds(1))
                if Task.isCancelled { return }
            }
            let work = Task.detached(priority: .utility) { () -> Result<[WrittenLineRec], Error> in
                Result {
                    try writer.write(
                        encoder: ear, decoder: hand, source: source, headers: headers, seconds: seconds, from: from,
                        languages: languages
                    )
                }
            }
            // The lines come in as they are heard.
            var shown = 0
            let watch = Task { @MainActor in
                while !Task.isCancelled {
                    try? await Task.sleep(for: .milliseconds(700))
                    guard !Task.isCancelled, let self, self.writer === writer else { return }
                    self.state = .writing(writer.progress())
                    let lines = writer.soFar()
                    guard lines.count != shown, let controller, controller.current?.id == entry.id, shown > 0 || controller.lyrics.isEmpty else { continue }
                    shown = lines.count
                    controller.showWriting(WrittenLyrics.lyric(lines.map(Self.line)))
                }
            }
            let result = await work.value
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
                self.state = .failed(error.localizedDescription)
                PlaybackDebugLog.shared.record("lyrics: not written, \(error)", about: entry.id)
            }
        }
    }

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
