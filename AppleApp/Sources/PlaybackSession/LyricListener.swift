import CoreML
import Foundation
#if os(iOS)
import UIKit
#endif

/// Runs the lyric model over a song: how much each 20 ms sounds like each of
/// the lyric's letters.
///
/// The full mix goes in as it is. Fitting known words needs only the order of
/// the letters' likelihoods, and that survives a band well enough that
/// separating the voice first gained about a point of accuracy.
actor LyricListener {
    static let shared = LyricListener()

    /// What the model takes: 30 s at 16 kHz, and what the last frame looks past
    /// its end.
    private static let window = 480_080

    /// How a song is listened to: played to the model as it is, or a quarter
    /// faster. Singing is slow next to the speech the model knows, and a fifth
    /// less of it to hear is a fifth less work. Over the same songs the words
    /// fell as close either way; at half as fast again they no longer did.
    struct Ear: Sendable, Hashable {
        let speed: Double
        /// The seconds of the song one window is for.
        let step: Int
        /// Heard at both ends of a window and thrown away: the model hears the
        /// edges poorly.
        let context: Double

        static let quick = Ear(speed: 1.25, step: 32, context: 2.75)
        /// For a song whose words came out wrong the first time.
        static let close = Ear(speed: 1, step: 26, context: 2)

        /// Read at this and taken for 16 kHz, the song runs at `speed`.
        var rate: Int { Int((16_000 / speed).rounded()) }
        var framesPerSecond: Int { Int((50 / speed).rounded()) }
        var frameMs: Double { 20 * speed }
        var skipped: Int { Int((context * Double(framesPerSecond)).rounded()) }

        func window(at start: Double, of seconds: Int) -> Int {
            min((seconds + step - 1) / step - 1, max(0, Int(start) / step))
        }

        func frames(in window: Int, of seconds: Int) -> Int {
            min(step, seconds - window * step) * framesPerSecond
        }

        /// Where the audio for the seconds from `second` on begins.
        func opening(of second: Int) -> Double { Double(second) - context }
    }

    static let step = Ear.quick.step

    struct Hearing: Sendable {
        /// Little-endian `f32`, a row per frame.
        var values: Data
        var columns: Int
        var frameMs: Double
    }

    private var model: MLModel?
    private var loadedFrom: URL?
    private var alphabet: LyricAlphabet?
    /// The model on the Neural Engine, once iOS has made it ready, and whether
    /// its answers have been held against the processor's.
    private var engine: (model: MLModel, checked: Bool)?
    private var engineTask: Task<Void, Never>?
    /// How often the app had been opened when the engine was last known good.
    private var engineOpenings = 0
    private var checkTask: Task<Void, Never>?
    /// Found right since the app began.
    private var trusted = false
    private var releaseTask: Task<Void, Never>?
    private var opening: Opening?
    /// Where the model is asked. Left for a new one when it hangs there.
    private var lane = LyricListener.newLane()
    private var asking = false
    private var waiting: [(ahead: Bool, turn: CheckedContinuation<Void, Never>)] = []
    /// No piece of a song takes this long, on any phone.
    private static let longest = 60.0

    /// The window a song starts in, heard for every letter the model knows
    /// before there is a lyric to say which ones matter.
    private struct Opening {
        let id = UUID()
        let song: String
        let window: Int
        let frames: Int
        let heard: Task<MLMultiArray?, Never>
    }

    /// The letters the installed model knows, or nil when there is none.
    func letters() -> LyricAlphabet? {
        guard load() != nil else { return nil }
        scheduleRelease()
        return alphabet
    }

    /// Has the model in memory before the lyric that needs it arrives.
    func warm() {
        guard load() != nil else { return }
        scheduleRelease()
    }

    /// Hears where a song starts while its lyric is still being looked for, so
    /// the first lines' words are ready about when the lyric itself is.
    func open(_ song: String, durationSeconds: Double, from start: Double, decode: @escaping LyricsAudioAligner.Decode) async {
        let seconds = Int(durationSeconds.rounded(.up))
        guard seconds > 0 else { return }
        // On a hot phone only for a listener who is looking.
        if Self.hot, await !Self.playerShown() { return }
        await doubtEngine()
        guard load() != nil else { return }
        scheduleRelease()
        let ear = Ear.quick
        let window = ear.window(at: start, of: seconds)
        if let opening, opening.song == song, opening.window == window { return }
        // Heard when the song last played.
        recall(song, seconds: seconds, ear: ear)
        guard !heard.contains(where: { $0.song == song && $0.seconds == seconds && $0.ear == ear && $0.parts[window] != nil })
        else { return }
        opening?.heard.cancel()
        let made = Opening(
            song: song, window: window, frames: ear.frames(in: window, of: seconds),
            heard: Task {
                guard let audio = await self.audio(
                    from: ear.opening(of: window * ear.step), durationSeconds: durationSeconds, ear: ear, decode: decode
                ), !Task.isCancelled, await AppInFront.shared.now else { return nil }
                return await self.logits(audio)
            }
        )
        opening = made
        // Tens of megabytes: not kept for a song that turns out to have no lyric.
        Task {
            try? await Task.sleep(for: .seconds(30))
            if self.opening?.id == made.id { self.opening = nil }
        }
    }

    /// Hears the whole song, beginning where the listener is. Nil when it could
    /// not be read or the model gave no answer.
    ///
    /// The window the listener is in comes first, and still does when they have
    /// moved on by the time it is heard: a song that began while the app was
    /// away, or one skipped through. The windows further off are heard on the
    /// efficiency cores, which is still several times faster than they are sung.
    ///
    /// `soFar` is given what has been heard in one piece from there: at once,
    /// and again whenever the listener is about to run past what it had. A song
    /// still arriving over the network can take minutes to be heard to its end.
    /// Come to in the middle of a window, the half minute from there on is heard
    /// by itself first, or its words would run out within seconds.
    ///
    /// With `whole`, for a lyric that says nothing about when, the song has to be
    /// heard from its beginning up to the listener before any of it can be told,
    /// so it is, as fast as it goes.
    ///
    /// `silent` says of a stretch that the lyric has nothing near it: it is taken
    /// for an instrumental without being heard.
    func hear(
        _ columns: [[Int]],
        song: String? = nil,
        durationSeconds: Double,
        from start: Double = 0,
        whole: Bool = false,
        soon: Bool,
        ear: Ear = .quick,
        silent: @Sendable (Range<Int>) -> Bool = { _ in false },
        decode: @escaping LyricsAudioAligner.Decode,
        playhead: LyricsAudioAligner.Playhead? = nil,
        soFar: @Sendable (Hearing, _ seconds: Range<Int>) async -> Bool = { _, _ in true }
    ) async -> Hearing? {
        let seconds = Int(durationSeconds.rounded(.up))
        let step = ear.step
        let count = (seconds + step - 1) / step
        guard count > 0 else { return nil }
        if let song { recall(song, seconds: seconds, ear: ear) }
        var first = whole ? 0 : ear.window(at: start, of: seconds)
        // Begun a moment ago, before the lyric came: one window back still
        // covers the line being sung as the next begins.
        if ear == .quick, let opening, opening.song == song, opening.window == first - 1 { first -= 1 }
        var queue = Array(first..<count) + Array(0..<first)
        var parts = [Data?](repeating: nil, count: count)
        // The seconds of the song that `soFar` had words for, and the ones it
        // could make nothing of by themselves: those do not count, and more of
        // the song is heard at once. They used to pass for done, and the words
        // came with the next half minute.
        var given = 0..<0
        var refused = 0..<0
        var refusals = 0
        func give(_ heard: Hearing, _ seconds: Range<Int>) async {
            if await soFar(heard, seconds) {
                given = seconds
            } else {
                (refused, given) = (seconds, 0..<0)
                refusals += 1
            }
        }
        // Whether the listener has words where they are, or will by the time
        // they are there.
        func served(_ now: Double) -> Bool {
            whole ? now + 8 < Double(given.upperBound) : now + 2 >= Double(given.lowerBound) && now + 6 < Double(given.upperBound)
        }
        // The next window is read while this one is heard.
        var reading: (window: Int, task: Task<[Float]?, Never>)?
        defer { reading?.task.cancel() }
        // A window that could not be read or heard is tried again: one that
        // failed used to end the words for the rest of the song.
        var failures = 0
        while !queue.isEmpty {
            guard await Self.inFront() else { return nil }
            let now = await playhead?() ?? start
            let here = ear.window(at: now, of: seconds)
            // The window before, when it is heard already, costs nothing to keep.
            let kept = queue[0] == here - 1 && !needsAudio(queue[0], columns: columns, song: song, seconds: seconds, ear: ear)
            if !whole, here != queue[0], !kept, queue.contains(here) {
                let left = queue.sorted()
                queue = left.filter { $0 >= here } + left.filter { $0 < here }
                first = here
            }
            // Back where the song was heard before: what is known there is enough.
            if !whole, playhead != nil, !served(now), parts[here] != nil {
                var low = here, high = here
                while low > 0, parts[low - 1] != nil { low -= 1 }
                while high + 1 < count, parts[high + 1] != nil { high += 1 }
                let known = low * step..<min(seconds, (high + 1) * step)
                if known != given, known != refused {
                    first = low
                    let heard = parts[low...high].reduce(into: Data()) { $0.append($1 ?? Data()) }
                    await give(Hearing(values: heard, columns: columns.count, frameMs: ear.frameMs), known)
                    continue
                }
            }
            let opened = await AppInFront.shared.openings
            if !whole, playhead != nil, !served(now), Int(now) - here * step >= 6, failures == 0, !refused.contains(Int(now)),
               seconds - Int(now) > 8, !silent(max(0, Int(now) - 3)..<min(seconds, Int(now) - 3 + step)), needsAudio(here, columns: columns, song: song, seconds: seconds, ear: ear) {
                let from = Int(now) - 3
                let frames = min(step, seconds - from) * ear.framesPerSecond
                guard let audio = await self.audio(from: ear.opening(of: from), durationSeconds: durationSeconds, ear: ear, decode: decode),
                      let part = await listened(audio, columns: columns, frames: frames, ear: ear, soon: true, gently: false, ahead: false)
                else {
                    if Task.isCancelled { return nil }
                    // Been away meanwhile: from where the song is by now.
                    if await AppInFront.shared.openings == opened { failures += 1 }
                    continue
                }
                await give(Hearing(values: part, columns: columns.count, frameMs: ear.frameMs), from..<min(seconds, from + step))
                continue
            }
            // A warm phone stays one window ahead of the song and no more: the
            // work is spread over the time it plays, and what is skipped is
            // never heard at all.
            let left = Double(given.upperBound) - now
            if playhead != nil, Self.warm, queue[0] > here + 1 || queue[0] > here && left > 24 {
                try? await Task.sleep(for: .seconds(2))
                continue
            }
            // What the listener has gone past is for the next time the song
            // plays. It waits for a phone that is cool.
            if playhead != nil, !whole, Self.warm, queue[0] < here - 1 {
                try? await Task.sleep(for: .seconds(4))
                continue
            }
            let window = queue.removeFirst()
            let range = window * step..<min(seconds, (window + 1) * step)
            var current: Task<[Float]?, Never>?
            if let reading, reading.window == window { current = reading.task } else { reading?.task.cancel() }
            reading = nil
            if let next = queue.first, !silent(next * step..<min(seconds, (next + 1) * step)), needsAudio(next, columns: columns, song: song, seconds: seconds, ear: ear) {
                let before = current
                reading = (next, Task {
                    _ = await before?.value
                    return await self.audio(
                        from: ear.opening(of: next * step), durationSeconds: durationSeconds, ear: ear, decode: decode
                    )
                })
            }
            let made: Data?
            if silent(range) {
                current?.cancel()
                made = Self.silence(range.count * ear.framesPerSecond, columns: columns.count)
            } else {
                made = await part(
                    window, columns: columns, song: song, durationSeconds: durationSeconds, ear: ear, soon: soon,
                    // Not in the slow lane with the words about to run out. Once
                    // a part said too little, or on a warm phone, the words that
                    // go by the song's pace do for as long as this takes.
                    gently: playhead == nil || served(now) && left > 12 || refusals > 0 || Self.hot
                        || Self.warm && window != here,
                    ahead: playhead == nil, decode: decode, reading: current
                )
            }
            guard let part = made else {
                // Away while it was heard. What the listener has come back to
                // goes before what they had left.
                if !Task.isCancelled, await AppInFront.shared.openings != opened {
                    queue.insert(window, at: 0)
                    continue
                }
                failures += 1
                guard !Task.isCancelled, failures <= 6 else { return nil }
                PlaybackDebugLog.shared.record("lyrics: a part of the song was not heard, trying again")
                queue.insert(window, at: 0)
                try? await Task.sleep(for: .seconds(Double(failures) * 2))
                continue
            }
            failures = 0
            parts[window] = part
            guard window >= first, !queue.isEmpty, parts[first...window].allSatisfy({ $0 != nil }) else { continue }
            let reached = range.upperBound
            let position = await playhead?() ?? start
            // Not less than was given already, nor what ends before the listener.
            if reached > given.upperBound || !served(position), Double(reached) > position,
               given.isEmpty || position + Double(step) > Double(given.upperBound) {
                await give(
                    Hearing(values: parts[first...window].reduce(into: Data()) { $0.append($1 ?? Data()) },
                            columns: columns.count, frameMs: ear.frameMs),
                    first * step..<reached
                )
            }
        }
        return Hearing(
            values: parts.reduce(into: Data()) { $0.append($1 ?? Data()) }, columns: columns.count, frameMs: ear.frameMs
        )
    }

    /// Rows that say nobody sings: the first column is the model's own silence.
    private static func silence(_ frames: Int, columns: Int) -> Data {
        var out = [Float](repeating: -20, count: frames * columns)
        for frame in 0..<frames where columns > 0 { out[frame * columns] = 0 }
        return out.withUnsafeBufferPointer { Data(buffer: $0) }
    }

    /// Waits while iOS has the app in the background, where the song is not
    /// listened to, and while the player is closed: lit words are for whoever is
    /// looking, and a listener who only browses was paying for every song. The
    /// opening of each is heard all the same, and the half minute they come back
    /// in the middle of takes about a second. False when the work was given up
    /// meanwhile.
    private static func inFront() async -> Bool {
        while !Task.isCancelled {
            await AppInFront.shared.wait()
            if Task.isCancelled { break }
            if await playerShown() { break }
            try? await Task.sleep(for: .seconds(0.4))
        }
        return !Task.isCancelled
    }

    @MainActor
    private static func playerShown() -> Bool {
        #if os(iOS)
        AppServices.shared.appModel.nowPlayingPresented
        #else
        true
        #endif
    }

    private static var warm: Bool { ProcessInfo.processInfo.thermalState != .nominal }
    private static var hot: Bool {
        ProcessInfo.processInfo.thermalState.rawValue >= ProcessInfo.ThermalState.serious.rawValue
    }

    /// Hears one window and nothing else.
    func hear(
        _ columns: [[Int]], song: String?, window: Int, durationSeconds: Double, soon: Bool, gently: Bool = false,
        decode: @escaping LyricsAudioAligner.Decode
    ) async -> Hearing? {
        let ear = Ear.quick
        if let song { recall(song, seconds: Int(durationSeconds.rounded(.up)), ear: ear) }
        return await part(
            window, columns: columns, song: song, durationSeconds: durationSeconds, ear: ear, soon: soon, gently: gently, ahead: gently, decode: decode
        ).map { Hearing(values: $0, columns: columns.count, frameMs: ear.frameMs) }
    }

    /// What has been heard of a few songs, so that no part of one is heard
    /// twice: the next song's opening, a song returned to half way, or one whose
    /// lyric was another song's and is looked for again. For that every letter
    /// of the alphabet is kept, not only those the first lyric had.
    private struct Heard {
        let song: String
        let seconds: Int
        let ear: Ear
        let columns: [[Int]]
        var parts: [Int: Data] = [:]
    }
    private var heard: [Heard] = []

    /// Takes up what was heard of a song when it last played, from disk.
    private func recall(_ song: String, seconds: Int, ear: Ear) {
        guard !heard.contains(where: { $0.song == song && $0.seconds == seconds && $0.ear == ear }) else { return }
        let kept = LyricHearingStore.read(song: song, seconds: seconds, ear: ear)
        for (columns, parts) in kept {
            heard.append(Heard(song: song, seconds: seconds, ear: ear, columns: columns, parts: parts))
        }
        if kept.isEmpty { return }
        trimHeard()
        PlaybackDebugLog.shared.record("lyrics: \(kept.reduce(0) { $0 + $1.parts.count }) parts of the song known from before", about: song)
    }

    /// The song is to be listened to afresh.
    func forget(_ song: String) {
        heard.removeAll { $0.song == song }
        if opening?.song == song {
            opening?.heard.cancel()
            opening = nil
        }
        LyricHearingStore.remove(song: song)
    }

    private func trimHeard() { if heard.count > 4 { heard.removeFirst(heard.count - 4) } }

    private func known(_ window: Int, columns: [[Int]], song: String?, seconds: Int, ear: Ear) -> Data? {
        for entry in heard where entry.song == song && entry.seconds == seconds && entry.ear == ear {
            guard let part = entry.parts[window], let found = Self.choose(columns, from: part, of: entry.columns) else { continue }
            return found
        }
        return nil
    }

    /// The lyric's letters, and with a lyric in Latin letters all of those.
    private func widened(_ columns: [[Int]]) -> [[Int]] {
        guard let alphabet else { return columns }
        if latin.isEmpty { latin = alphabet.letters(of: "abcdefghijklmnopqrstuvwxyz") }
        let asked = Set(columns)
        guard latin.contains(where: asked.contains) else { return columns }
        return columns + latin.filter { !asked.contains($0) }
    }
    private var latin: [[Int]] = []

    /// The columns asked for out of rows that have more of them. Nil when one is
    /// missing.
    private static func choose(_ columns: [[Int]], from part: Data, of had: [[Int]]) -> Data? {
        if columns == had { return part }
        let places = Dictionary(had.enumerated().map { ($1, $0) }, uniquingKeysWith: { first, _ in first })
        let from = columns.compactMap { places[$0] }
        guard from.count == columns.count, !had.isEmpty else { return nil }
        return part.withUnsafeBytes { raw -> Data in
            let values = raw.bindMemory(to: Float.self)
            let rows = values.count / had.count
            var out = [Float](repeating: 0, count: rows * columns.count)
            for row in 0..<rows {
                for (index, column) in from.enumerated() { out[row * columns.count + index] = values[row * had.count + column] }
            }
            return out.withUnsafeBufferPointer { Data(buffer: $0) }
        }
    }

    private func remember(_ part: Data, window: Int, columns: [[Int]], song: String?, seconds: Int, ear: Ear) {
        guard let song else { return }
        var entry = Heard(song: song, seconds: seconds, ear: ear, columns: columns)
        if let at = heard.firstIndex(where: { $0.song == song && $0.seconds == seconds && $0.ear == ear && $0.columns == columns }) {
            entry = heard.remove(at: at)
        }
        entry.parts[window] = part
        heard.append(entry)
        trimHeard()
        LyricHearingStore.write(part, window: window, columns: columns, song: song, seconds: seconds, ear: ear)
    }

    private func needsAudio(_ window: Int, columns: [[Int]], song: String?, seconds: Int, ear: Ear) -> Bool {
        if ear == .quick, let opening, opening.song == song, opening.window == window { return false }
        return known(window, columns: columns, song: song, seconds: seconds, ear: ear) == nil
    }

    /// One window's rows: from what is known, from what was begun before the
    /// lyric came, or heard now.
    private func part(
        _ window: Int, columns: [[Int]], song: String?, durationSeconds: Double, ear: Ear, soon: Bool, gently: Bool,
        ahead: Bool, decode: @escaping LyricsAudioAligner.Decode, reading: Task<[Float]?, Never>? = nil
    ) async -> Data? {
        let seconds = Int(durationSeconds.rounded(.up))
        let frames = ear.frames(in: window, of: seconds)
        guard frames > 0 else { return nil }
        if let part = known(window, columns: columns, song: song, seconds: seconds, ear: ear) { return part }
        let wide = song == nil ? columns : widened(columns)
        if ear == .quick, let opening, opening.song == song, opening.window == window, opening.frames == frames {
            let made = await opening.heard.value
            if self.opening?.id == opening.id { self.opening = nil }
            if Task.isCancelled, made == nil { return nil }
            if let made, let part = Self.pick(wide, from: made, frames: frames, ear: ear) {
                remember(part, window: window, columns: wide, song: song, seconds: seconds, ear: ear)
                return Task.isCancelled ? nil : Self.choose(columns, from: part, of: wide)
            }
        }
        let reading = reading ?? Task {
            await self.audio(from: ear.opening(of: window * ear.step), durationSeconds: durationSeconds, ear: ear, decode: decode)
        }
        guard let audio = await withTaskCancellationHandler(
            operation: { await reading.value }, onCancel: { reading.cancel() }
        ), !Task.isCancelled else { return nil }
        guard let part = await listened(audio, columns: wide, frames: frames, ear: ear, soon: soon, gently: gently, ahead: ahead) else { return nil }
        remember(part, window: window, columns: wide, song: song, seconds: seconds, ear: ear)
        return Task.isCancelled ? nil : Self.choose(columns, from: part, of: wide)
    }

    private func listened(_ audio: [Float], columns: [[Int]], frames: Int, ear: Ear, soon: Bool, gently: Bool, ahead: Bool) async -> Data? {
        let opened = await AppInFront.shared.openings
        // Back from away it is another part of the song that is wanted.
        guard await Self.inFront(), await AppInFront.shared.openings == opened else { return nil }
        // A second's work for a lyric being read now: it does not queue behind
        // the minute a transition can take to plan.
        let turn = UUID()
        if soon { await AnalysisTurns.shared.hurry(turn) }
        return await AnalysisTurns.take(id: turn) {
            await Task.isCancelled ? nil : self.predict(audio, columns: columns, frames: frames, ear: ear, gently: gently, ahead: ahead)
        }
    }

    /// A window of the song, silent where it runs past either end. A song still
    /// arriving is waited for.
    private func audio(
        from start: Double, durationSeconds: Double, ear: Ear, decode: @escaping LyricsAudioAligner.Decode
    ) async -> [Float]? {
        let from = max(0, start), rate = ear.rate
        let until = min(durationSeconds, start + Double(Self.window) / Double(rate))
        var samples = [Float](repeating: 0, count: Self.window)
        guard until > from else { return samples }
        var had = 0, stuck = 0
        for attempt in 0..<72 {
            if Task.isCancelled { return nil }
            let region = await Task.detached(priority: .utility) { decode(from, until - from, rate) }.value
            // The last second may be missing: durations are rounded. When more
            // is, and no more comes, the file is shorter than it was said to be.
            let count = region?.samples.count ?? 0
            stuck = count == had ? stuck + 1 : 0
            had = count
            let ended = stuck >= 29 && until >= durationSeconds
            if ended, count == 0 { return samples }
            if let region, Int(region.sampleRate) == rate,
               ended || Double(count) / region.sampleRate >= until - from - 1.5 {
                let offset = Int(((region.startSeconds - start) * Double(rate)).rounded())
                for (index, sample) in region.samples.enumerated()
                where samples.indices.contains(index + offset) {
                    samples[index + offset] = sample
                }
                return samples
            }
            // The start of a song arrives within a moment of its first note.
            try? await Task.sleep(for: .seconds(attempt < 12 ? 0.25 : 1))
        }
        return nil
    }

    /// `gently` for what the listener is not waiting on: the work keeps to the
    /// efficiency cores while they can carry it, for a fraction of the heat. At
    /// background priority a warm phone put it off for up to half a minute, and
    /// the words ran out in the meantime.
    private func predict(_ audio: [Float], columns: [[Int]], frames: Int, ear: Ear, gently: Bool, ahead: Bool) async -> Data? {
        await takeTurn(ahead: ahead)
        defer { passTurn() }
        await doubtEngine()
        guard !Task.isCancelled else { return nil }
        if let engine, engine.checked {
            defer { scheduleRelease() }
            if let made = await answer(audio, from: engine.model, gently: gently),
               let part = Self.pick(columns, from: made, frames: frames, ear: ear) { return part }
            // It may answer to nobody once the app is away: no fault of its own.
            guard await AppInFront.shared.now else { return nil }
            giveUpEngine(String(localized: "It stopped answering."))
        }
        guard let model = load() else { return nil }
        defer { scheduleRelease() }
        // The first answer beside the Neural Engine's is wanted at once.
        guard let known = await answer(audio, from: model, gently: gently && engine == nil) else { return nil }
        // Its first answer beside the processor's, for the same piece. The words
        // do not wait for that.
        if let engine, !engine.checked, await AppInFront.shared.now { check(engine.model, on: audio, against: known) }
        return Self.pick(columns, from: known, frames: frames, ear: ear)
    }

    // MARK: - One piece at a time

    /// The song playing and the one after it are listened to in the same
    /// minutes, and a model is to be asked by one of them at a time. Asked by
    /// both at once, it could keep one waiting for good, and with it every word
    /// from then on until the app was started again. The song playing goes first.
    private func takeTurn(ahead: Bool) async {
        guard asking else { asking = true; return }
        await withCheckedContinuation { waiting.append((ahead, $0)) }
    }

    private func passTurn() {
        guard !waiting.isEmpty else { asking = false; return }
        waiting.remove(at: waiting.firstIndex { !$0.ahead } ?? 0).turn.resume()
    }

    private static func newLane() -> DispatchQueue { DispatchQueue(label: "app.bitchord.lyric-model", qos: .utility) }

    /// What the model says of a piece. Asked away from the listener itself, which
    /// stays free, and not waited for without end: a model that hangs is left
    /// where it is and opened anew.
    private func answer(_ audio: [Float], from model: MLModel, gently: Bool) async -> MLMultiArray? {
        let loaded = Loaded(model: model), longest = Self.longest
        let lane = lane
        let said: Reply.Said = await withCheckedContinuation { done in
            let reply = Reply(done)
            lane.async(qos: gently ? .utility : .userInitiated, flags: .enforceQoS) {
                reply.say(.answer(autoreleasepool { Self.logits(audio, loaded.model, gently: gently) }.map(Answer.init)))
            }
            DispatchQueue.global(qos: .utility).asyncAfter(deadline: .now() + longest) { reply.say(.late) }
        }
        switch said {
        case .answer(let made): return made?.values
        case .late:
            PlaybackDebugLog.shared.record("lyrics: the word timing model did not answer in \(Int(longest)) s, opening it anew")
            self.lane = Self.newLane()
            self.model = nil
            return nil
        }
    }

    /// The first of the two to speak is heard.
    private final class Reply: @unchecked Sendable {
        enum Said: @unchecked Sendable { case answer(Answer?), late }
        private let lock = NSLock()
        private var waiting: CheckedContinuation<Said, Never>?
        init(_ waiting: CheckedContinuation<Said, Never>) { self.waiting = waiting }
        func say(_ said: Said) {
            let one = lock.withLock { () -> CheckedContinuation<Said, Never>? in
                defer { waiting = nil }
                return waiting
            }
            one?.resume(returning: said)
        }
    }

    /// For a report: who is asking the model now, and how many wait.
    var stateNow: String { (asking ? "listening" : "at rest") + (waiting.isEmpty ? "" : ", \(waiting.count) waiting") }

    /// With the app away iOS may take back what it made for the Neural Engine,
    /// and the first answer after that takes as long as making it did. The
    /// processor answers until it has been tried again.
    private func doubtEngine() async {
        let openings = await AppInFront.shared.openings
        guard engineOpenings != openings else { return }
        engineOpenings = openings
        engine?.checked = false
    }

    /// A model answers from any thread, to one at a time.
    private struct Loaded: @unchecked Sendable { let model: MLModel }
    private struct Answer: @unchecked Sendable { let values: MLMultiArray }

    /// How likely every letter is in every frame.
    private func logits(_ audio: [Float]) async -> MLMultiArray? {
        await takeTurn(ahead: false)
        defer { passTurn() }
        guard !Task.isCancelled else { return nil }
        if let engine, engine.checked, let made = await answer(audio, from: engine.model, gently: false) {
            scheduleRelease()
            return made
        }
        guard let model = load() else { return nil }
        defer { scheduleRelease() }
        return await answer(audio, from: model, gently: false)
    }

    private static func logits(_ audio: [Float], _ model: MLModel, gently: Bool = false) -> MLMultiArray? {
        #if arch(arm64)
        return autoreleasepool {
            var mean: Float = 0, power: Float = 0
            for sample in audio { mean += sample }
            mean /= Float(audio.count)
            for sample in audio { power += (sample - mean) * (sample - mean) }
            let scale = 1 / ((power / Float(audio.count)).squareRoot() + 1e-5)
            do {
                let input = try MLMultiArray(shape: [1, NSNumber(value: Self.window)], dataType: .float16)
                input.withUnsafeMutableBufferPointer(ofType: Float16.self) { target, _ in
                    for index in audio.indices { target[index] = Float16((audio[index] - mean) * scale) }
                }
                let output = try ModelWork.timing(lyric: true, gently: gently) {
                    try model.prediction(from: MLDictionaryFeatureProvider(dictionary: ["audio": input]))
                }
                guard let logits = output.featureValue(for: "logits")?.multiArrayValue,
                      logits.dataType == .float16, logits.shape.count == 3,
                      logits.shape[1].intValue >= Ear.close.skipped + Ear.close.step * Ear.close.framesPerSecond
                else { return nil }
                return logits
            } catch {
                PlaybackDebugLog.shared.record("lyrics: the word timing model failed: \(error.localizedDescription)")
                return nil
            }
        }
        #else
        return nil
        #endif
    }

    /// The rows of a window that are its own, and the letters the lyric uses.
    private static func pick(_ columns: [[Int]], from logits: MLMultiArray, frames: Int, ear: Ear) -> Data? {
        #if arch(arm64)
        let first = ear.skipped
        var out = [Float](repeating: 0, count: frames * columns.count)
        logits.withUnsafeBufferPointer(ofType: Float16.self) { source in
            let row = logits.strides[1].intValue, cell = logits.strides[2].intValue
            for frame in 0..<frames {
                let base = (first + frame) * row
                for (index, same) in columns.enumerated() {
                    // Several columns for one letter: any of them.
                    var top = -Float.infinity
                    for column in same { top = max(top, Float(source[base + column * cell])) }
                    out[frame * columns.count + index] = top
                }
            }
        }
        return out.withUnsafeBufferPointer { Data(buffer: $0) }
        #else
        return nil
        #endif
    }

    // MARK: - The model

    private func load() -> MLModel? {
        guard let url = LyricModelFile.compiled else { model = nil; engine = nil; loadedFrom = nil; return nil }
        if loadedFrom != url { engine = nil }
        if let engine, engine.checked { return engine.model }
        if let model, loadedFrom == url { return model }
        let configuration = MLModelConfiguration()
        // The Neural Engine is no faster here, and has to compile the model
        // first; see `warmEngine`. The processor works meanwhile.
        configuration.computeUnits = .cpuOnly
        warmEngine(from: url)
        let began = Date()
        guard let loaded = try? MLModel(contentsOf: url, configuration: configuration) else {
            PlaybackDebugLog.shared.record("lyrics: the word timing model did not load")
            return nil
        }
        if alphabet == nil || loadedFrom != url {
            let made = loaded.modelDescription.metadata[.creatorDefinedKey] as? [String: String]
            guard let json = made?["letters"]?.data(using: .utf8),
                  let tokens = try? JSONDecoder().decode([String].self, from: json) else { return nil }
            alphabet = LyricAlphabet(tokens: tokens)
        }
        model = loaded
        loadedFrom = url
        let seconds = Date().timeIntervalSince(began)
        ModelWork.loaded(in: seconds)
        if seconds > 1 {
            PlaybackDebugLog.shared.record(String(format: "lyrics: word timing model ready in %.1f s", seconds))
        }
        return loaded
    }

    /// Needed for seconds a song. Taking it up again within a run is instant:
    /// Core ML keeps what the first load worked out.
    private func scheduleRelease() {
        releaseTask?.cancel()
        releaseTask = Task { [weak self] in
            try? await Task.sleep(for: .seconds(45))
            guard !Task.isCancelled else { return }
            await self?.release()
        }
    }

    private func release() {
        model = nil
        // The one on the Neural Engine stays while the app is open: it can take
        // most of a minute to make ready again.
        Task { if await !AppInFront.shared.now { engine = nil } }
    }

    /// Opened again the way it is set now.
    func reload() {
        model = nil
        engine = nil
        engineTask?.cancel()
        engineTask = nil
        LyricModelFile.engineNote = ""
        if LyricModelFile.onNeuralEngine { warm() }
    }

    // MARK: - The Neural Engine

    /// Has iOS prepare the model for the Neural Engine, which takes 20 to 40
    /// seconds and more on a hot phone, and has to be done again whenever the
    /// system drops what it made. It used to be waited for, and no word was timed
    /// until then: with the model let go of after a pause, that was most of the
    /// time. Now the processor goes on until this is ready.
    private func warmEngine(from url: URL) {
        guard LyricModelFile.onNeuralEngine, engine == nil, engineTask == nil else { return }
        LyricModelFile.engineNote = String(localized: "Being prepared. The processor times the words meanwhile.")
        engineTask = Task.detached(priority: .utility) { [weak self] in
            let configuration = MLModelConfiguration()
            configuration.computeUnits = .cpuAndNeuralEngine
            let began = Date()
            let made = (try? await MLModel.load(contentsOf: url, configuration: configuration)).map(Loaded.init)
            guard !Task.isCancelled else { return }
            await self?.engineCame(made, in: Date().timeIntervalSince(began))
        }
    }

    private func engineCame(_ made: Loaded?, in seconds: Double) async {
        guard LyricModelFile.onNeuralEngine else { return }
        engineTask = nil
        guard let made else { return giveUpEngine(String(localized: "iOS could not prepare the model for it.")) }
        ModelWork.loaded(in: seconds)
        PlaybackDebugLog.shared.record(String(format: "lyrics: neural engine ready in %.1f s", seconds))
        engine = (made.model, trusted)
        engineOpenings = await AppInFront.shared.openings
        LyricModelFile.engineNote = trusted ? String(localized: "In use") : String(localized: "Ready. It is tried out on the next song.")
        if trusted { model = nil }
    }

    /// Takes the Neural Engine on when it says what the processor says. In half
    /// precision a model can go wrong there without a word: words then light
    /// nowhere, or anywhere.
    private func check(_ model: MLModel, on audio: [Float], against known: MLMultiArray) {
        guard checkTask == nil else { return }
        let loaded = Loaded(model: model), answer = Answer(values: known)
        let opened = engineOpenings
        checkTask = Task.detached(priority: .utility) { [weak self] in
            let began = ProcessInfo.processInfo.systemUptime
            let same = autoreleasepool { Self.logits(audio, loaded.model, gently: true).map { Self.agreement($0, answer.values) } }
            await self?.checked(loaded, agrees: same, in: ProcessInfo.processInfo.systemUptime - began, opened: opened)
        }
    }

    private func checked(_ loaded: Loaded, agrees same: Double?, in took: Double, opened: Int) async {
        checkTask = nil
        let model = loaded.model
        // Away meanwhile, where it answers to nobody: the next song's turn.
        guard let engine, engine.model === model, await AppInFront.shared.now, engineOpenings == opened else { return }
        guard let same else { return giveUpEngine(String(localized: "It gave no answer.")) }
        PlaybackDebugLog.shared.record(String(format: "lyrics: neural engine agrees on %.1f%%, in %.1f s", same * 100, took))
        guard same >= 0.95 else { return giveUpEngine(String(localized: "Its answers were wrong on this phone.")) }
        self.engine = (model, true)
        trusted = true
        self.model = nil
        LyricModelFile.engineNote = String(localized: "In use")
    }

    private func giveUpEngine(_ why: String) {
        PlaybackDebugLog.shared.record("lyrics: neural engine given up: \(why)")
        engine = nil
        trusted = false
        LyricModelFile.engineNote = why + " " + String(localized: "The processor times the words again.")
        UserDefaults.standard.set(false, forKey: LyricModelFile.engineKey)
    }

    /// In how many frames both hear the same letter first.
    private static func agreement(_ one: MLMultiArray, _ other: MLMultiArray) -> Double {
        #if arch(arm64)
        guard one.shape == other.shape else { return 0 }
        func firsts(_ values: MLMultiArray) -> [Int] {
            let frames = values.shape[1].intValue, letters = values.shape[2].intValue
            let row = values.strides[1].intValue, cell = values.strides[2].intValue
            return values.withUnsafeBufferPointer(ofType: Float16.self) { source in
                (0..<frames).map { frame in
                    var best = -1, top = -Float16.infinity
                    for letter in 0..<letters where source[frame * row + letter * cell] > top {
                        top = source[frame * row + letter * cell]
                        best = letter
                    }
                    return best
                }
            }
        }
        let a = firsts(one), b = firsts(other)
        return Double(zip(a, b).filter { $0 == $1 && $0 >= 0 }.count) / Double(max(1, a.count))
        #else
        return 0
        #endif
    }
}

