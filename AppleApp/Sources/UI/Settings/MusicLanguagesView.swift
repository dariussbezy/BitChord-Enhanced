import SwiftUI

/// Which languages the listener hears music in, for the order of a search.
struct MusicLanguagesView: View {
    @State private var chosen = MusicLanguages.chosen
    @State private var search = ""

    private var rest: [String] {
        let own = MusicLanguages.native
        return MusicLanguages.known.filter { !own.contains($0) }
            .sorted { MusicLanguages.name($0).localizedCaseInsensitiveCompare(MusicLanguages.name($1)) == .orderedAscending }
    }

    var body: some View {
        List {
            section(MusicLanguages.native, title: "Yours", foot: "Songs in the languages you pick come up a little higher when you search. Pick none to leave the order as it is.")
            section(rest, title: "More Languages")
        }
        .searchable(text: $search)
        .navigationTitle("Music Languages")
        #if os(iOS)
        .navigationBarTitleDisplayMode(.inline)
        #endif
        .sensoryFeedback(.selection, trigger: chosen)
    }

    @ViewBuilder
    private func section(_ codes: [String], title: LocalizedStringKey, foot: LocalizedStringKey? = nil) -> some View {
        let shown = codes.filter { matches($0) }
        if !shown.isEmpty {
            Section {
                ForEach(shown, id: \.self) { row($0) }
            } header: {
                Text(title)
            } footer: {
                if let foot { Text(foot) }
            }
        }
    }

    private func matches(_ code: String) -> Bool {
        search.isEmpty || MusicLanguages.name(code).localizedStandardContains(search)
            || (Locale.current.localizedString(forLanguageCode: code)?.localizedStandardContains(search) ?? false)
    }

    private func row(_ code: String) -> some View {
        let on = chosen.contains(code)
        return Button {
            if on { chosen.removeAll { $0 == code } } else { chosen.append(code) }
            MusicLanguages.chosen = chosen
        } label: {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text(verbatim: MusicLanguages.name(code))
                    if let here = Locale.current.localizedString(forLanguageCode: code),
                       here.localizedCaseInsensitiveCompare(MusicLanguages.name(code)) != .orderedSame {
                        Text(verbatim: here).font(.footnote).foregroundStyle(.secondary)
                    }
                }
                Spacer()
                if on { Image(systemName: "checkmark").fontWeight(.semibold).foregroundStyle(.tint) }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(on ? .isSelected : [])
    }
}
