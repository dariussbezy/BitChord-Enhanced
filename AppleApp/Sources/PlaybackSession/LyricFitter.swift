import Foundation
import BitChordShared

/// Times a lyric's words against the song that is playing, whatever language
/// it is in.
///
/// The provider's words are kept as they are. What changes is when: every word
/// is placed where its letters are heard, and a lyric timed for another edition
/// of the song is moved to fit this one.
enum LyricFitter {
    struct Outcome: @unchecked Sendable {
        var lines: [LyricLineDto]
        /// Of the lines that had no word times.
        var coverage: LyricsAudioAligner.Coverage
        var note: String
    }

    /// Below this, on average over its letters, a line was not heard where it
    /// was put. A line kept near its own time by the lyric has little room to
    /// be wrong; one placed by ear alone has the whole song.
    private static let heardGuided: Float = -7
    /// Over 38 songs whose word times are known, with lyrics that had a verse
    /// too many or too few, one line in 23 was lit more than 0.7 s off when a
    /// line only had to be heard at -4.5 itself. With these two it is one in 50,
    /// and one good line in 30 lights as a whole instead of word by word.
    private static let heardAlone: Float = -3.5
    /// And this, on average with the two lines before it and the two after. By
    /// itself a line in the wrong place can sound right.
    private static let heardAround: Float = -2.7
    /// For words shown before the whole song was heard: a line is rather lit at
    /// the song's pace than by letters that were guessed.
    private static let heardEarly: Float = -5
    /// How much better a lyric's words are heard than the same letters in no
    /// order. Over 54 songs the right lyric had at least 0.5, nearly always more
    /// than 1, and nine in ten of other songs' lyrics had less than this.
    private static let sungGain: Float = 0.35
    /// On a noisy song fewer than half of the lines may be sure, and those are
    /// lit all the same when the words are plainly this song's: other songs'
    /// lyrics were this much better than nothing with hardly a line sure.
    private static let plainGain: Float = 0.8

    /// Whether enough of a lyric without times was found where it was put.
    private static func found(_ sure: Int, of lines: Int, gain: Float?, share: Double) -> Bool {
        if Double(sure) >= Double(lines) * share { return (gain ?? 1) >= sungGain }
        return sure >= 6 && sure * 4 >= lines && (gain ?? 0) >= plainGain
    }
    /// Providers' own word times are moved when they are off by more than this,
    /// and by one amount all through.
    private static let editionMs: Int64 = 90
    /// The model marks a letter a couple of frames after its sound begins.
    private static let leadMs: Int64 = 40
    /// A break shorter than this has no dots: they would hardly be seen.
    private static let shortestBreakMs: Int64 = 3_000

    /// Hears the song from `start`, where the listener is. With `soon`, for the
    /// song that is playing, it does not wait its turn, and the lines around
    /// `start` are handed to `early` before the rest is done.
    ///
    /// `closely` for a song whose words came out wrong: all of it is heard anew at
    /// its own pace, and a line has to be heard better to be lit word by word.
    static func fit(
        _ lines: [LyricLineDto], song: String? = nil, durationSeconds: Double, from start: Double = 0, soon: Bool,
        closely: Bool = false,
        decode: @escaping LyricsAudioAligner.Decode, playhead: LyricsAudioAligner.Playhead? = nil,
        early: @escaping @MainActor ([LyricLineDto]) -> Void = { _ in }
    ) async -> Outcome? {
        guard let alphabet = await LyricListener.shared.letters() else { return nil }
        let letters = LyricLetters(lines: slots(lines), alphabet: alphabet)
        guard letters.letters.count >= 12 else { return nil }
        let input = Box(lines)
        let began = Date()
        if !closely, let checked = await check(
            lines, letters: letters, song: song, durationSeconds: durationSeconds, from: start, soon: soon, decode: decode
        ) {
            var outcome = checked
            outcome.note += String(format: ", in %.1f s", Date().timeIntervalSince(began))
            return outcome
        }
        if Task.isCancelled { return nil }
        // Nothing of a timed lyric is sung in a long break: it is not heard out.
        let starts = letters.saysWhen && !closely ? letters.lines.map(\.startMs).filter { $0 >= 0 }.sorted() : []
        guard let hearing = await LyricListener.shared.hear(
            letters.columns, song: song, durationSeconds: durationSeconds, from: start,
            whole: soon && !letters.saysWhen, soon: soon, ear: closely ? .close : .quick,
            silent: { seconds in silent(seconds, starts: starts) }, decode: decode,
            playhead: playhead, soFar: { hearing, seconds in
                guard soon else { return true }
                guard let (some, fit) = await trusted(letters, in: hearing, of: seconds), !Task.isCancelled else {
                    PlaybackDebugLog.shared.record("lyrics: \(seconds.lowerBound)-\(seconds.upperBound) s do not say enough by themselves")
                    return false
                }
                let outcome = timed(input.value, letters: some, by: fit, within: seconds, closely: closely)
                PlaybackDebugLog.shared.record(String(
                    format: "lyrics: words for %d-%d s ready in %.1f s",
                    seconds.lowerBound, seconds.upperBound, Date().timeIntervalSince(began)
                ))
                await early(outcome.lines)
                return true
            }
        ), !Task.isCancelled else { return nil }
        var fit = await place(letters, in: hearing, from: 0)
        if fit?.guided != true, !starts.isEmpty,
           stride(from: 0, to: Int(durationSeconds), by: LyricListener.step).contains(where: { silent($0..<$0 + LyricListener.step, starts: starts) }) {
            // The lyric's times are not this recording's, and say nothing about
            // where its breaks are either.
            guard let all = await LyricListener.shared.hear(
                letters.columns, song: song, durationSeconds: durationSeconds, from: start, soon: soon, decode: decode, playhead: playhead
            ), !Task.isCancelled else { return nil }
            fit = await place(letters, in: all, from: 0)
        }
        return fit.map {
            var outcome = anotherSong(input.value, letters: letters, by: $0, durationSeconds: durationSeconds)
                ?? timed(input.value, letters: letters, by: $0, closely: closely)
            outcome.note += String(format: ", in %.1f s", Date().timeIntervalSince(began))
            return outcome
        }
    }

