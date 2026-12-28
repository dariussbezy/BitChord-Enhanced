#if os(iOS)
import BitChordShared
import SwiftUI
import UIKit

/// The player's three-dot menu as it is at one moment.
///
/// A menu that watches the player is made again for every change of it, the
/// seconds of a sleep timer included, and one made again while it is open jumps
/// back to its top. So the menu is worked out beside it, and what is drawn is
/// this.
struct PlayerMenu {
    struct Row: Identifiable {
        let id: String
        var title: String
        var symbol: String
        /// Whether it is on, for what can be on.
        var on: Bool?
        var enabled = true
        var destructive = false
        var choices: AnyView?
        var act: () -> Void = {}
    }

    struct Block: Identifiable {
        let id: String
        var title: String?
        var rows: [Row]
    }

    struct Ratings {
        var liked: Bool, disliked: Bool
        var like: () -> Void, dislike: () -> Void
    }

    var song = ""
    /// Nil for a listener who is not signed in.
    var ratings: Ratings?
    var share: URL?
    var blocks: [Block] = []

    /// Everything of it that can be seen.
    var look: [String] {
        [song, share?.absoluteString ?? "", ratings.map { "\($0.liked)\($0.disliked)" } ?? ""]
            + blocks.flatMap { block in
                [block.title ?? "-"] + block.rows.map {
                    "\($0.id)|\($0.title)|\($0.symbol)|\(String(describing: $0.on))|\($0.enabled)"
                }
            }
    }
}

/// Whether a menu is open over the app, and what to do once it is not.
@MainActor
@Observable
final class OpenMenu {
    static let shared = OpenMenu()

    /// Goes up when a menu that was left as it was can be made again.
    private(set) var edition = 0
    @ObservationIgnored private var waiting = false

    /// UIKit puts every menu in a view of its own over the window's content.
    static var isOpen: Bool {
        UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.flatMap(\.windows).contains { window in
            window.subviews.contains { String(describing: type(of: $0)).contains("ContextMenu") }
        }
    }

    /// The editions that are drawn whatever `isOpen` says. It goes by a view of
    /// UIKit's, and one that is kept after its menu has gone held the marks of
    /// this one where they were for as long as the player was up.
    @ObservationIgnored private(set) var due = 0

    /// Something in it is out of date.
    func holdBack() {
        guard !waiting else { return }
        waiting = true
        Task {
            var looks = 0
            while Self.isOpen, looks < 50 {
                looks += 1
                try? await Task.sleep(for: .seconds(0.4))
            }
            waiting = false
            renew()
        }
    }

    /// Something in it was chosen, which closes it: what it says is made again
    /// as soon as it is out of sight.
    func chosen() {
        Task {
            try? await Task.sleep(for: .seconds(0.45))
            renew()
        }
    }

    private func renew() {
        edition += 1
        due = edition
    }
}

struct PlayerMoreMenuButton: View, Equatable {
    let menu: PlayerMenu
    let edition: Int

    /// An open menu is left alone, whatever has changed.
    nonisolated static func == (old: Self, new: Self) -> Bool {
        if old.edition == new.edition, old.menu.look == new.menu.look { return true }
        guard Thread.isMainThread else { return false }
        return MainActor.assumeIsolated {
            if old.edition < OpenMenu.shared.due { return false }
            guard OpenMenu.isOpen else { return false }
            OpenMenu.shared.holdBack()
            return true
        }
    }

    var body: some View {
        Menu {
            top
            ForEach(menu.blocks) { block in
                if let title = block.title {
                    Section(title) { rows(block) }
                } else {
                    Section { rows(block) }
                }
            }
            if let share = menu.share {
                Section { ShareLink(item: share) { Label("Share", systemImage: "square.and.arrow.up") } }
            }
        } label: {
            Image(systemName: "ellipsis")
                .scaledFont(size: 15, weight: .semibold)
                .foregroundStyle(.white)
                .frame(width: 34, height: 34)
                .artworkGlass(in: Circle(), interactive: true)
                .contentShape(Circle())
        }
        // .fixed keeps the menu's top-to-bottom order even when it opens
        // upward from the lower half of the screen; the default .priority
        // flips the entire menu upside-down in that case.
        .menuOrder(.fixed)
        .accessibilityLabel("More")
    }

