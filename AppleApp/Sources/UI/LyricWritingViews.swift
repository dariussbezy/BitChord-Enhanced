import BitChordShared
import SwiftUI

/// Under "No lyrics for this track": writes them from the song, or offers what
/// that takes.
struct LyricWritingOffer: View {
    @Environment(PlaybackController.self) private var controller
    @State private var showsSettings = false

    var body: some View {
        let writing = LyricWriting.shared
        VStack(spacing: 10) {
            switch writing.state(for: controller.current?.id) {
            case .writing(let done):
                ProgressView(value: done)
                    .tint(.white)
                    .frame(width: 180)
                Text("Listening to the song… \(done.formatted(.percent.precision(.fractionLength(0))))")
                    .font(.footnote)
                    .monospacedDigit()
                    .foregroundStyle(.white.opacity(0.6))
                button("Stop") { writing.stop() }
            case .nothingSung:
                Text("Nobody was heard singing.").font(.footnote).foregroundStyle(.white.opacity(0.6))
            case .failed(let why):
                Text(why).font(.footnote).foregroundStyle(.white.opacity(0.6)).multilineTextAlignment(.center)
                start
            case .idle:
                start
            }
        }
        .sheet(isPresented: $showsSettings) {
            NavigationStack {
                LyricWritingView()
                    .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { showsSettings = false } } }
            }
            .environment(\.colorScheme, .dark)
        }
    }

    private var start: some View {
        button("Write Them from the Song") {
            guard let entry = controller.current else { return }
            if LyricWriting.Size.chosen.ready { LyricWriting.shared.write(entry, controller: controller) } else { showsSettings = true }
        }
    }

    private func button(_ title: LocalizedStringKey, _ act: @escaping () -> Void) -> some View {
        Button(action: act) {
            Text(title)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(.white)
                .padding(.horizontal, 18)
                .frame(minHeight: 36)
                .artworkGlass(in: Capsule(), interactive: true)
                .contentShape(.capsule)
        }
        .buttonStyle(.plain)
    }
}

/// The same in the sheet of lyrics sources, with a way to put a word right.
struct LyricWritingSection: View {
    @Environment(PlaybackController.self) private var controller
    @State private var corrects = false

    var body: some View {
        if let entry = controller.current {
            let writing = LyricWriting.shared
            let written = WrittenLyrics.shared.song(entry.id)
            Section {
                if written != nil, controller.lyricsSourceLabel != WrittenLyrics.label {
                    Button("Use the One Written Here") { controller.selectLyricsProvider(named: WrittenLyrics.label) }
                }
                if written != nil { Button("Correct the Words…") { corrects = true } }
                switch writing.state(for: entry.id) {
                case .writing(let done):
                    ProgressView(value: done) { Text("Listening to the song…").font(.footnote) }
                    Button("Stop", role: .cancel) { writing.stop() }
                default:
                    if LyricWriting.Size.chosen.ready {
                        Button(written == nil ? "Write Lyrics from the Song" : "Write Them Again") {
                            WrittenLyrics.shared.remove(entry.id)
                            writing.write(entry, controller: controller)
                        }
                    } else {
                        NavigationLink("Write Lyrics from the Song") { LyricWritingView() }
                    }
                }
            } footer: {
                Text("Written on this device, with a mistake here and there.")
            }
            .sheet(isPresented: $corrects) {
                if let written { LyricCorrections(song: written, entry: entry) }
            }
        }
    }
}

/// Settings ▸ Lyrics ▸ Write Missing Lyrics.
struct LyricWritingView: View {
    @AppStorage(LyricWriting.automaticKey) private var automatic = false
    @AppStorage(LyricWriting.sizeKey) private var size = LyricWriting.Size.chosen.rawValue
    private let store = AutomixModelStore.shared

    static var summary: String {
        guard LyricWriting.Size.chosen.ready else { return String(localized: "Not Installed") }
        return UserDefaults.standard.bool(forKey: LyricWriting.automaticKey) ? String(localized: "On") : String(localized: "When Asked")
    }

    private var chosen: LyricWriting.Size { LyricWriting.Size(rawValue: size) ?? .usual }