    /// Whether no line of the lyric begins in this part of the song or anywhere
    /// near it, before or after.
    static func silent(_ seconds: Range<Int>, starts: [Int64]) -> Bool {
        guard starts.count >= 8 else { return false }
        let from = Int64(seconds.lowerBound) * 1000 - 20_000, until = Int64(seconds.upperBound) * 1000 + reachMs
        return !starts.contains { $0 >= from && $0 <= until }
    }

    /// The next song's share of the work, done while this one plays. Usually
    /// only its opening is heard: the rest is heard, faster than it is sung,
    /// once the song is on, and never for a song that is skipped. True when the
    /// whole of it is better done now, because its opening alone does not say
    /// where the words fall.
    static func prepare(
        _ lines: [LyricLineDto], song: String, durationSeconds: Double, decode: @escaping LyricsAudioAligner.Decode
    ) async -> Bool {
        // Its words can light at once with the times they came with.
        guard lines.contains(where: LyricsAudioAligner.needsWords) else { return false }
        guard let alphabet = await LyricListener.shared.letters() else { return false }
        let letters = LyricLetters(lines: slots(lines), alphabet: alphabet)
        guard letters.letters.count >= 12 else { return false }
        guard letters.saysWhen else { return true }
        guard let hearing = await LyricListener.shared.hear(
            letters.columns, song: song, window: 0, durationSeconds: durationSeconds, soon: true, gently: true, decode: decode
        ) else { return false }
        let opening = 0..<min(LyricListener.step, Int(durationSeconds.rounded(.up)))
        guard linesSung(letters, within: opening).count >= 3 else { return false }
        // Timed for another recording: only the whole song tells where its
        // lines go.
        return await trusted(letters, in: hearing, of: opening) == nil
    }

    /// Where the lines sung in a part of the song fall, when the part can be
    /// believed by itself: enough of its lines agree with the lyric's own times,
    /// or, for a lyric without any, enough of them are plainly heard.
    ///
    /// Which lines those are is for the song to say. By the lyric's times some
    /// are sung here that another edition sings later, and made to fit they were
    /// run through ahead of the song, which then stood still.
    private static func trusted(
        _ letters: LyricLetters, in hearing: LyricListener.Hearing, of seconds: Range<Int>
    ) async -> (letters: LyricLetters, fit: LyricFitRec)? {
        let timed = letters.saysWhen
        guard timed || seconds.lowerBound == 0, let some = timed ? near(letters, seconds) : letters,
              let fit = await place(some, in: hearing, from: seconds.lowerBound, open: (timed, true))
        else { return nil }
        let (words, sure) = heard(some, by: fit, asked: heardEarly)
        let here = some.lines.indices.filter { words[$0].contains { $0.startMs >= 0 } }
        let clear = here.filter { sure[$0] }.count
        if timed {
            guard fit.guided else { return nil }
            let agree = Int((fit.support * Float(here.count)).rounded())
            guard fit.support >= earlySupport && here.count >= 3 && clear * 2 >= here.count
                || fit.support >= looseSupport && agree >= looseLines else { return nil }
        } else {
            guard here.count >= 3, found(clear, of: here.count, gain: fit.gain, share: 0.6) else { return nil }
        }
        return (some, fit)
    }