/// Whether the app is on screen, for work that waits to be looked at.
///
/// Known from the moment the app begins to open, ahead of the scene being ready:
/// the work used to look a moment too early, take the app for still away, and
/// then wait for twenty seconds with the lyrics open.
@MainActor
final class AppInFront {
    static let shared = AppInFront()

    private(set) var now = true
    /// How many times it was opened again after having been away.
    private(set) var openings = 0
    private var waiting: [UUID: CheckedContinuation<Void, Never>] = [:]

    private init() {
        #if os(iOS)
        now = UIApplication.shared.applicationState != .background
        // These live as long as the app, so the observers are never removed.
        let center = NotificationCenter.default
        _ = center.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) { _ in
            MainActor.assumeIsolated { AppInFront.shared.now = false }
        }
        for name in [UIApplication.willEnterForegroundNotification, UIApplication.didBecomeActiveNotification] {
            _ = center.addObserver(forName: name, object: nil, queue: .main) { _ in
                MainActor.assumeIsolated { AppInFront.shared.opened() }
            }
        }
        #endif
    }

    private func opened() {
        if !now { openings += 1 }
        now = true
        let all = waiting.values
        waiting = [:]
        for one in all { one.resume() }
    }

    /// Returns at once with the app open, and otherwise as it opens, or when the
    /// work was given up.
    func wait() async {
        guard !now, !Task.isCancelled else { return }
        let id = UUID()
        await withTaskCancellationHandler {
            await withCheckedContinuation { one in
                // Opened or given up on the way here.
                if now || Task.isCancelled { one.resume() } else { waiting[id] = one }
            }
        } onCancel: {
            Task { @MainActor in self.waiting.removeValue(forKey: id)?.resume() }
        }
    }
}

/// Where the compiled lyric model lives once it has been downloaded, and
/// whether the listener wants it used.
enum LyricModelFile {
    /// Off until asked for: it is the heaviest thing lyrics can do, and an older
    /// device keeps the lighter timing it always had.
    static let switchKey = "lyric_word_timing"
    static var wanted: Bool { UserDefaults.standard.bool(forKey: switchKey) }
    static let engineKey = "lyric_neural_engine"
    static var onNeuralEngine: Bool { UserDefaults.standard.bool(forKey: engineKey) }
    /// How it goes with it, for the settings page to say.
    static let engineNoteKey = "lyric_neural_engine_note"
    static var engineNote: String {
        get { UserDefaults.standard.string(forKey: engineNoteKey) ?? "" }
        set { UserDefaults.standard.set(newValue, forKey: engineNoteKey) }
    }

    static let name = AutomixModelStore.ModelSpec.lyricsCompiledName

    static var url: URL {
        let root = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        return root.appendingPathComponent("BitChord/Models/\(name)", isDirectory: true)
    }

    /// Nil when it is switched off or not here: nothing then loads it.
    static var compiled: URL? { wanted && FileManager.default.fileExists(atPath: url.path) ? url : nil }
}
