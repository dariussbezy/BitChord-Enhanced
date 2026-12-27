import Foundation

extension Sequence where Element == UInt8 {
    /// Two letters a byte. File names are made of these, one for every cover
    /// and page looked up, and `String(format:)` took longer over them than the
    /// digest itself.
    var hex: String {
        let letters = Array("0123456789abcdef".utf8)
        var out: [UInt8] = []
        out.reserveCapacity(underestimatedCount * 2)
        for byte in self {
            out.append(letters[Int(byte >> 4)])
            out.append(letters[Int(byte & 15)])
        }
        return String(decoding: out, as: UTF8.self)
    }
}

/// The part of a cover's address that says its size, as in `w544-h544`. Every
/// row of every list asks for it each time it is drawn, so it is looked for by
/// hand and not by a regular expression.
enum CoverAddress {
    /// The first `w\d+-h\d+`, and what it names.
    static func size(in url: String) -> (range: Range<String.Index>, width: Int, height: Int)? {
        let text = url.utf8
        let w = UInt8(ascii: "w"), dash = UInt8(ascii: "-"), h = UInt8(ascii: "h")
        func digits(from start: String.Index) -> (end: String.Index, value: Int)? {
            var at = start, value = 0
            while at < text.endIndex, case let digit = text[at], digit >= 48, digit <= 57 {
                value = min(1_000_000, value * 10 + Int(digit - 48))
                at = text.index(after: at)
            }
            return at == start ? nil : (at, value)
        }
        var from = text.startIndex
        while let start = text[from...].firstIndex(of: w) {
            from = text.index(after: start)
            guard let width = digits(from: from), width.end < text.endIndex, text[width.end] == dash else { continue }
            let mark = text.index(after: width.end)
            guard mark < text.endIndex, text[mark] == h, let height = digits(from: text.index(after: mark)) else { continue }
            return (start..<height.end, width.value, height.value)
        }
        return nil
    }

    /// The same cover with `size` in place of its own.
    static func with(_ size: String, in url: String) -> String {
        guard let found = Self.size(in: url) else { return url }
        return url.replacingCharacters(in: found.range, with: size)
    }
}
