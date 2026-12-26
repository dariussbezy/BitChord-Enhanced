import Foundation

/// A sheet of drawn words, one byte a pixel for how much ink is there, and what
/// is made of a word cut out of it.
///
/// The words of a line used to be drawn five times over, each time with the
/// shadow blurred by the processor at full size, on the thread that moves the
/// screen: a quarter of a second for every line of the song on a warm phone.
/// They are drawn once now, plain, and the shadow and the glow of each word are
/// worked out here on a picture as coarse as they are soft.
struct LyricInk {
    let width: Int
    let height: Int
    var bytes: [UInt8]

    init(width: Int, height: Int, bytes: [UInt8]) {
        precondition(bytes.count == width * height)
        (self.width, self.height, self.bytes) = (width, height, bytes)
    }

    /// A piece in whole pixels, measured from the top left.
    struct Area: Equatable {
        var x: Int, y: Int, width: Int, height: Int
    }

    /// The first column with ink in it between the rows of `band`. What is only
    /// the soft edge of a letter does not count.
    func firstInk(rows band: Range<Int>) -> Int? {
        var first = width
        bytes.withUnsafeBufferPointer { ink in
            for y in band.clamped(to: 0..<height) {
                let line = y * width
                for x in 0..<first where ink[line + x] > 140 {
                    first = x
                    break
                }
            }
        }
        return first < width ? first : nil
    }

    /// The word in `area` in white, over its shadow, as pixels for the screen:
    /// blue, green, red and alpha, multiplied.
    func word(in area: Area, shadow: Double, radius: Double, drop: Double, scale: Int) -> [UInt8] {
        let count = area.width * area.height
        var out = [UInt8](repeating: 0, count: count * 4)
        let soft = shadow > 0 && radius > 0 ? Soft(self, area: area, sigma: radius, scale: scale) : nil
        let strength = Float(shadow), fall = Float(drop)
        bytes.withUnsafeBufferPointer { ink in
            out.withUnsafeMutableBufferPointer { out in
                for y in 0..<area.height {
                    let from = (area.y + y) * width + area.x
                    for x in 0..<area.width {
                        let a = inside(x, y, area) ? Float(ink[from + x]) : 0
                        var alpha = a
                        if let soft {
                            alpha += soft.at(Float(x), Float(y) - fall * Float(scale)) * strength * (1 - a / 255)
                        }
                        let at = (y * area.width + x) * 4, white = UInt8(a)
                        out[at] = white
                        out[at + 1] = white
                        out[at + 2] = white
                        out[at + 3] = UInt8(min(255, max(a, alpha.rounded())))
                    }
                }
            }
        }
        return out
    }

    /// The glow of the word in `area`: its ink, spread.
    func glow(in area: Area, radius: Double, scale: Int) -> [UInt8] {
        let soft = Soft(self, area: area, sigma: radius, scale: scale)
        var out = [UInt8](repeating: 0, count: area.width * area.height * 4)
        out.withUnsafeMutableBufferPointer { out in
            for y in 0..<area.height {
                for x in 0..<area.width {
                    let light = UInt8(min(255, max(0, soft.at(Float(x), Float(y)).rounded())))
                    let at = (y * area.width + x) * 4
                    for part in 0..<4 { out[at + part] = light }
                }
            }
        }
        return out
    }

    private func inside(_ x: Int, _ y: Int, _ area: Area) -> Bool {
        let px = area.x + x, py = area.y + y
        return px >= 0 && py >= 0 && px < width && py < height
    }

    /// The ink of an area blurred, on a picture of one cell a point.
    private struct Soft {
        let columns: Int, rows: Int, cell: Float
        var values: [Float]

        init(_ ink: LyricInk, area: Area, sigma: Double, scale: Int) {
            let size = max(1, scale)
            let columns = (area.width + size - 1) / size, rows = (area.height + size - 1) / size
            var values = [Float](repeating: 0, count: columns * rows)
            ink.bytes.withUnsafeBufferPointer { bytes in
                for y in max(0, -area.y)..<max(max(0, -area.y), min(area.height, ink.height - area.y)) {
                    let from = (area.y + y) * ink.width + area.x, row = (y / size) * columns
                    for x in max(0, -area.x)..<max(max(0, -area.x), min(area.width, ink.width - area.x)) {
                        values[row + x / size] += Float(bytes[from + x])
                    }
                }
            }
            let share = 1 / Float(size * size)
            for index in values.indices { values[index] *= share }
            // Three plain averages are a bell curve to the eye.
            for reach in Self.reaches(sigma) {
                Self.average(&values, lines: rows, length: columns, step: 1, next: columns, reach: reach)
                Self.average(&values, lines: columns, length: rows, step: columns, next: 1, reach: reach)
            }
            (self.columns, self.rows, self.cell, self.values) = (columns, rows, Float(size), values)
        }

        /// How far each of the three averages reaches to either side.
        static func reaches(_ sigma: Double) -> [Int] {
            let ideal = (12 * sigma * sigma / 3 + 1).squareRoot()
            var low = Int(ideal.rounded(.down))
            if low % 2 == 0 { low -= 1 }
            low = max(1, low)
            let part = Double(low)
            let few = Int(((12 * sigma * sigma - 3 * part * part - 12 * part - 9) / (-4 * part - 4)).rounded())
            return (0..<3).map { (($0 < few ? low : low + 2) - 1) / 2 }
        }

        private static func average(_ values: inout [Float], lines: Int, length: Int, step: Int, next: Int, reach: Int) {
            guard reach > 0, length > 0 else { return }
            let share = 1 / Float(reach * 2 + 1)
            var line = [Float](repeating: 0, count: length)
            for number in 0..<lines {
                let start = number * next
                for index in 0..<length { line[index] = values[start + index * step] }
                var sum: Float = 0
                for index in 0..<min(reach, length) { sum += line[index] }
                for index in 0..<length {
                    if index + reach < length { sum += line[index + reach] }
                    if index - reach - 1 >= 0 { sum -= line[index - reach - 1] }
                    values[start + index * step] = max(0, sum * share)
                }
            }
        }

        /// Between the cells, by how near each is.
        func at(_ x: Float, _ y: Float) -> Float {
            let u = (x + 0.5) / cell - 0.5, v = (y + 0.5) / cell - 0.5
            let left = u.rounded(.down), top = v.rounded(.down)
            let across = u - left, down = v - top
            func value(_ column: Int, _ row: Int) -> Float {
                column >= 0 && row >= 0 && column < columns && row < rows ? values[row * columns + column] : 0
            }
            let i = Int(left), j = Int(top)
            return (value(i, j) * (1 - across) + value(i + 1, j) * across) * (1 - down)
                + (value(i, j + 1) * (1 - across) + value(i + 1, j + 1) * across) * down
        }
    }
}
