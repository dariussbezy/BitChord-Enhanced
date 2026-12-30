import Foundation
import Observation

/// One configured source, as the shared registry describes it.
struct ConfigDocument: Codable, Identifiable, Hashable {
    let id: String
    let kind: String
    let label: String
    let displayName: String
    let baseUrl: String
    var enabled: Bool
    let isComplete: Bool
    let needsServer: Bool
    let canServeLossless: Bool
    let labels: [String]
    var refreshEnabled: Bool? = nil
    var refreshUrl: String? = nil
    var refreshUrlUnavailable: Bool? = nil
    /// The source's proxy route, by name — INHERIT, DIRECT or CUSTOM. Optional
    /// because the shared encoder omits fields still at their default.
    var proxyMode: String? = nil
    var proxyProtocol: String? = nil
    var proxyHost: String? = nil
    var proxyPort: Int? = nil
    var proxyUsername: String? = nil
    /// Whether a proxy password is stored. The password itself never crosses
    /// the bridge; the editor's blank field means "keep what is stored".
    var proxyPasswordSet: Bool? = nil
    var proxyPasswordUnavailable: Bool? = nil
    /// The copies the addon lists, when it lists any, and the one picked. No
    /// pick is the best it has.
    var qualityOptions: [Quality]? = nil
    var pickedQuality: String? = nil

    struct Quality: Codable, Hashable {
        let value: String
        let label: String
    }

    /// Whether what one of them answered is true of the other: a name the
    /// addon gave itself since does not change that.
    func asksTheSame(as other: ConfigDocument) -> Bool {
        id == other.id && kind == other.kind && baseUrl == other.baseUrl && enabled == other.enabled
            && refreshEnabled == other.refreshEnabled && refreshUrl == other.refreshUrl
            && proxyMode == other.proxyMode && proxyProtocol == other.proxyProtocol && proxyHost == other.proxyHost
            && proxyPort == other.proxyPort && proxyUsername == other.proxyUsername && proxyPasswordSet == other.proxyPasswordSet
    }

    /// A blank addon, for the "Add" row.
    static func newAddon() -> ConfigDocument {
        ConfigDocument(
            id: "", kind: "ADDON", label: "", displayName: "Addon",
            baseUrl: "", enabled: true, isComplete: false,
            needsServer: true, canServeLossless: true, labels: []
        )
    }
}

/// What a source did for one song.
struct SourceTale: Equatable {
    let outcome: String
    let title: String
    let detail: String

    var works: Bool { outcome == "FOUND" }

    var text: String {
        let end = detail.isEmpty ? "" : " · " + String(localized: String.LocalizationValue(detail))
        switch outcome {
        case "FOUND": return String(localized: "Works: “\(title)”") + end
        case "COMPRESSED": return String(localized: "Has “\(title)” only compressed") + end
        case "NOT_THERE": return String(localized: "Doesn’t have “\(title)”")
        case "OTHER_LENGTH": return String(localized: "Has “\(title)” only in another length") + end
        case "NO_AUDIO" where detail == "HTTP 404": return String(localized: "Lists “\(title)”, but its server has no file for it")
        case "NO_AUDIO": return String(localized: "Has “\(title)”, but gave no audio") + end
        case "UNREADABLE": return String(localized: "Its file for “\(title)” could not be read")
        default: return String(localized: "Gave no answer for “\(title)”") + end
        }
    }
}

struct SourceHealthSnapshot {
    var name: String
    var detail: String
    var checkedAt: Date = Date()
}

/// View lifetime is shorter than registry lifetime. Keep the last valid list in
/// memory, including secrets, without writing an extra plaintext URL cache.
@Observable @MainActor final class SourceListState {
    static let shared = SourceListState()
    private(set) var configs: [ConfigDocument] = []
    private(set) var health: [String: SourceHealthSnapshot] = [:]
    private(set) var probing = Set<String>()
    /// What each did for the last song it was asked for, by its id.
    private(set) var activity: [String: [SourceTale]] = [:]
    private(set) var trying: String?
    private(set) var hasLoaded = false
    private(set) var loading = false
    private(set) var loadError: String?
    private(set) var changing: String?
    private var revision: UInt64 = 0
    private var probeRevision: UInt64 = 0
    private var probes: [String: Probe] = [:]