    /// For a lyric that came with a time for every word: two half minutes of the
    /// song, one near its start and one near its end, say whether those times
    /// belong to this recording. Nil when they do not settle it, and the whole
    /// song has to be heard.
    private static func check(
        _ lines: [LyricLineDto], letters: LyricLetters, song: String?, durationSeconds: Double,
        from start: Double, soon: Bool, decode: @escaping LyricsAudioAligner.Decode
    ) async -> Outcome? {
        guard !lines.contains(where: LyricsAudioAligner.needsWords) else { return nil }
        let seconds = Int(durationSeconds.rounded(.up))
        let windows = stride(from: 0, to: seconds, by: LyricListener.step).map { from -> (range: Range<Int>, words: Int) in
            let range = from..<min(seconds, from + LyricListener.step)
            return (range, wordsSung(letters, within: range))
        }
        // Enough words that half of them, clearly heard, still settle it.
        let full = windows.indices.filter { windows[$0].words >= 40 }
        let here = Int(start) / LyricListener.step
        guard let one = full.first(where: { $0 >= here }) ?? full.first,
              let two = full.last(where: { $0 >= one + 2 }) ?? full.first(where: { $0 + 2 <= one })
        else { return nil }
        var shifts: [Int64] = []
        for window in [one, two] {
            let range = windows[window].range
            guard let some = near(letters, range),
                  let hearing = await LyricListener.shared.hear(
                    some.columns, song: song, window: window, durationSeconds: durationSeconds, soon: soon,
                    gently: window != here, decode: decode
                  ),
                  let fit = await place(some, in: hearing, from: range.lowerBound, open: (true, true)), fit.guided,
                  let shift = agreed(lines, letters: some, by: fit) else { return nil }
            shifts.append(shift)
        }
        guard abs(shifts[0] - shifts[1]) <= editionMs else { return nil }
        let shift = (shifts[0] + shifts[1]) / 2
        let moved = abs(shift) >= editionMs
        return Outcome(
            lines: moved ? lines.map { line in copy(line, by: shift, background: line.background.map { copy($0, by: shift, background: nil) }) } : lines,
            coverage: .init(timed: 0, total: 0),
            note: "the provider's words checked" + (moved ? ", moved \(shift) ms" : "")
        )
    }

    /// How many of the lines heard so far must agree on where the lyric sits
    /// before their words are shown ahead of the rest.
    private static let earlySupport: Float = 0.6
    /// Times written down by hand are off by a third of a second here and there,
    /// and then half of the lines never agree to the letter: the words stood
    /// where they came, a second ahead of one song, until all of it was heard.
    /// Four lines saying the same is no chance. Over 39 songs with such times
    /// the words were put right within a minute for 94 in 100, not 78, as well
    /// as before, and none of 1,800 tries with another song's words got by.
    private static let looseSupport: Float = 0.35
    private static let looseLines = 4
    /// How much later than it says a line is sung, before the song was heard.
    /// Of 27 songs played on a phone, 23 had come with lines too early, by 0.22 s
    /// in the middle.
    private static let unheardMs: Int64 = 180

    /// `start` is the second of the song the hearing begins at, and `open` says
    /// whether lines before or after those sung in it are among `letters`.
    private static func place(
        _ letters: LyricLetters, in hearing: LyricListener.Hearing, from start: Int, open: (start: Bool, end: Bool) = (false, false)
    ) async -> LyricFitRec? {
        let shift = Int64(start) * 1000
        return await Task.detached(priority: .userInitiated) {
            var fit = fitLyrics(
                emissions: hearing.values, columns: UInt32(hearing.columns), frameMs: hearing.frameMs,
                letters: letters.letters, letterWords: letters.letterWords, wordLines: letters.wordLines,
                lineStartsMs: letters.lines.indices.map { slot in
                    let at = letters.lines[slot].startMs
                    return at < 0 || shares(letters, slot) ? -1 : max(0, at - shift)
                },
                openStart: open.start, openEnd: open.end
            )
            if shift > 0, let rests = fit?.rests {
                // The first one opens where this part of the song does, not
                // where the line before it ended.
                fit?.rests = rests.filter { $0.startMs > 0 }
                    .map { LyricRestRec(startMs: $0.startMs + shift, endMs: $0.endMs + shift) }
            }
            if shift > 0, let words = fit?.words {
                fit?.words = words.map {
                    $0.startMs < 0 ? $0
                        : LyricWordFitRec(startMs: $0.startMs + shift, endMs: $0.endMs + shift, confidence: $0.confidence)
                }
            }
            return fit
        }.value
    }

    /// A second voice that came with the time of the line it answers, and none
    /// of its own: it is sung somewhere after it.
    private static func shares(_ letters: LyricLetters, _ slot: Int) -> Bool {
        letters.lines[slot].background && slot > 0 && letters.lines[slot - 1].startMs == letters.lines[slot].startMs
    }

    /// How far from its own times a lyric is looked for in part of a song.
    private static let reachMs: Int64 = 13_000

