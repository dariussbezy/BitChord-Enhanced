import SwiftUI
import BitChordShared

/// Every song the listener liked, on this device.
struct LikedSongsView: View {
    @Environment(PlaybackController.self) private var controller
    @Environment(AuthController.self) private var auth
    @State private var search = ""

    private var liked: LikedSongs { .shared }
    private var shown: [QueueEntry] {
        search.isEmpty ? liked.songs : liked.songs.filter { ($0.title + " " + $0.artist).localizedStandardContains(search) }
    }

    var body: some View {
        List {
            if !liked.songs.isEmpty {
                HStack(spacing: 12) {
                    playButton("Play", "play.fill") { play(liked.songs) }
                    playButton("Shuffle", "shuffle") { play(liked.songs.shuffled()) }
                }
                .listRowSeparator(.hidden)
            }
            if auth.signedIn {
                PushLink { DetailView(browseId: "VLLM", initialTitle: String(localized: "Liked Music")) } label: {
                    Label("Liked Music on YouTube Music", systemImage: "music.note.list")
                }
            }
            ForEach(shown) { entry in
                SongRow(entry: entry, isCurrent: controller.current.map(LikedSongs.key) == LikedSongs.key(entry)) {
                    play(liked.songs, at: liked.songs.firstIndex { $0.id == entry.id } ?? 0)
                }
            }
            if !liked.songs.isEmpty {
                Text(verbatim: Counted.songs(liked.songs.count))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity)
                    .listRowSeparator(.hidden)
            }
        }
        .listStyle(.plain)
        .overlay {
            if liked.songs.isEmpty {
                ContentUnavailableView(
                    "No Liked Songs", systemImage: "star",
                    description: Text("Tap the star beside a song that plays, and it is kept here. No account needed.")
                )
            } else if shown.isEmpty {
                ContentUnavailableView.search(text: search)
            }
        }
        .searchable(text: $search)
        .navigationTitle("Liked Songs")
        #if os(iOS)
        .navigationBarTitleDisplayMode(.large)
        #endif
    }

    private func playButton(_ title: LocalizedStringKey, _ symbol: String, _ act: @escaping () -> Void) -> some View {
        Button(action: act) {
            Label(title, systemImage: symbol)
                .fontWeight(.semibold)
                .frame(maxWidth: .infinity)
        }
        .buttonStyle(.bordered)
        .controlSize(.large)
    }

    private func play(_ songs: [QueueEntry], at index: Int = 0) {
        controller.play(songs, at: index, context: String(localized: "Liked Songs"), contextID: "liked:songs")
    }
}