    struct Probe {
        let revision: UInt64
        let config: ConfigDocument
    }

    func beginLoad() -> UInt64 {
        revision &+= 1
        loading = true
        loadError = nil
        return revision
    }

    func cancelLoad(_ revision: UInt64) {
        if revision == self.revision { loading = false }
    }

    @discardableResult
    func finishLoad(_ document: String?, revision: UInt64) -> Bool {
        guard revision == self.revision else { return false }
        loading = false
        guard let document, let bytes = document.data(using: .utf8),
              let listing = try? JSONDecoder().decode(Listing.self, from: bytes),
              Set(listing.sources.map(\.id)).count == listing.sources.count,
              listing.sources.allSatisfy({ !$0.id.isEmpty }) else {
            loadError = configs.isEmpty ? String(localized: "Sources could not be loaded. Try again.") : String(localized: "Sources could not be refreshed. Showing the last loaded list.")
            return false
        }
        let previous = Dictionary(uniqueKeysWithValues: configs.map { ($0.id, $0) })
        configs = listing.sources
        hasLoaded = true
        for (id, probe) in Array(probes) where !configs.contains(probe.config) {
            probes[id] = nil
            probing.remove(id)
        }
        health = health.filter { id, _ in configs.contains { $0.id == id && previous[id]?.asksTheSame(as: $0) == true } }
        return true
    }

    func beginProbe(_ config: ConfigDocument) -> Probe? {
        guard config.enabled, config.isComplete, config.needsServer,
              configs.contains(config), !probing.contains(config.id) else { return nil }
        probeRevision &+= 1
        let probe = Probe(revision: probeRevision, config: config)
        probes[config.id] = probe
        probing.insert(config.id)
        return probe
    }

    func finishProbe(_ probe: Probe, result: SourceHealthSnapshot?) {
        let id = probe.config.id
        guard probes[id]?.revision == probe.revision else { return }
        probes[id] = nil
        probing.remove(id)
        guard configs.contains(probe.config), let result else { return }
        health[id] = result
    }

    func refreshActivity(_ told: (String) -> [String]) {
        for config in configs where config.kind == "ADDON" && trying != config.id {
            let last = told(config.id)
            guard last.count == 3 else { continue }
            let tale = SourceTale(outcome: last[0], title: last[1], detail: last[2])
            // A trial told two of them, and its second is the last one noted.
            if activity[config.id]?.contains(tale) != true { activity[config.id] = [tale] }
        }
    }

    func beginTrial(_ id: String) -> Bool {
        guard trying == nil else { return false }
        trying = id
        activity[id] = nil
        return true
    }

    func finishTrial(_ id: String, _ tales: [SourceTale]) {
        trying = nil
        activity[id] = tales
    }

    func beginChange(_ id: String) -> Bool {
        guard changing == nil else { return false }
        changing = id
        return true
    }

    func finishChange() { changing = nil }

    func acceptEnabled(_ id: String, _ enabled: Bool) {
        guard let index = configs.firstIndex(where: { $0.id == id }) else { return }
        configs[index].enabled = enabled
        probes[id] = nil
        probing.remove(id)
        health[id] = nil
    }

    func acceptRemoved(_ id: String) {
        configs.removeAll { $0.id == id }
        health[id] = nil
        probes[id] = nil
        probing.remove(id)
    }

    func acceptOrder(_ ids: [String]) {
        let positions = Dictionary(uniqueKeysWithValues: ids.enumerated().map { ($1, $0) })
        let addons = configs.filter { $0.kind == "ADDON" }.sorted { positions[$0.id, default: Int.max] < positions[$1.id, default: Int.max] }
        configs = addons + configs.filter { $0.kind != "ADDON" }
    }

    private struct Listing: Decodable { let sources: [ConfigDocument] }
}