    /// Like and Dislike as the strip of icons iOS puts at the head of a menu.
    @ViewBuilder private var top: some View {
        if let ratings = menu.ratings {
            ControlGroup {
                Button(action: ratings.like) { Image(systemName: ratings.liked ? "star.fill" : "star") }
                    .accessibilityLabel(ratings.liked ? String(localized: "Remove Like") : String(localized: "Like"))
                Button(action: ratings.dislike) {
                    Image(systemName: ratings.disliked ? "hand.thumbsdown.fill" : "hand.thumbsdown")
                }
                .accessibilityLabel(ratings.disliked ? String(localized: "Undo Dislike") : String(localized: "Dislike"))
            }
        }
    }

    private func rows(_ block: PlayerMenu.Block) -> some View {
        ForEach(block.rows) { row in
            Group {
                if let choices = row.choices {
                    Menu { choices } label: { label(row) }
                } else {
                    // Whatever it opens comes up once the menu is gone.
                    Button(role: row.destructive ? .destructive : nil) {
                        OpenMenu.shared.chosen()
                        DispatchQueue.main.async { row.act() }
                    } label: { label(row) }
                }
            }
            .disabled(!row.enabled)
        }
    }

    /// The check follows the name: a menu's own ones stand before it, and push
    /// every other row aside for them.
    private func label(_ row: PlayerMenu.Row) -> some View {
        Label(row.on == true ? row.title + "  ✓" : row.title, systemImage: row.symbol)
    }
}

extension NowPlayingView {
    private func inMenu(_ feature: PlayerFeature) -> Bool { PlayerLook.shared.place(feature) == .menu }

    /// The menu as it is now. Read by the view around the button and by nothing
    /// in the menu.
    var playerMenu: PlayerMenu {
        guard let entry = controller.current else { return PlayerMenu() }
        _ = LikeStore.shared.epoch
        var menu = PlayerMenu(song: entry.id)
        if inMenu(.rating) {
            menu.share = entry.videoId.flatMap { URL(string: "https://music.youtube.com/watch?v=\($0)") }
                ?? URL(string: "https://music.youtube.com")
            if auth.signedIn, let id = entry.videoId {
                menu.ratings = .init(
                    liked: controller.isLiked(entry), disliked: LibraryActions.cachedLike(id) == "DISLIKE",
                    like: { controller.toggleLike(entry) },
                    dislike: { Task { await SongRatingActions.toggleDislike(videoId: id, controller: controller, toast: toast) } }
                )
            }
        }
        var quality: [PlayerMenu.Row] = []
        if inMenu(.changeQuality) {
            if controller.canUpgradeQuality {
                quality.append(.init(id: "upgrade", title: String(localized: "Upgrade Quality"), symbol: "sparkles") {
                    controller.upgradeQuality()
                })
            }
            if controller.canRevertToOriginal {
                quality.append(.init(id: "revert", title: String(localized: "Revert to Original"), symbol: "arrow.uturn.backward") {
                    controller.revertToOriginal()
                })
            }
        }
        if !quality.isEmpty { menu.blocks.append(.init(id: "quality", rows: quality)) }
        for group in PlayerLook.shared.groups {
            if group == .song {
                let rows = PlayerLook.shared.menuFeatures(.song).flatMap { songRows($0, entry) }
                if !rows.isEmpty { menu.blocks.append(.init(id: "song", rows: rows)) }
                continue
            }
            let rows = PlayerLook.shared.menuFeatures(group).compactMap(tool).flatMap { tool in
                [row(tool)] + (tool.id == PlayerFeature.translate.rawValue && tool.on == true ? [chooseLanguageRow] : [])
            }
            if !rows.isEmpty { menu.blocks.append(.init(id: group.title, title: group.title, rows: rows)) }
        }
        return menu
    }

    private func row(_ tool: PlayerTool) -> PlayerMenu.Row {
        var symbol = PlayerFeature.automix.symbol
        if case .symbol(let name) = tool.icon { symbol = name }
        return .init(id: tool.id, title: tool.label, symbol: symbol, on: tool.on, enabled: tool.enabled,
                     choices: tool.choices, act: tool.act)
    }

