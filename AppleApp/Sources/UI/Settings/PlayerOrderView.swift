import SwiftUI

/// The order of the player's buttons and of the rows of its three-dot menu, to
/// be dragged into another. Above them, the foot of the player as it becomes.
struct PlayerOrderView: View {
    private var look: PlayerLook { .shared }

    var body: some View {
        list
            .navigationTitle("Change the Order")
            #if os(iOS)
            .navigationBarTitleDisplayMode(.inline)
            #endif
            .toolbar {
                ToolbarItem(placement: .primaryAction) {
                    Button("Reset") { withAnimation { look.resetOrder() } }
                        .disabled(!look.hasOwnOrder)
                }
            }
            .sensoryFeedback(.selection, trigger: look.order)
            .sensoryFeedback(.selection, trigger: look.groups)
    }

    private var list: some View {
        List {
            Section {
                if look.barFeatures.isEmpty {
                    Text("No button is on the player. Put one there on the Customize page and it can be moved here.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                } else {
                    foot
                    rows(look.barFeatures)
                }
            } header: {
                Text("On the Player")
            } footer: {
                if !look.barFeatures.isEmpty { Text("From left to right, between Lyrics and Up Next.") }
            }

            ForEach(look.groups.filter { !movable($0).isEmpty }) { group in
                Section {
                    rows(movable(group))
                } header: {
                    Text("Menu: \(group.title)")
                }
            }

            Section {
                ForEach(look.groups) { group in
                    Label(group.title, systemImage: group.symbol)
                }
                .onMove { source, destination in
                    var groups = look.groups
                    groups.move(fromOffsets: source, toOffset: destination)
                    look.arrange(groups: groups)
                }
            } header: {
                Text("Parts of the Menu")
            } footer: {
                Text("Which part of the three-dot menu comes first.")
            }
        }
        #if os(iOS)
        // The handles are there from the start: moving is all this page does.
        .environment(\.editMode, .constant(.active))
        #endif
        .animation(.smooth(duration: 0.3), value: look.groups)
    }

    /// The strip of icons and what is about quality stand above the menu's
    /// rows, wherever these are.
    private func movable(_ group: PlayerFeature.Group) -> [PlayerFeature] {
        look.menuFeatures(group).filter { ![.rating, .changeQuality].contains($0) }
    }

    private func rows(_ features: [PlayerFeature]) -> some View {
        ForEach(features) { feature in
            Label {
                Text(feature.title)
            } icon: {
                if feature == .automix { AutomixGlyph(size: 18) } else { Image(systemName: feature.symbol) }
            }
        }
        .onMove { source, destination in
            var moved = features
            moved.move(fromOffsets: source, toOffset: destination)
            look.arrange(moved)
        }
    }

    private var foot: some View {
        PlayerFootPreview(tools: PlayerFootPreview.tools, style: look.style)
            .padding(.vertical, 14)
            .frame(maxWidth: .infinity)
            .background {
                LinearGradient(
                    colors: [Color(red: 0.42, green: 0.2, blue: 0.5), Color(red: 0.14, green: 0.2, blue: 0.42)],
                    startPoint: .topLeading, endPoint: .bottomTrailing
                )
            }
            .environment(\.colorScheme, .dark)
            .listRowInsets(EdgeInsets())
            .accessibilityHidden(true)
    }
}

private extension PlayerFeature.Group {
    var symbol: String {
        switch self {
        case .song: "music.note"
        case .lyrics: "quote.bubble"
        case .sound: "waveform"
        case .more: "ellipsis"
        }
    }
}
