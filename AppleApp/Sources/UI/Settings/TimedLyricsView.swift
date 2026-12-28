import SwiftUI

/// The songs whose words were timed on this device, to be let go one by one.
struct TimedLyricsView: View {
    @State private var songs: [LyricsAlignmentCache.SavedSong] = []
    @State private var names: [String: ListeningStore.Track] = [:]
    @State private var loading = true
    @State private var confirmClear = false
    @State private var search = ""

    var body: some View {
        Group {
            if loading {
                ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if songs.isEmpty {
                ContentUnavailableView(
                    "No Timed Lyrics", systemImage: "quote.bubble",
                    description: Text("Songs show up here once Word Timing has listened to them.")
                )
            } else {
                list
            }
        }
        .navigationTitle("Timed Lyrics")
        #if os(iOS)
        .navigationBarTitleDisplayMode(.inline)
        #endif
        .toolbar {
            if !songs.isEmpty {
                ToolbarItem(placement: .primaryAction) {
                    Button("Clear All", role: .destructive) { confirmClear = true }
                }
            }
        }
        .confirmationDialog("Delete all timed lyrics?", isPresented: $confirmClear, titleVisibility: .visible) {
            Button("Delete \(songs.count)", role: .destructive) {
                withAnimation { songs = [] }
                Task { await LyricsAlignmentCache.deleteAll() }
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("The songs are listened to again when they next play.")
        }
        .task {
            names = ListeningStore.shared.trackMetadata()
            songs = await LyricsAlignmentCache.savedSongs()
            loading = false
        }
    }

    private var list: some View {
        List {
            Section {
                ForEach(shown) { song in
                    HStack(spacing: 12) {
                        ArtworkView(url: song.art ?? track(song)?.art, data: nil, side: 40)
                            .clipShape(RoundedRectangle(cornerRadius: 6))
                        VStack(alignment: .leading, spacing: 2) {
                            Text(title(song)).lineLimit(1)
                            Text(detail(song)).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                        }
                        Spacer(minLength: 8)
                        Button("Delete", systemImage: "trash", role: .destructive) { delete(song) }
                            .labelStyle(.iconOnly)
                            .buttonStyle(.borderless)
                            .foregroundStyle(.red)
                    }
                    .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                        Button("Delete", systemImage: "trash", role: .destructive) { delete(song) }
                    }
                }
            } footer: {
                Text(verbatim: "\(Counted.songs(songs.count)) · "
                    + ByteCountFormatter.string(fromByteCount: songs.reduce(0) { $0 + $1.bytes }, countStyle: .file))
            }
        }
        .searchable(text: $search)
    }

    private var shown: [LyricsAlignmentCache.SavedSong] {
        search.isEmpty ? songs : songs.filter { (title($0) + " " + detail($0)).localizedStandardContains(search) }
    }

    private func track(_ song: LyricsAlignmentCache.SavedSong) -> ListeningStore.Track? { song.id.flatMap { names[$0] } }

    /// Those timed before their names were kept go by their first line.
    private func title(_ song: LyricsAlignmentCache.SavedSong) -> String {
        song.title ?? track(song)?.title ?? "“\(song.opening)”"
    }

    private func detail(_ song: LyricsAlignmentCache.SavedSong) -> String {
        [song.artist ?? track(song)?.artist, song.source, song.total > 0 ? String(localized: "\(song.timed) of \(song.total) lines") : nil]
            .compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: " · ")
    }

    private func delete(_ song: LyricsAlignmentCache.SavedSong) {
        withAnimation { songs.removeAll { $0.file == song.file } }
        Task { await LyricsAlignmentCache.delete(song) }
    }
}
