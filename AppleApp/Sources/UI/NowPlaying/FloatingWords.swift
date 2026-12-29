import Foundation

/// The words of the line in the floating window, lit as they are sung.
///
/// That window is drawn on the processor, and only while something in it moves.
/// So this says how far the light has come in whole pixels, and when it is next
/// worth a picture: twenty times a second inside a word, and not once between
/// two words, in a break or while the song rests.
struct FloatingWords {
    /// Off until it is asked for: it draws about twice as many pictures.
    static let settingKey = "lyrics_window_words"
    /// Seconds between two pictures while a word is sung.
    static let frame = 0.05
    /// How softly the light ends, and in how many steps.
    static let feather: CGFloat = 30
    private static let steps = 6

    /// A word's place in its line, and when it is sung.
    struct Span: Equatable {
        var range: NSRange
        var startMs: Int64
        var endMs: Int64
    }

    /// A word, or as much of it as stands in one row.
    struct Piece {
        var rect: CGRect
        var startMs: Int64
        var endMs: Int64
        var rightToLeft: Bool

        func share(at ms: Int64) -> CGFloat {
            ms >= endMs ? 1 : ms <= startMs ? 0 : CGFloat(ms - startMs) / CGFloat(endMs - startMs)
        }
    }

    private(set) var pieces: [Piece] = []
    var isEmpty: Bool { pieces.isEmpty }

    /// Where each word stands in the line as it is written. Empty when one is
    /// not found there, or has no time: then the line is lit as a whole.
    static func spans(in text: String, words: [(text: String, startMs: Int64, endMs: Int64)]) -> [Span] {
        let line = text as NSString
        var from = 0, out: [Span] = []
        for word in words {
            let said = word.text.trimmingCharacters(in: .whitespacesAndNewlines)
            if said.isEmpty { continue }
            let found = line.range(of: said, options: .caseInsensitive, range: NSRange(location: from, length: line.length - from))
            guard found.location != NSNotFound, word.endMs > 0 || word.startMs > 0 else { return [] }
            out.append(Span(range: found, startMs: word.startMs, endMs: max(word.startMs + 1, word.endMs)))
            from = found.location + found.length
        }
        return out
    }

    /// `rects` are the rows the word stands in: one that goes on in the next is
    /// lit row after row.
    mutating func add(_ span: Span, rects: [CGRect], rightToLeft: Bool) {
        let total = rects.reduce(0) { $0 + $1.width }
        guard total > 0 else { return }
        let lasts = CGFloat(span.endMs - span.startMs)
        var said: CGFloat = 0
        for (index, rect) in rects.enumerated() where rect.width > 0 {
            let start = span.startMs + Int64(lasts * said / total)
            said += rect.width
            let end = index == rects.count - 1 ? span.endMs : span.startMs + Int64(lasts * said / total)
            pieces.append(Piece(rect: rect, startMs: start, endMs: max(start + 1, end), rightToLeft: rightToLeft))
        }
    }

    /// How many pixels are lit. The same twice needs no second picture.
    func reached(at ms: Int64) -> Int {
        pieces.reduce(0) { $0 + Int(($1.rect.width * $1.share(at: ms)).rounded()) }
    }

    /// Seconds of the song until the light moves again; nil when it is through.
    func wait(after ms: Int64) -> Double? {
        if pieces.contains(where: { $0.startMs <= ms && ms < $0.endMs }) { return Self.frame }
        return pieces.lazy.map(\.startMs).filter { $0 > ms }.min().map { max(Self.frame, Double($0 - ms) / 1000) }
    }

    /// What is lit, and how much of the light each part has. Nil for all of it.
    func lit(at ms: Int64) -> [(rect: CGRect, light: CGFloat)]? {
        if pieces.allSatisfy({ ms >= $0.endMs }) { return nil }
        var out: [(rect: CGRect, light: CGFloat)] = []
        for piece in pieces {
            let share = piece.share(at: ms), rect = piece.rect
            if share <= 0 { continue }
            // Letters lean a little out of their own width.
            if share >= 1 { out.append((rect.insetBy(dx: -1, dy: 0), 1)); continue }
            let front = (rect.width + Self.feather) * share - Self.feather
            func part(_ from: CGFloat, _ to: CGFloat, _ light: CGFloat) {
                let low = max(0, from), high = min(rect.width, to)
                // On whole pixels: two parts that share one would leave a line there.
                let left = (piece.rightToLeft ? rect.maxX - high : rect.minX + low).rounded()
                let right = (piece.rightToLeft ? rect.maxX - low : rect.minX + high).rounded()
                guard right > left else { return }
                out.append((CGRect(x: left, y: rect.minY, width: right - left, height: rect.height), light))
            }
            part(-1, front, 1)
            let step = Self.feather / CGFloat(Self.steps)
            for index in 0..<Self.steps {
                part(front + step * CGFloat(index), front + step * CGFloat(index + 1), 1 - (CGFloat(index) + 0.5) / CGFloat(Self.steps))
            }
        }
        return out
    }
}