    /// The lines that may be sung within `seconds`, if they are sung as they are
    /// timed or some way off.
    private static func near(_ letters: LyricLetters, _ seconds: Range<Int>) -> LyricLetters? {
        let from = Int64(seconds.lowerBound) * 1000 - reachMs, until = Int64(seconds.upperBound) * 1000 + reachMs
        guard letters.saysWhen, let first = letters.lines.firstIndex(where: { $0.startMs >= from }),
              let last = letters.lines.lastIndex(where: { $0.startMs <= until }), last - first >= 2 else { return nil }
        return letters.only(first..<last + 1)
    }

    /// The lines sung from start to end within `seconds`, by their own times.
    private static func linesSung(_ letters: LyricLetters, within seconds: Range<Int>) -> Range<Int> {
        let from = seconds.lowerBound == 0 ? 0 : Int64(seconds.lowerBound + 1) * 1000
        let until = Int64(seconds.upperBound - 1) * 1000
        guard letters.saysWhen, let first = letters.lines.firstIndex(where: { $0.startMs >= from }) else { return 0..<0 }
        // A line is over once the next has begun.
        let last = (letters.lines.firstIndex { $0.startMs > until } ?? letters.lines.count) - 1
        return first..<max(first, last)
    }

    private static func wordsSung(_ letters: LyricLetters, within seconds: Range<Int>) -> Int {
        let inside = linesSung(letters, within: seconds)
        return inside.count >= 3 ? letters.lines[inside].reduce(0) { $0 + $1.words.count } : 0
    }

    private struct Box: @unchecked Sendable {
        let value: [LyricLineDto]
        init(_ value: [LyricLineDto]) { self.value = value }
    }

    /// Every sung line, and each second voice after the line it answers.
    private static func slots(_ lines: [LyricLineDto]) -> [LyricLetters.Line] {
        let timed = lines.contains { $0.timeMs > 0 }
        return lines.enumerated().flatMap { index, line -> [LyricLetters.Line] in
            guard !line.isGap else { return [] }
            func slot(_ part: LyricLineDto, background: Bool) -> LyricLetters.Line {
                let start = part.words.first?.startMs ?? (part.timeMs > 0 ? part.timeMs : line.timeMs)
                return LyricLetters.Line(
                    index: index, background: background, startMs: timed && (start > 0 || index == 0) ? start : -1,
                    words: part.words.isEmpty ? LyricLetters.words(in: part.text) : part.words.map(\.text)
                )
            }
            return [slot(line, background: false)] + (line.background.map { [slot($0, background: true)] } ?? [])
        }
    }

    /// Every slot's words where they were heard, and whether they were.
    private static func heard(
        _ letters: LyricLetters, by fit: LyricFitRec, asked: Float? = nil, closely: Bool = false
    ) -> (words: [[LyricWordFitRec]], sure: [Bool]) {
        var words: [[LyricWordFitRec]] = Array(repeating: [], count: letters.lines.count)
        for (index, line) in letters.wordLines.enumerated() { words[Int(line)].append(fit.words[index]) }

        let scores = zip(letters.lines, words).map { slot, line -> Float? in
            // A Korean, Chinese or Japanese letter is a whole syllable, two or
            // three sounds that each cost something, and right ones score lower.
            let room: Float = slot.words.contains { $0.unicodeScalars.contains(where: LyricLetters.isSyllable) } ? 1.6 : 1
            let heard = line.map(\.confidence).filter { !$0.isNaN }
            guard !heard.isEmpty, line.allSatisfy({ $0.startMs >= 0 }) else { return nil }
            return heard.reduce(0, +) / Float(heard.count) / room
        }
        let least = max(fit.guided ? (closely ? heardEarly : heardGuided) : heardAlone + (closely ? 0.5 : 0), asked ?? -.infinity)
        let sung = scores.indices.filter { scores[$0] != nil }
        var sure = scores.map { $0.map { $0 >= least } ?? false }
        if !fit.guided {
            for (place, slot) in sung.enumerated() {
                let around = sung[max(0, place - 2)...min(sung.count - 1, place + 2)].compactMap { scores[$0] }
                if around.reduce(0, +) / Float(around.count) < heardAround + (closely ? 0.3 : 0) { sure[slot] = false }
            }
        }
        return (words, sure)
    }

    /// The lyric as it came, when the song was heard and does not sing it. One
    /// with only part of the song's words cannot be told from another song's,
    /// so it is left alone.
    private static func anotherSong(
        _ lines: [LyricLineDto], letters: LyricLetters, by fit: LyricFitRec, durationSeconds: Double
    ) -> Outcome? {
        guard let gain = fit.gain, gain < sungGain, Double(fit.words.count) >= durationSeconds,
              let last = letters.lines.last,
              last.startMs < 0 || Double(last.startMs) >= durationSeconds * 600 else { return nil }
        return Outcome(
            lines: lines,
            coverage: .init(timed: 0, total: lines.filter(LyricsAudioAligner.needsWords).count, anotherSong: true),
            note: String(format: "another song's words, %.2f better than none", gain)
        )
    }

