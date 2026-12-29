import Foundation
import Observation

/// The services in the cloud that lyrics can be written with, by a key of the
/// listener's own. What is sent to them and read from their answers is in the
/// engine; here is who they are and where the keys live, which is the Keychain
/// of this device and nowhere else.
@MainActor
@Observable
final class AiKeys {
    static let shared = AiKeys()

    private var kept: [AiKind: String]

    private init() {
        kept = AiKind.everyone.reduce(into: [:]) { all, kind in
            if let key = Keychain.get(kind.account), !key.isEmpty { all[kind] = key }
        }
    }

    func key(_ kind: AiKind) -> String { kept[kind] ?? "" }
    func has(_ kind: AiKind) -> Bool { kept[kind] != nil }

    func set(_ kind: AiKind, _ key: String) {
        let key = key.filter { !$0.isWhitespace && !$0.isNewline }
        guard key != self.key(kind) else { return }
        if key.isEmpty { Keychain.clear(kind.account) } else { Keychain.put(kind.account, key) }
        kept[kind] = key.isEmpty ? nil : key
        LyricWriting.shared.keysChanged()
    }

    func service(_ kind: AiKind) -> AiService? { kept[kind].map { AiService(kind: kind, key: $0) } }

    /// Asks the service whether it takes the key. Costs nothing.
    static func check(_ service: AiService) async -> AiError? {
        await offTheMainThread {
            do { try tryAiKey(service: service); return nil } catch { return error as? AiError ?? AiError.Failed(why: error.localizedDescription) }
        }
    }

    /// The engine waits for an answer on the thread it is called on, and the ones
    /// Swift has for its tasks are few.
    nonisolated static func offTheMainThread<T: Sendable>(_ work: @escaping @Sendable () -> T) async -> T {
        await withCheckedContinuation { done in
            DispatchQueue.global(qos: .userInitiated).async { done.resume(returning: work()) }
        }
    }
}

extension AiKind {
    static let everyone: [AiKind] = [.gemini, .groq, .openAi, .claude]

    var id: String {
        switch self {
        case .gemini: "gemini"
        case .groq: "groq"
        case .openAi: "openai"
        case .claude: "claude"
        }
    }

    init?(id: String) {
        guard let kind = Self.everyone.first(where: { $0.id == id }) else { return nil }
        self = kind
    }

    fileprivate var account: String { "ai_key_" + id }

    /// Claude reads and does not listen.
    var hears: Bool { self != .claude }

    var name: String {
        switch self {
        case .gemini: "Gemini"
        case .groq: "Groq"
        case .openAi: "ChatGPT"
        case .claude: "Claude"
        }
    }

    var keyPage: URL {
        switch self {
        case .gemini: URL(string: "https://aistudio.google.com/apikey")!
        case .groq: URL(string: "https://console.groq.com/keys")!
        case .openAi: URL(string: "https://platform.openai.com/api-keys")!
        case .claude: URL(string: "https://platform.claude.com/settings/keys")!
        }
    }

    var about: String {
        switch self {
        case .gemini:
            String(localized: "Google’s models listen to the song twice: once to write it down and once to put right what was misheard. There is a free tier, on which Google may use what is sent to improve its products.")
        case .groq:
            String(localized: "Runs OpenAI’s Whisper, which hears most languages, in seconds. There is a free tier.")
        case .openAi:
            String(localized: "OpenAI’s models. An API key is billed separately from a ChatGPT subscription.")
        case .claude:
            String(localized: "Claude can’t listen to music. It reads what another service wrote and puts misheard words right. An API key is billed separately from a Claude subscription.")
        }
    }
}

extension AiError {
    /// It would be the same for the next song.
    var lasts: Bool {
        switch self {
        case .Key, .Limit: true
        default: false
        }
    }

    /// What went wrong, for the listener.
    func said(by kind: AiKind) -> String {
        switch self {
        case .Key: String(localized: "\(kind.name) doesn’t accept the key.")
        case .Limit(let why):
            String(localized: "\(kind.name) has reached its limit for now, or the account has no credit left.") + Self.detail(why)
        case .Refused: String(localized: "\(kind.name) wouldn’t write this song down.")
        case .Unreachable: String(localized: "\(kind.name) can’t be reached.")
        case .Failed(let why): String(localized: "\(kind.name) couldn’t write this song down.") + Self.detail(why)
        }
    }

    private static func detail(_ why: String) -> String { why.isEmpty ? "" : "\n" + why }
}
