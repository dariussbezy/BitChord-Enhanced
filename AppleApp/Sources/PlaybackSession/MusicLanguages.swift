import Foundation
import NaturalLanguage

/// The languages the listener hears music in. A search puts songs in them a
/// little higher than the service did, and never far: it knows better what was
/// meant, and only not who asks.
enum MusicLanguages {
    private static let key = "music_languages"
    /// How many places a song may climb.
    static let climb = 3

    /// Languages a title can be told to be in, by their codes.
    static let known: [String] = [
        "ar", "bg", "ca", "cs", "da", "de", "el", "en", "es", "fa", "fi", "fr", "he", "hi", "hr", "hu", "id", "is", "it",
        "ja", "ko", "ms", "nl", "no", "pl", "pt", "ro", "ru", "sk", "sv", "ta", "te", "th", "tr", "uk", "ur", "vi", "zh",
    ]

    /// Until something is chosen: what is spoken where the phone is from, and
    /// the languages it is set to. Many have theirs in English and listen to
    /// something else.
    static var native: [String] {
        var codes: [String] = []
        if let region = Locale.current.region?.identifier {
            codes.append(code(Locale.Language(identifier: "und-\(region)").maximalIdentifier))
        }
        codes += Locale.preferredLanguages.prefix(3).map(code)
        var seen = Set<String>()
        let all = codes.filter { known.contains($0) && seen.insert($0).inserted }
        // Nearly everything is in English: as one of several it says nothing.
        let own = all.filter { $0 != "en" }
        return own.isEmpty ? all : own
    }

    static var chosen: [String] {
        get {
            guard let kept = UserDefaults.standard.string(forKey: key) else { return native }
            return kept.split(separator: ",").map(String.init).filter(known.contains)
        }
        set { UserDefaults.standard.set(newValue.joined(separator: ","), forKey: key) }
    }

    /// "ro_Latn_RO" and "ro-RO" are both "ro".
    private static func code(_ identifier: String) -> String {
        let first = identifier.split(whereSeparator: { $0 == "-" || $0 == "_" }).first.map { $0.lowercased() } ?? ""
        return first == "nb" || first == "nn" ? "no" : first
    }

    static func name(_ code: String) -> String {
        let locale = Locale(identifier: code)
        return locale.localizedString(forLanguageCode: code)?.capitalized(with: locale) ?? code
    }

    /// The rows of a search with the listener's songs a little higher.
    static func lifted(_ hits: [SearchHitDTO], for term: String) async -> [SearchHitDTO] {
        let wanted = Set(chosen)
        guard !wanted.isEmpty, hits.count > 2 else { return hits }
        // Three words say little about a language. All of an artist's songs that
        // were found say more, and an artist mostly sings in one.
        var titles: [String: [String]] = [:]
        for hit in hits where hit.isTrack { titles[hit.resolvedArtist, default: []].append(words(of: hit.title)) }
        let artists = titles.filter { !$0.key.isEmpty && Set($0.value).count > 1 }.mapValues { isIn(wanted, $0.joined(separator: ". ")) }
        let asked = plain(term)
        return lift(hits, by: climb, movable: { $0.isTrack && !$0.isTopResult }) { hit in
            // What was typed by name is not passed by anything.
            asked == plain(hit.title) || asked == plain(hit.title + hit.resolvedArtist) || asked == plain(hit.resolvedArtist + hit.title)
                || artists[hit.resolvedArtist] ?? isIn(wanted, words(of: hit.title))
        }
    }

    /// Moves the rows that are `favoured` up by `places` at most, past others
    /// only. Everyone else keeps their order, and rows that are not `movable`
    /// their place.
    static func lift<Row>(_ rows: [Row], by places: Int, movable: (Row) -> Bool, favoured: (Row) -> Bool) -> [Row] {
        let slots = rows.indices.filter { movable(rows[$0]) }
        let order = slots.enumerated().map { place, slot in
            (slot: slot, key: Double(place) - (favoured(rows[slot]) ? Double(places) + 0.5 : 0), place: place)
        }.sorted { ($0.key, $0.place) < ($1.key, $1.place) }
        var out = rows
        for (slot, from) in zip(slots, order) { out[slot] = rows[from.slot] }
        return out
    }

    private static func isIn(_ wanted: Set<String>, _ text: String) -> Bool {
        guard text.filter(\.isLetter).count >= 5 else { return false }
        let recognizer = NLLanguageRecognizer()
        // Between these and English, and not the forty others three words could
        // be in as well.
        let share = 0.6 / Double(wanted.count)
        var hints: [NLLanguage: Double] = [.english: 0.35]
        for code in wanted { for language in languages(code) { hints[language] = share } }
        recognizer.languageHints = hints
        recognizer.processString(text)
        guard let best = recognizer.languageHypotheses(withMaximum: 1).first, best.value >= 0.6 else { return false }
        return wanted.contains(code(best.key.rawValue))
    }

    private static func languages(_ code: String) -> [NLLanguage] {
        switch code {
        case "zh": [.simplifiedChinese, .traditionalChinese]
        case "no": [.norwegian]
        default: [NLLanguage(rawValue: code)]
        }
    }

    /// A title without what is in every language's: "(Official Video)", "feat.".
    static func words(of title: String) -> String {
        title
            .replacingOccurrences(of: #"[\(\[][^\)\]]*[\)\]]"#, with: " ", options: .regularExpression)
            .replacingOccurrences(
                of: #"(?i)\b(official|video|audio|lyrics?|music|remix|remaster(ed)?|live|hd|4k|feat|ft|prod|by)\b\.?"#,
                with: " ", options: .regularExpression
            )
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    static func plain(_ text: String) -> String {
        text.folding(options: [.caseInsensitive, .diacriticInsensitive], locale: nil).lowercased().filter { $0.isLetter || $0.isNumber }
    }
}