    /// `within` for a part of the song: only the lines sung in it get words, and
    /// where it cuts a line off, that line is lit by the song's pace.
    static func timed(
        _ lines: [LyricLineDto], letters: LyricLetters, by fit: LyricFitRec, within seconds: Range<Int>? = nil,
        closely: Bool = false
    ) -> Outcome {
        var (words, sure) = heard(letters, by: fit, asked: seconds == nil ? nil : heardEarly, closely: closely)
        var here = 0..<letters.lines.count
        if let seconds {
            let sung = here.filter { slot in words[slot].contains { $0.startMs >= 0 } }
            here = (sung.first ?? 0)..<(sung.last.map { $0 + 1 } ?? 0)
            if let first = sung.first, seconds.lowerBound > 0,
               let start = words[first].first(where: { $0.startMs >= 0 })?.startMs,
               start < Int64(seconds.lowerBound) * 1000 + 600 { sure[first] = false }
            if let last = sung.last, let end = words[last].last?.endMs,
               end > Int64(seconds.upperBound) * 1000 - 500 {
                sure[last] = false
                // Not heard out, and no time of its own to be put by.
                if !fit.guided { words[last] = words[last].map { LyricWordFitRec(startMs: -1, endMs: -1, confidence: $0.confidence) } }
            }
        }
        let given = providerTimes(lines, letters: letters, words: words, sure: sure)

        var fresh: [Int: (lead: [LyricWordDto]?, background: [LyricWordDto]?)] = [:]
        for (slot, line) in letters.lines.enumerated() where sure[slot] {
            let last = line.words.count - 1
            let made = zip(line.words, words[slot]).enumerated().map { index, pair in
                let start = max(0, pair.1.startMs - leadMs)
                let end = index == last ? pair.1.endMs : pair.1.endMs - leadMs
                return LyricWordDto(startMs: start, endMs: max(start + 1, end), text: pair.0)
            }
            if line.background { fresh[line.index, default: (nil, nil)].background = made }
            else { fresh[line.index, default: (nil, nil)].lead = made }
        }

        // Line times follow the recording too, so a line left without word
        // times still changes with its neighbours. Where the lyric had none of
        // use, a doubtful line stands between two that were heard, so where it
        // was put is close; without enough of those the lyric stays as it was.
        var lineShift: [Int: Int64] = [:]
        if fit.guided {
            for (slot, line) in letters.lines.enumerated() where !line.background && slot < fit.lineOffsetsMs.count {
                lineShift[line.index] = fit.lineOffsetsMs[slot]
            }
        }
        let wholeShift = fit.guided ? fit.offsetMs : 0
        let paced = fit.guided ? paced(letters, words: words, sure: sure, offsets: fit.lineOffsetsMs, in: here) : [:]
        let placed = !fit.guided && found(here.filter { sure[$0] }.count, of: here.count, gain: fit.gain, share: 0.5)
        if !fit.guided, !placed { fresh = [:] }
        var coverage = LyricsAudioAligner.Coverage(timed: 0, total: 0)
        var heardAt: [Int: Int64] = [:]
        if placed {
            for (slot, line) in letters.lines.enumerated() where !line.background {
                heardAt[line.index] = words[slot].first { $0.startMs >= 0 }?.startMs
            }
        }
        let out = lines.enumerated().map { index, line -> LyricLineDto in
            func retimed(_ part: LyricLineDto, _ heard: [LyricWordDto]?, _ background: LyricLineDto?) -> LyricLineDto {
                if !part.words.isEmpty, given != .otherRecording {
                    guard case .shifted(let by) = given else { return copy(part, by: 0, background: background) }
                    return copy(part, by: by, background: background)
                }
                guard let heard, let first = heard.first, let last = heard.last else {
                    guard let at = heardAt[index] else {
                        let shift = lineShift[index] ?? wholeShift
                        // The words of the line itself, not of a voice under it.
                        guard part.words.isEmpty, part.text == line.text, let words = paced[index],
                              let first = words.first, let last = words.last
                        else { return copy(part, by: shift, background: background) }
                        return LyricLineDto(
                            timeMs: max(1, first.startMs), text: part.text, words: words,
                            sungUntilMs: KotlinLong(value: last.endMs), background: background, alignment: part.alignment
                        )
                    }
                    return LyricLineDto(
                        timeMs: max(1, at), text: part.text, words: [], sungUntilMs: nil,
                        background: background, alignment: part.alignment
                    )
                }
                return LyricLineDto(
                    timeMs: max(1, first.startMs), text: part.text, words: heard,
                    sungUntilMs: KotlinLong(value: last.endMs), background: background, alignment: part.alignment
                )
            }
            let background = line.background.map { retimed($0, fresh[index]?.background, nil) }
            if LyricsAudioAligner.needsWords(line) {
                coverage.total += 1
                if fresh[index]?.lead != nil { coverage.timed += 1 }
            }
            return retimed(line, fresh[index]?.lead, background)
        }
        let note = String(
            format: "%d of %d lines, offset %lld ms (%.0f%% agree), %@, fit %.1f%@",
            coverage.timed, coverage.total, fit.offsetMs, fit.support * 100,
            fit.guided ? "by line times" : "by ear", fit.score, given.note
        )
        return Outcome(lines: withBreaks(inOrder(answered(out)), rests: fit.guided || placed ? fit.rests : []), coverage: coverage, note: note)
    }