    private var chooseLanguageRow: PlayerMenu.Row {
        .init(id: "language", title: String(localized: "Choose Language…"), symbol: "character.bubble") { sheet = .language }
    }

    /// The rows about the song, in the order of the features.
    private func songRows(_ feature: PlayerFeature, _ entry: QueueEntry) -> [PlayerMenu.Row] {
        func made(_ title: String, _ symbol: String? = nil, destructive: Bool = false, choices: AnyView? = nil,
                  act: @escaping () -> Void = {}) -> [PlayerMenu.Row] {
            [.init(id: feature.rawValue, title: title, symbol: symbol ?? feature.symbol, destructive: destructive,
                   choices: choices, act: act)]
        }
        switch feature {
        case .playNext:
            return made(feature.title) {
                controller.playNext(entry)
                toast.queueNotice(String(localized: "Playing next: \(entry.title)"))
            }
        case .addToQueue:
            return made(feature.title) {
                controller.addToQueue(entry)
                toast.queueNotice(String(localized: "Added to queue: \(entry.title)"))
            }
        case .download: return entry.isLocal ? [] : downloadRow(entry)
        case .removeFromCache:
            guard let id = entry.videoId, StreamFileCache.shared.holds(controller.loadedSourcePath) else { return [] }
            return made(feature.title, destructive: true) {
                Task { await StreamFileCache.shared.remove(id) }
                toast.show(String(localized: "Removed from cache"))
            }
        case .openAlbum:
            guard let id = entry.albumId else { return [] }
            return made(feature.title) {
                appModel.openFromMenu(browseId: id, title: entry.albumName ?? String(localized: "Album"))
            }
        case .openArtist:
            let credits = CreditedArtists.split(entry.artist, primaryArtistId: entry.artistId)
            if credits.count > 1 {
                return made(feature.title, "person.crop.circle", choices: AnyView(ForEach(credits, id: \.name) { credit in
                    Button(credit.name) { appModel.openArtist(named: credit.name, knownId: credit.browseId) }
                }))
            }
            guard let id = entry.artistId else { return [] }
            return made(feature.title, "person.crop.circle") { appModel.openFromMenu(browseId: id, title: entry.artist) }
        // Not among the rows: these are the strip and the block above them.
        case .rating, .changeQuality: return []
        default: return tool(feature).map { [row($0)] } ?? []
        }
    }

    /// Cancel while it is on its way, Try Again when it failed, Delete once it
    /// is here, and Download otherwise.
    private func downloadRow(_ entry: QueueEntry) -> [PlayerMenu.Row] {
        let store = DownloadStore.shared
        let jobs = store.jobs.filter { $0.entry.source == entry.source && $0.entry.id == entry.id }
        func made(_ title: String, _ symbol: String, destructive: Bool = false, act: @escaping () -> Void) -> [PlayerMenu.Row] {
            [.init(id: PlayerFeature.download.rawValue, title: title, symbol: symbol, destructive: destructive, act: act)]
        }
        if let job = jobs.first(where: { $0.status == .queued || $0.status == .running }) {
            return made(String(localized: "Cancel Download"), "xmark.circle") {
                store.cancel(job.id)
                toast.show(String(localized: "Cancelled \(entry.title)"))
            }
        }
        if jobs.contains(where: { $0.status == .failed }) {
            return made(String(localized: "Retry Download"), "arrow.clockwise") {
                SongRatingActions.startDownload(entry, toast: toast)
            }
        }
        if let asset = store.asset(for: entry) {
            return made(String(localized: "Delete Download"), "trash", destructive: true) {
                let title = entry.title
                toast.requestConfirmation(ConfirmationRequest(
                    title: String(localized: "Delete the download?"),
                    message: String(localized: "“\(title)” will be removed from this device. It will download again when played."),
                    confirm: String(localized: "Delete Download")
                ) {
                    DownloadStore.shared.delete(asset.path)
                    toast.show(String(localized: "Deleted \(title)"))
                })
            }
        }
        return made(PlayerFeature.download.title, "arrow.down.circle") { SongRatingActions.startDownload(entry, toast: toast) }
    }
}
#endif
