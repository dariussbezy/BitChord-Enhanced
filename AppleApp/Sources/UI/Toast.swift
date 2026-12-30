import SwiftUI

/// Transient confirmation for actions that have no other visible result.
///
/// Upstream has this as `QueueActionNotice.kt` plus a `QueueActionNoticeHost` at
/// the root. This port had no equivalent at all, which is why adding to the
/// queue, playing next, downloading, liking, pinning, renaming and de-duplicating
/// all completed *silently* — for actions that are otherwise invisible and, in
/// two cases, destructive.
///
/// Hosted once at the root (see `RootView`) so a notice is never clipped by the
/// view that raised it — the same reason upstream puts its host at the top of the
/// tree rather than inside each screen.
@Observable
final class ToastCenter {
    /// An optional undo, offered as a trailing button on the banner.
    ///
    /// A struct rather than a tuple so `Notice` stays `Equatable` — the host
    /// animates on the current notice changing, and a closure member would take
    /// the synthesised conformance with it.
    struct Action: Equatable {
        let title: String
        let perform: () -> Void

        static func == (a: Action, b: Action) -> Bool { a.title == b.title }
    }

    struct Notice: Identifiable, Equatable {
        enum Kind: Equatable {
            case success
            case failure
            case info
        }
        let id = UUID()
        let message: String
        let kind: Kind
        var action: Action?
    }

    private(set) var current: Notice?

    /// A track-log viewer request, served by `ToastHost`'s sheet.
    ///
    /// Song menus are ephemeral — a `Menu` or context menu tears its content
    /// down the moment an item is tapped — so a `.sheet` hung off a menu item
    /// is torn down with it and never appears. This rides the one presenter
    /// that is always in the hierarchy instead.
    private(set) var trackLogEntry: QueueEntry?
    /// A destructive-action confirmation, served by `ToastHost`'s sheet.
    /// Same reason as `trackLogEntry`: confirmations raised from menus need a
    /// presenter that outlives the menu.
    private(set) var confirmation: ConfirmationRequest?

    @ObservationIgnored private var dismissTask: Task<Void, Never>?

    /// How long a notice stays. Long enough to read, short enough that a burst of
    /// actions does not stack up.
    private let dwell: Duration = .seconds(3)

    func show(_ message: String, kind: Notice.Kind = .success, action: Action? = nil) {
        show(message, kind: kind, action: action, dwell: Self.readingDwell(message, floor: dwell))
    }

    /// Long enough to read the whole message: a short confirmation keeps the
    /// usual three seconds, an explanation of what went wrong (YouTube's bot
    /// check, a lost session) gets about a second per twelve characters, up to
    /// ten. A sentence that is gone before the end of it has been read is a
    /// sentence nobody can act on.
    static func readingDwell(_ message: String, floor: Duration) -> Duration {
        let seconds = min(10, max(Double(floor.components.seconds), 1.5 + Double(message.count) / 12))
        return .milliseconds(Int(seconds * 1000))
    }

    /// Upstream `QueueActionNotice`: the transient "Playing next …" / "Added to
    /// queue" confirmation shown just above the playback pill.
    ///
    /// Shorter dwell than a general toast (2s vs 3s) because queue actions are
    /// high-frequency and back-to-back notices must not stack up. Same bottom
    /// placement as `ToastHost`, which sits above the pill at the root.
    func queueNotice(_ message: String) {
        show(message, kind: .info, dwell: .seconds(2))
    }

    private func show(_ message: String, kind: Notice.Kind, action: Action? = nil, dwell: Duration) {
        dismissTask?.cancel()
        current = Notice(message: message, kind: kind, action: action)
        dismissTask = Task { [weak self] in
            try? await Task.sleep(for: dwell)
            guard !Task.isCancelled else { return }
            self?.current = nil
        }
    }

    func dismiss() {
        dismissTask?.cancel()
        current = nil
    }

    /// Open the per-track playback log viewer for this entry.
    func showTrackLog(_ entry: QueueEntry) {
        trackLogEntry = entry
    }

    func dismissTrackLog() {
        trackLogEntry = nil
    }

    /// Ask for confirmation before a destructive action. The dialog's Confirm
    /// runs `request.onConfirm`, then clears — so a stale confirm can never
    /// fire twice.
    func requestConfirmation(_ request: ConfirmationRequest) {
        confirmation = request
    }

    func resolveConfirmation() {
        confirmation?.onConfirm()
        confirmation = nil
    }

    func dismissConfirmation() {
        confirmation = nil
    }
}

/// What `ToastCenter.requestConfirmation` presents.
///
/// A struct with an identity so `ToastHost` can show it with `.sheet(item:)`.
/// The handler is intentionally opaque to the host: the host confirms or
/// cancels, and the caller owns what confirming means.
struct ConfirmationRequest: Identifiable {
    let id = UUID()
    let title: String
    let message: String
    let confirm: String
    let onConfirm: () -> Void
}