    /// Words for the lines that were not heard clearly, between lines that
    /// were: said from the line's own time at the pace the song is sung at. A
    /// line lighting up whole among lines lit word by word reads as stuck.
    private static func paced(
        _ letters: LyricLetters, words: [[LyricWordFitRec]], sure: [Bool], offsets: [Int64], in here: Range<Int>
    ) -> [Int: [LyricWordDto]] {
        guard here.filter({ sure[$0] }).count * 2 >= here.count, offsets.count == letters.lines.count else { return [:] }
        let paces = letters.lines.indices.compactMap { slot -> Int64? in
            guard sure[slot], words[slot].count > 1, let first = words[slot].first, let last = words[slot].last else { return nil }
            return (last.startMs - first.startMs) / letters.lines[slot].words.dropLast().reduce(0) { $0 + sungLength($1) }
        }.sorted()
        guard !paces.isEmpty else { return [:] }
        // A little slower than most, for words must not run ahead of the voice.
        let pace = min(max(paces[paces.count / 2] * 11 / 10, 45), 280)

        var out: [Int: [LyricWordDto]] = [:]
        for (slot, line) in letters.lines.enumerated() where here.contains(slot) && !sure[slot] && !line.background && line.startMs >= 0 {
            var start = max(0, line.startMs + offsets[slot])
            if let before = letters.lines.indices.last(where: { $0 < slot && !letters.lines[$0].background }), sure[before] {
                start = max(start, words[before].last?.startMs ?? 0)
            }
            let after = letters.lines.indices.first { $0 > slot && !letters.lines[$0].background }
            let until = after.map { sure[$0] ? words[$0].first?.startMs ?? 0 : letters.lines[$0].startMs + offsets[$0] }
            let total = line.words.reduce(0) { $0 + sungLength($1) }
            let length = lengthOf(total * pace, room: until.map { $0 - start })
            // No room for it at any pace a person sings: the line as a whole.
            guard total > 0, length >= total * 25 else { continue }
            var said: Int64 = 0
            out[line.index] = line.words.map { word in
                let from = start + length * said / total
                said += sungLength(word)
                return LyricWordDto(startMs: from, endMs: start + length * said / total, text: word)
            }
        }
        return out
    }

    private static let vowels = Set("aeiouyæøœаеёиоуыэюяіїєαεηιουω".unicodeScalars)

    /// How long a word takes to sing, against others: by its syllables, and half
    /// as much by its letters. In half letters, so to say: three for a syllable.
    static func sungLength(_ word: String) -> Int64 {
        var letters: Int64 = 0, syllables: Int64 = 0, whole: Int64 = 0
        var inVowel = false
        // Accents stand by themselves then, and are no letters.
        for letter in word.lowercased().decomposedStringWithCanonicalMapping.unicodeScalars {
            // Of a Korean syllable, which has come apart too, its first sound counts.
            if LyricLetters.isUnspaced(letter) || (0x1100...0x115F).contains(letter.value) { whole += 3; continue }
            if (0x1160...0x11FF).contains(letter.value) { continue }
            guard letter.properties.isAlphabetic else { continue }
            letters += 1
            let vowel = vowels.contains(letter)
            if vowel, !inVowel { syllables += 1 }
            inVowel = vowel
        }
        return max(1, whole + (letters > 0 ? (max(1, syllables) * 3 + letters) / 2 : 0))
    }