    var body: some View {
        Form {
            Section {
                Picker("Quality", selection: $size) {
                    ForEach(LyricWriting.Size.allCases) { size in
                        Text(verbatim: "\(size.title) · \(AutomixModelStore.bytes(ModelDownload(ids: size.models).totalBytes))").tag(size.rawValue)
                    }
                }
                .pickerStyle(.inline)
                .labelsHidden()
                ModelDownloadRows(download: ModelDownload(ids: chosen.models))
            } footer: {
                Text("Listens to a song nobody has the lyrics of, and writes down what is sung, a second voice under the line it answers. The larger one gets about one word in six wrong, the smaller about one in four, more in a dense mix or a rarer language. You can put them right afterwards, under Lyrics Source.")
            }
            Section {
                Toggle("Write Them without Asking", isOn: $automatic).disabled(!chosen.ready)
            } footer: {
                Text("Off, there is a button where the lyrics would be. A song takes a minute or so of work for the processor, once.")
            }
            let songs = WrittenLyrics.shared.all()
            if !songs.isEmpty {
                Section("Written Here") {
                    ForEach(songs) { song in
                        HStack(spacing: 12) {
                            ArtworkView(url: song.art, data: nil, side: 40).clipShape(RoundedRectangle(cornerRadius: 6))
                            VStack(alignment: .leading, spacing: 2) {
                                Text(song.title).lineLimit(1)
                                Text(song.artist).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                            }
                            Spacer(minLength: 8)
                            Button("Delete", systemImage: "trash", role: .destructive) { WrittenLyrics.shared.remove(song.id) }
                                .labelStyle(.iconOnly)
                                .buttonStyle(.borderless)
                                .foregroundStyle(.red)
                        }
                    }
                }
            }
        }
        .formStyle(.grouped)
        .navigationTitle("Write Missing Lyrics")
        #if os(iOS)
        .navigationBarTitleDisplayMode(.inline)
        #endif
        .animation(.default, value: size)
        .task { await store.refresh() }
    }
}

/// A line to a row. A line can be given to the second voice, which puts it
/// under the one before it.
struct LyricCorrections: View {
    @Environment(PlaybackController.self) private var controller
    @Environment(\.dismiss) private var dismiss
    let song: WrittenLyrics.Song
    let entry: QueueEntry
    @State private var lines: [WrittenLyrics.Line]

    init(song: WrittenLyrics.Song, entry: QueueEntry) {
        self.song = song
        self.entry = entry
        _lines = State(initialValue: song.lines)
    }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    ForEach($lines) { $line in
                        HStack(spacing: 12) {
                            Button(time(line.startMs)) { controller.seek(to: Double(line.startMs) / 1000) }
                                .font(.caption.monospacedDigit())
                                .buttonStyle(.borderless)
                                .frame(width: 40, alignment: .leading)
                            TextField("Words", text: $line.text, axis: .vertical)
                        }
                        .swipeActions(edge: .leading) {
                            Button("Second Voice", systemImage: "person.2") { answer(line.id) }.tint(.indigo)
                        }
                    }
                    .onDelete { lines.remove(atOffsets: $0) }
                } footer: {
                    Text("What stands in brackets is drawn as the second voice, under its line. Swipe a line to the right to put it there. A tap on the time plays the line.")
                }
            }
            .navigationTitle("Correct the Words")
            #if os(iOS)
            .navigationBarTitleDisplayMode(.inline)
            #endif
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") { save() }.fontWeight(.semibold).disabled(lines == song.lines)
                }
            }
        }
        #if os(macOS)
        .frame(minWidth: 480, minHeight: 560)
        #endif
    }

    private func time(_ ms: Int64) -> String { String(format: "%d:%02d", ms / 60_000, ms / 1000 % 60) }

    private func answer(_ id: UUID) {
        guard let at = lines.firstIndex(where: { $0.id == id }), at > 0 else { return }
        let line = lines[at]
        let words = line.text.trimmingCharacters(in: CharacterSet(charactersIn: "() ").union(.whitespaces))
        withAnimation {
            lines[at - 1].text += " (\(words))"
            lines[at - 1].endMs = max(lines[at - 1].endMs, line.endMs)
            lines.remove(at: at)
        }
    }

    private func save() {
        var song = song
        song.lines = lines.filter { !$0.text.trimmingCharacters(in: .whitespaces).isEmpty }
        song.date = Date()
        WrittenLyrics.shared.keep(song)
        controller.writtenLyricsChanged(for: entry)
        dismiss()
    }
}