/// The host view. Place once, at the top of the root view's hierarchy.
///
/// Also the presenter for the track-log viewer and destructive-action
/// confirmations (see `ToastCenter.trackLogEntry` / `confirmation`): both are
/// routinely raised from song menus, whose content is torn down on tap, so
/// hanging their sheets here is what lets them appear at all.
struct ToastHost: View {
    @Environment(ToastCenter.self) private var center

    var body: some View {
        ToastStand()
        .sheet(item: trackLogBinding) { entry in
            TrackLogSheet(entry: entry)
        }
        .sheet(item: confirmationBinding) { request in
            ConfirmationDialog(
                title: request.title,
                message: request.message,
                confirm: request.confirm
            ) {
                center.resolveConfirmation()
            }
        }
    }

    private var trackLogBinding: Binding<QueueEntry?> {
        Binding(
            get: { center.trackLogEntry },
            set: { if $0 == nil { center.dismissTrackLog() } }
        )
    }

    private var confirmationBinding: Binding<ConfirmationRequest?> {
        Binding(
            get: { center.confirmation },
            set: { if $0 == nil { center.dismissConfirmation() } }
        )
    }
}

/// Where the small player is on the screen: it stands over the tab bar, folds
/// into it, or rides on the keyboard, and a notice stands above it in each.
@MainActor
@Observable
final class PillPlace {
    static let shared = PillPlace()
    /// Its upper edge, by the window.
    private(set) var top: CGFloat?
    @ObservationIgnored private var frames: [UUID: CGRect] = [:]

    func moved(_ id: UUID, to frame: CGRect?) {
        frames[id] = frame.flatMap { $0.height > 20 ? $0 : nil }
        // One is still under the keyboard while the other rides on it.
        let now = frames.values.map(\.minY).min()
        if now != top { top = now }
    }
}

/// The notice itself: at the foot of the screen above whatever stands there, or
/// over the player at its head, whose foot is all buttons.
struct ToastStand: View {
    var overPlayer = false
    @Environment(ToastCenter.self) private var center
    /// The room there is, which ends where the keyboard begins.
    @State private var room = CGRect.zero

    var body: some View {
        VStack {
            if !overPlayer { Spacer(minLength: 0) }
            if let notice = center.current {
                ToastBanner(notice: notice)
                    .transition(.move(edge: overPlayer ? .top : .bottom).combined(with: .opacity))
                    .padding(overPlayer ? .top : .bottom, overPlayer ? 8 : clearance)
                    .padding(.horizontal, 16)
                    .animation(.smooth(duration: 0.25), value: clearance)
            }
            if overPlayer { Spacer(minLength: 0) }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { room = $0 }
        .animation(.spring(response: 0.36, dampingFraction: 0.86), value: center.current)
        // A toast is decorative confirmation; the action it announces has already
        // happened, and re-announcing it would double up with whatever caused it.
        .allowsHitTesting(center.current != nil)
    }

    private var clearance: CGFloat {
        #if os(macOS)
        // Clear of the floating playback pill (88pt band, see `MacPillInset`):
        // sitting on it, a wrapped failure covered the transport it was
        // reporting on.
        96
        #else
        guard let top = PillPlace.shared.top, room.height > 0, top < room.maxY, top > room.midY else { return 8 }
        return room.maxY - top + 8
        #endif
    }
}

private struct ToastBanner: View {
    let notice: ToastCenter.Notice
    @Environment(ToastCenter.self) private var center

    var body: some View {
        HStack(spacing: 10) {
            Image(systemName: symbol)
                .font(.callout)
                .foregroundStyle(tint)
            // Never truncated: the failure messages are the ones that say what
            // to do, and their advice is in the last clause (issue 17).
            Text(notice.message)
                .font(.callout)
                .foregroundStyle(.primary)
                .multilineTextAlignment(.leading)
                .fixedSize(horizontal: false, vertical: true)
            if let action = notice.action {
                Button(action.title) {
                    action.perform()
                    center.dismiss()
                }
                .buttonStyle(.plain)
                .font(.callout.weight(.semibold))
            }
        }
        .padding(.vertical, 10)
        .padding(.horizontal, 14)
        // A capsule only suits one line; a wrapped message in one has its
        // first and last lines cut into by the ends.
        .chromeGlass(in: shape)
        .shadow(color: .black.opacity(0.18), radius: 12, y: 4)
        .frame(maxWidth: 420)
        // The whole message on hover too, as issue 17 asked.
        .help(notice.message)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isStaticText)
    }

    private var shape: RoundedRectangle {
        RoundedRectangle(cornerRadius: notice.message.count > 48 ? 18 : 22, style: .continuous)
    }

    private var symbol: String {
        switch notice.kind {
        case .success: "checkmark.circle.fill"
        case .failure: "exclamationmark.triangle.fill"
        case .info: "info.circle.fill"
        }
    }

    private var tint: Color {
        switch notice.kind {
        case .success: .green
        case .failure: .orange
        case .info: .accentColor
        }
    }
}