    /// Words for every line that has a time and none for its words, said from
    /// there at the pace the lyric is sung at. Shown while the song has not
    /// been heard yet, or says too little so far: hearing it takes seconds on a
    /// cool phone and a good part of a minute on a warm one, with the whole line
    /// lit and still until then. What is heard takes their place.
    ///
    /// `unheard` for a lyric as it came: its lines are mostly a little early.
    static func filled(_ lines: [LyricLineDto], unheard: Bool = false) -> [LyricLineDto] {
        func start(_ line: LyricLineDto) -> Int64 { line.words.first?.startMs ?? line.timeMs }
        // How long there is for each until the next line, or the break after it.
        var until: Int64?
        var room = [Int64?](repeating: nil, count: lines.count)
        for index in lines.indices.reversed() {
            let at = start(lines[index])
            guard at > 0 || index == 0 else { continue }
            room[index] = until.map { $0 - at }
            until = at
        }
        var parts: [Int: (words: [String], weights: [Int64], total: Int64)] = [:]
        var paces: [Int64] = []
        for (index, line) in lines.enumerated() where LyricsAudioAligner.needsWords(line) && (line.timeMs > 0 || index == 0) {
            let words = LyricLetters.words(in: line.text)
            let weights = words.map(sungLength)
            let total = weights.reduce(0, +)
            guard words.count > 1 else { continue }
            parts[index] = (words, weights, total)
            if let room = room[index], room > 0 { paces.append(room / total) }
        }
        // A lyric without times has nothing to go by.
        guard paces.count >= 3 else { return answered(lines) }
        paces.sort()
        // The quicker lines leave no rest before the next one, so they say how
        // fast the song is sung, and most of it is sung a little slower. Words
        // must not run ahead of the voice. Over 39 songs whose word times are
        // known, one in fifteen is a third of a second early like this and one
        // in five as late, which is seen far less.
        let pace = min(max(paces[paces.count / 5] * 23 / 20, 45), 160)
        return answered(lines.enumerated().map { index, line in
            guard let part = parts[index] else { return line }
            let wait = unheard ? min(unheardMs, (room[index] ?? .max) / 8) : 0
            let start = line.timeMs + max(0, wait)
            let length = lengthOf(part.total * pace, room: room[index].map { $0 - max(0, wait) })
            guard length >= part.total * 25 else { return line }
            var said: Int64 = 0
            let made = zip(part.words, part.weights).map { word, weight in
                let from = start + length * said / part.total
                said += weight
                return LyricWordDto(startMs: from, endMs: start + length * said / part.total, text: word)
            }
            return LyricLineDto(
                timeMs: line.timeMs, text: line.text, words: made, sungUntilMs: KotlinLong(value: start + length),
                background: line.background, alignment: line.alignment
            )
        })
    }

    /// Words for a second voice that was not heard clearly: said right after the
    /// line it answers, at that line's pace, or from its own time where it came
    /// with one. It stood there unlit otherwise, whatever the first voice did.
    static func answered(_ lines: [LyricLineDto]) -> [LyricLineDto] {
        func start(_ line: LyricLineDto) -> Int64 { line.words.first?.startMs ?? line.timeMs }
        return lines.enumerated().map { index, line in
            guard let answer = line.background, answer.words.isEmpty, let first = line.words.first, let last = line.words.last
            else { return line }
            let words = LyricLetters.words(in: answer.text)
            let total = words.reduce(0) { $0 + sungLength($1) }
            guard !words.isEmpty, total > 0 else { return line }
            let pace = min(max((last.endMs - first.startMs) / line.words.reduce(0) { $0 + sungLength($1.text) }, 45), 160)
            let own = answer.timeMs > line.timeMs + 200 && answer.timeMs > first.startMs + 200
            var from = own ? answer.timeMs : last.endMs
            let next = lines[(index + 1)...].first { start($0) > 0 }.map(start)
            // No room before the next line: it is sung along with the end of this one.
            if let next { from = min(from, max(first.startMs, next - total * pace)) }
            let length = lengthOf(total * pace, room: next.map { max($0 - from, total * pace) })
            var said: Int64 = 0
            let made = words.map { word in
                let at = from + length * said / total
                said += sungLength(word)
                return LyricWordDto(startMs: at, endMs: from + length * said / total, text: word)
            }
            return LyricLineDto(
                timeMs: line.timeMs, text: line.text, words: line.words, sungUntilMs: line.sungUntilMs,
                background: LyricLineDto(
                    timeMs: max(1, from), text: answer.text, words: made, sungUntilMs: KotlinLong(value: from + length),
                    background: nil, alignment: answer.alignment
                ),
                alignment: line.alignment
            )
        }
    }

    /// How long a line is said for: a little longer where there is more room for
    /// it, and never up to the next one.
    static func lengthOf(_ said: Int64, room: Int64?) -> Int64 {
        guard let room, said > 0 else { return said }
        let stretched = Double(said) * pow(max(Double(room) / Double(said), 0.3), 0.15)
        return min(Int64(stretched), room * 9 / 10)
    }

