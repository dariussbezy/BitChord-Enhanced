import Foundation
import Observation

/// Writes down which functions the processor's time goes to and where the
/// screen stood still, for as long as the listener has it switched on.
///
/// Every running thread is looked at for a second, twice a minute at most. And a few times a second somebody asks the main thread to
/// answer: when it does not in time, what it was doing is noted.
@MainActor
@Observable
final class WorkRecorder {
    static let shared = WorkRecorder()
    static let key = "energy_detailed_recording"

    struct Spot: Identifiable {
        let id: String
        let thread: String
        let path: [String]
        let at: String
        /// Looks in which it was found, by where the listener was.
        var counts: [EnergyMeter.Place: Int] = [:]
        var total: Int { counts.values.reduce(0, +) }
    }

    struct Stall: Identifiable {
        let id = UUID()
        let date: Date
        let milliseconds: Int
        let place: EnergyMeter.Place
        /// The app was coming or going, or another app was over it.
        let leaving: Bool
        let doing: String
    }

    private(set) var spots: [String: Spot] = [:]
    /// How often the threads were looked at, by where the listener was.
    private(set) var looks: [EnergyMeter.Place: Int] = [:]
    private(set) var stalls: [Stall] = []
    var on: Bool {
        didSet {
            guard on != oldValue else { return }
            UserDefaults.standard.set(on, forKey: Self.key)
            UserDefaults.standard.set(Date().timeIntervalSince1970, forKey: Self.sinceKey)
            StallWatch.shared.set(on)
        }
    }
    private static let sinceKey = "energy_detailed_since"
    /// Forgotten, it went on costing battery for good.
    private static let longest: TimeInterval = 3 * 3600
    private static var expired: Bool {
        Date().timeIntervalSince1970 - UserDefaults.standard.double(forKey: sinceKey) > longest
    }

    @ObservationIgnored private var lookedAt = Date.distantPast
    @ObservationIgnored private var looking = false
    private static let keptSpots = 400, keptStalls = 60

    private init() {
        on = UserDefaults.standard.bool(forKey: Self.key) && !Self.expired
        StallWatch.shared.set(on)
    }

    func clear() {
        spots = [:]
        looks = [:]
        stalls = []
    }

    /// Told now and then how busy the app was.
    func note(load: Double, at place: EnergyMeter.Place) {
        // Also a quiet time: what runs all the while music plays adds up.
        if on, Self.expired { on = false }
        guard on, load > 0.04, !looking, Date().timeIntervalSince(lookedAt) > 25 else { return }
        looking = true
        Task {
            let found = await Task.detached(priority: .utility) { hotSpots(times: 50, everyMs: 20, mainOnly: false) }.value
            lookedAt = Date()
            looking = false
            looks[place, default: 0] += Int(found.looks)
            for spot in found.spots {
                let id = ([spot.thread, spot.at] + spot.path).joined(separator: "|")
                spots[id, default: Spot(id: id, thread: spot.thread, path: spot.path, at: spot.at)]
                    .counts[place, default: 0] += Int(spot.count)
            }
            if spots.count > Self.keptSpots {
                spots = Dictionary(uniqueKeysWithValues: spots.sorted { $0.value.total > $1.value.total }.prefix(Self.keptSpots / 2).map { ($0.key, $0.value) })
            }
        }
    }

    func stood(still milliseconds: Int, at place: EnergyMeter.Place, leaving: Bool, doing: String) {
        stalls.append(Stall(date: Date(), milliseconds: milliseconds, place: place, leaving: leaving, doing: doing))
        if stalls.count > Self.keptStalls {
            // The short ones first: a long one is what was felt.
            if let least = stalls.indices.min(by: { stalls[$0].milliseconds < stalls[$1].milliseconds }) { stalls.remove(at: least) }
        }
    }

    /// The app's own functions by their share of the time, whatever system
    /// function they were in at the moment.
    var functions: [(name: String, share: Double)] {
        let all = looks.values.reduce(0, +)
        guard all > 0 else { return [] }
        var counts: [String: Int] = [:]
        for spot in spots.values { counts[spot.path.first ?? spot.at, default: 0] += spot.total }
        return counts.map { ($0.key, Double($0.value) / Double(all)) }.sorted { $0.1 > $1.1 }
    }

    var report: [String] {
        guard on || !spots.isEmpty || !stalls.isEmpty else { return ["detailed recording: off"] }
        let all = looks.values.reduce(0, +)
        var out = ["detailed recording: \(all) looks at the threads (" + looks.map { "\($0.key) \($0.value)" }.sorted().joined(separator: ", ") + ")"]
        for spot in spots.values.sorted(by: { $0.total > $1.total }).prefix(45) {
            let places = spot.counts.sorted { $0.value > $1.value }.map { "\($0.key) \($0.value)" }.joined(separator: " ")
            out.append(String(format: "%5.1f%%  ", all > 0 ? Double(spot.total) * 100 / Double(all) : 0)
                + "\(spot.thread) | \(spot.at) | \(spot.path.joined(separator: " < ")) | \(places)")
        }
        out.append("")
        out.append("the screen stood still \(stalls.count) times")
        let clock = DateFormatter()
        clock.dateFormat = "HH:mm:ss"
        for stall in stalls.sorted(by: { $0.milliseconds > $1.milliseconds }).prefix(30) {
            out.append("\(clock.string(from: stall.date)) \(stall.milliseconds) ms, \(stall.place)\(stall.leaving ? ", coming or going" : "") | \(stall.doing)")
        }
        return out
    }
}

/// Asks the main thread to answer, over and over, from a thread of its own.
private final class StallWatch: @unchecked Sendable {
    static let shared = StallWatch()
    private let lock = NSLock()
    private var on = false
    private var running = false

    func set(_ on: Bool) {
        let starts = lock.withLock { () -> Bool in
            self.on = on
            guard on, !running else { return false }
            running = true
            return true
        }
        guard starts else { return }
        let thread = Thread { [self] in watch() }
        thread.name = "BitChord stall watch"
        thread.qualityOfService = .utility
        thread.start()
    }

    private final class Answer: @unchecked Sendable {
        private let lock = NSLock()
        private var state = (front: true, leaving: false, place: EnergyMeter.Place.library)
        var value: (front: Bool, leaving: Bool, place: EnergyMeter.Place) {
            get { lock.withLock { state } }
            set { lock.withLock { state = newValue } }
        }
    }

    private func watch() {
        let answer = Answer()
        while lock.withLock({ on }) {
            let answered = DispatchSemaphore(value: 0)
            let asked = DispatchTime.now()
            DispatchQueue.main.async {
                MainActor.assumeIsolated { answer.value = EnergyMeter.shared.standing }
                answered.signal()
            }
            if answered.wait(timeout: .now() + .milliseconds(110)) == .timedOut {
                // Suspended together with the app is not standing still.
                let stuck = hotSpots(times: 1, everyMs: 5, mainOnly: true).spots.first
                answered.wait()
                let took = Int((DispatchTime.now().uptimeNanoseconds - asked.uptimeNanoseconds) / 1_000_000)
                let now = answer.value
                if took < 10_000, now.front || now.leaving {
                    let doing = stuck.map { ([$0.at] + $0.path).joined(separator: " < ") } ?? "-"
                    Task { @MainActor in
                        WorkRecorder.shared.stood(still: took, at: now.place, leaving: now.leaving, doing: doing)
                    }
                }
            }
            Thread.sleep(forTimeInterval: answer.value.front ? 0.15 : 3)
        }
        lock.withLock { running = false }
    }
}
