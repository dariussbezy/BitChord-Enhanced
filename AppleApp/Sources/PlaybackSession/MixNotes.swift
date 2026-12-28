import Foundation

/// How the last songs were joined, for the energy report: a mix that sounded
/// wrong is over long before anybody can say what it was made from.
@MainActor
enum MixNotes {
    private static var last: [(pair: String, at: Date, what: String)] = []

    /// The latest plan for a pair stands: it is the one that is played.
    static func note(_ plan: TransitionPlanRec, from outgoing: String, to incoming: String) {
        let pair = "\(outgoing) > \(incoming)"
        last.removeAll { $0.pair == pair }
        let start = plan.transitionEndSeconds - plan.fadeSeconds
        let place = plan.transitionEndSeconds > 0 ? String(format: "from %.1f s", start) : "at the end"
        let why = PlaybackDebugLog.sanitize(plan.reason).prefix(160)
        let shape = String(
            format: " for %.1f s, words until %.1f, next in at %.1f and up by %.1f; ",
            plan.fadeSeconds, plan.outgoingHoldSeconds, plan.cueSeconds, plan.incomingUpSeconds
        )
        last.append((pair, Date(), place + shape + why))
        if last.count > 8 { last.removeFirst(last.count - 8) }
    }

    static var report: [String] {
        let ear = AutomixModelStore.shared.installedPath(.vocals) != nil
        let clock = DateFormatter()
        clock.dateFormat = "HH:mm"
        return ["model that hears voices for mixes: \(ear ? "installed" : "missing")"]
            + last.map { "mix \(clock.string(from: $0.at)): \($0.pair): \($0.what)" }
    }
}
