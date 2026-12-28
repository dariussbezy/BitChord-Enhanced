#if os(iOS)
import SwiftUI
import UIKit

/// The app with Settings over it on a phone, and the way back between the two:
/// the button, or a swipe from left to right that takes the page along, as
/// anywhere else.
///
/// Settings covers the tabs rather than being pushed on one of them, so that
/// they keep their place. There was nothing for the system's own swipe to go
/// back to.
///
/// What moves is known here alone: the tabs are handed in ready made, and are
/// not built again for every step of a finger.
struct SettingsOver<Shell: View>: View {
    let shell: Shell
    @Environment(AppModel.self) private var appModel
    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    /// How far to the right the page is.
    @State private var away: CGFloat = 0
    @State private var leaving = false
    @State private var width: CGFloat = 400

    private var shown: Bool { appModel.settingsPresented }
    private var part: CGFloat { min(1, max(0, away / max(1, width))) }

    var body: some View {
        ZStack {
            shell
                .opacity(shown && away <= 0 ? 0 : 1)
                .offset(x: shown && !reduceMotion ? -0.28 * width * (1 - part) : 0)
                .overlay {
                    if shown, away > 0 {
                        Color.black.opacity(0.28 * (1 - part)).ignoresSafeArea()
                    }
                }
                .allowsHitTesting(!shown)
                .accessibilityHidden(shown)
            if shown, sizeClass == .regular {
                // The split view is the root here. Inside a stack of its own,
                // links in the detail column pushed nothing.
                SettingsView(embedded: true, onBack: { appModel.settingsPresented = false })
            } else if shown {
                NavigationStack {
                    SettingsView(embedded: true)
                        .toolbar {
                            ToolbarItem(placement: .topBarLeading) {
                                Button { leave(at: 0) } label: {
                                    Label("Back", systemImage: "chevron.backward")
                                }
                            }
                        }
                }
                .gesture(SwipeBack(
                    moved: { if !leaving { away = max(0, $0) } },
                    ended: { distance, speed in
                        guard !leaving else { return }
                        if speed > 600 || distance + speed * 0.12 > width * 0.45 { leave(at: speed) } else { stay(at: speed) }
                    }
                ))
                .accessibilityAction(.escape) { leave(at: 0) }
                .offset(x: away)
            }
        }
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 }
        .onChange(of: shown) { _, shown in
            // Closed by something else half way.
            if !shown { away = 0; leaving = false }
        }
    }

    private func leave(at speed: CGFloat) {
        guard !leaving else { return }
        guard !reduceMotion else { appModel.settingsPresented = false; return }
        leaving = true
        // The tabs are in sight from the first step on.
        if away <= 0 { away = 0.5 }
        withAnimation(.interpolatingSpring(duration: 0.34, bounce: 0, initialVelocity: speed / max(1, width - away))) {
            away = width
        } completion: {
            guard leaving else { return }
            appModel.settingsPresented = false
        }
    }

    private func stay(at speed: CGFloat) {
        withAnimation(.interpolatingSpring(duration: 0.3, bounce: 0, initialVelocity: -speed / max(1, away))) { away = 0 }
    }
}

/// A swipe to the right anywhere on a page that is the first of its stack. On
/// the ones after it the stack has its own.
private struct SwipeBack: UIGestureRecognizerRepresentable {
    let moved: (CGFloat) -> Void
    let ended: (_ distance: CGFloat, _ speed: CGFloat) -> Void

    func makeCoordinator(converter: CoordinateSpaceConverter) -> Judge { Judge() }

    func makeUIGestureRecognizer(context: Context) -> UIPanGestureRecognizer {
        let pan = UIPanGestureRecognizer()
        pan.maximumNumberOfTouches = 1
        pan.delegate = context.coordinator
        return pan
    }

    func handleUIGestureRecognizerAction(_ pan: UIPanGestureRecognizer, context: Context) {
        // Against the window: the page itself moves with the finger.
        let space = pan.view?.window
        let x = pan.translation(in: space).x
        switch pan.state {
        case .began, .changed: moved(x)
        case .ended: ended(x, pan.velocity(in: space).x)
        case .cancelled, .failed: ended(0, 0)
        default: break
        }
    }

    final class Judge: NSObject, UIGestureRecognizerDelegate {
        func gestureRecognizerShouldBegin(_ recognizer: UIGestureRecognizer) -> Bool {
            guard let pan = recognizer as? UIPanGestureRecognizer, let view = pan.view else { return false }
            let speed = pan.velocity(in: view)
            guard speed.x > 0, speed.x > abs(speed.y) * 1.5 else { return false }
            var next: UIResponder? = view.hitTest(pan.location(in: view), with: nil)
            while let here = next {
                // A slider or a switch is dragged for its own sake.
                if here is UISlider || here is UISwitch { return false }
                if let stack = here as? UINavigationController { return stack.viewControllers.count <= 1 }
                next = here.next
            }
            return true
        }

        /// The list scrolls up and down only: it waits for the swipe to be ruled out.
        func gestureRecognizer(_ recognizer: UIGestureRecognizer, shouldBeRequiredToFailBy other: UIGestureRecognizer) -> Bool {
            other is UIPanGestureRecognizer && other.view is UIScrollView
        }
    }
}
#endif