    /// The lyric with its breaks where the song has them: the dots from when
    /// the voice is gone until it comes back, whether or not the lyric marked
    /// the place, and none for a break too short to see.
    static func withBreaks(_ lines: [LyricLineDto], rests: [LyricRestRec]) -> [LyricLineDto] {
        func start(_ line: LyricLineDto) -> Int64 { line.words.first?.startMs ?? line.timeMs }
        func gap(at ms: Int64) -> LyricLineDto {
            LyricLineDto(timeMs: ms, text: "", words: [], sungUntilMs: nil, background: nil, alignment: .start)
        }
        var out: [LyricLineDto] = []
        var marked: Int64?
        var before: Int64 = 0
        for line in lines {
            if line.isGap {
                marked = marked ?? line.timeMs
                continue
            }
            let coming = start(line)
            // A line whose time is not known says nothing about a break.
            if coming > 0 {
                let heard = rests.last { $0.endMs <= coming + 1_000 && $0.endMs > coming - 1_500 && $0.startMs + 200 >= before }
                if let began = heard?.startMs ?? marked.map({ max($0, before) }), coming - began >= shortestBreakMs {
                    // The song's own opening is a line at zero, not an untimed one.
                    out.append(gap(at: out.isEmpty ? began : max(1, began)))
                }
                before = max(before, line.words.last?.endMs ?? coming)
                marked = nil
            } else if let at = marked {
                out.append(gap(at: at))
                marked = nil
            }
            out.append(line)
        }
        // The one that closes the lyric.
        if let marked { out.append(gap(at: max(marked, before))) }
        return out
    }

    // MARK: - Word times that came with the lyric

    private enum Given: Equatable {
        case fine, shifted(Int64), otherRecording

        var note: String {
            switch self {
            case .fine: ""
            case .shifted(let by): ", moved the provider's words \(by) ms"
            case .otherRecording: ", the provider's words are for another recording"
            }
        }
    }

    /// How far from the provider's times the words were heard, in order.
    private static func differences(
        _ lines: [LyricLineDto], letters: LyricLetters, words: [[LyricWordFitRec]], sure: [Bool]
    ) -> [Int64] {
        var differences: [Int64] = []
        for (slot, line) in letters.lines.enumerated() where sure[slot] {
            let part = line.background ? lines[line.index].background : lines[line.index]
            guard let part, part.words.count == words[slot].count else { continue }
            for (theirs, ours) in zip(part.words, words[slot]) where ours.confidence > -2 {
                differences.append(ours.startMs - theirs.startMs)
            }
        }
        return differences.sorted()
    }

    /// The one amount the provider's words are off by, when nearly all of those
    /// heard agree on it.
    private static func agreed(_ lines: [LyricLineDto], letters: LyricLetters, by fit: LyricFitRec) -> Int64? {
        let (words, sure) = heard(letters, by: fit)
        let differences = differences(lines, letters: letters, words: words, sure: sure)
        guard differences.count >= 20 else { return nil }
        let middle = differences[differences.count / 2]
        return differences.filter { abs($0 - middle) <= 250 }.count * 10 >= differences.count * 8 ? middle : nil
    }

    /// Whether the provider's word times fit this recording.
    private static func providerTimes(
        _ lines: [LyricLineDto], letters: LyricLetters, words: [[LyricWordFitRec]], sure: [Bool]
    ) -> Given {
        let differences = differences(lines, letters: letters, words: words, sure: sure)
        guard differences.count >= 20 else { return .fine }
        let middle = differences[differences.count / 2]
        let agreeing = differences.filter { abs($0 - middle) <= 250 }.count
        if agreeing * 10 >= differences.count * 6 {
            return abs(middle) >= editionMs ? .shifted(middle) : .fine
        }
        // These are the words heard best. When they hardly ever fall where the
        // provider has them, its times are not this recording's.
        return agreeing * 10 < differences.count * 3 ? .otherRecording : .fine
    }

    private static func copy(_ line: LyricLineDto, by shift: Int64, background: LyricLineDto?) -> LyricLineDto {
        LyricLineDto(
            timeMs: line.timeMs > 0 ? max(1, line.timeMs + shift) : line.timeMs, text: line.text,
            words: line.words.map {
                LyricWordDto(startMs: max(0, $0.startMs + shift), endMs: max(1, $0.endMs + shift), text: $0.text)
            },
            sungUntilMs: line.sungUntilMs.map { KotlinLong(value: max(1, $0.int64Value + shift)) },
            background: background, alignment: line.alignment
        )
    }

    /// A line that kept its given time must not start before one above it that
    /// was heard later: the highlight would run backwards.
    private static func inOrder(_ lines: [LyricLineDto]) -> [LyricLineDto] {
        var next = Int64.max
        return lines.reversed().map { line -> LyricLineDto in
            let start = line.words.first?.startMs ?? line.timeMs
            defer { if start > 0 { next = min(next, max(start, 1)) } }
            guard line.words.isEmpty, line.timeMs > next else { return line }
            return LyricLineDto(
                timeMs: next, text: line.text, words: [], sungUntilMs: line.sungUntilMs,
                background: line.background, alignment: line.alignment
            )
        }.reversed()
    }
}
