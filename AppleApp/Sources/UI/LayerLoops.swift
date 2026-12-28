import SwiftUI
#if os(iOS)
import UIKit
#endif

extension EnvironmentValues {
    /// The player covers this page. The page stays where it is under it, and
    /// what moves there would go on moving for nobody.
    @Entry var underPlayer = false
}

#if os(iOS)

// What goes round for as long as it is on screen: the loading blocks, the ring
// around a busy button, the light over the quality mark.
//
// The render server runs these, at the pace they need. A SwiftUI animation that
// repeats is worked out in the app for every frame the display can show, a
// hundred and twenty a second, and takes the page it is on along each time.

extension CAFrameRateRange {
    /// For something small and slow that nobody looks at for its own sake.
    static var calm: CAFrameRateRange { CAFrameRateRange(minimum: 15, maximum: 30, preferred: 30) }
    static var smooth: CAFrameRateRange { CAFrameRateRange(minimum: 30, maximum: 60, preferred: 60) }
}

/// Tells a page when the player has come to rest over it.
struct UnderPlayer: ViewModifier {
    @Environment(AppModel.self) private var appModel
    @State private var covered = false

    func body(content: Content) -> some View {
        content
            .environment(\.underPlayer, covered)
            .task(id: appModel.nowPlayingPresented) {
                guard appModel.nowPlayingPresented else {
                    // Once the player is down: the page is built again for this,
                    // and in the first moment of the way down it was in the way.
                    guard covered else { return }
                    do { try await Task.sleep(for: .seconds(0.5)) } catch { return }
                    covered = false
                    return
                }
                // The page is still in sight while the player opens over it.
                do { try await Task.sleep(for: .seconds(0.9)) } catch { return }
                covered = true
            }
    }
}

/// A view whose layers loop while it is in a window. A layer's animations do
/// not survive leaving one, nor the app leaving the screen.
class LayerLoopView: UIView {
    private var foreground: NSObjectProtocol?

    var runs = false { didSet { if runs != oldValue { again() } } }

    override init(frame: CGRect) {
        super.init(frame: frame)
        isUserInteractionEnabled = false
        foreground = NotificationCenter.default.addObserver(
            forName: UIApplication.willEnterForegroundNotification, object: nil, queue: .main
        ) { [weak self] _ in
            MainActor.assumeIsolated { self?.again() }
        }
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) { fatalError("init(coder:) has not been implemented") }

    deinit { if let foreground { NotificationCenter.default.removeObserver(foreground) } }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        again()
    }

    final func again() {
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        stop()
        if runs, window != nil { start() }
        CATransaction.commit()
    }

    /// Adds the animations.
    func start() {}
    /// Takes them away.
    func stop() {}
}

/// A loading block, brighter and dimmer.
struct SkeletonPulse: UIViewRepresentable {
    let cornerRadius: CGFloat
    let still: Bool

    func makeUIView(context: Context) -> Block { Block() }

    func updateUIView(_ view: Block, context: Context) {
        view.radius = cornerRadius
        view.runs = !still
    }

    final class Block: LayerLoopView {
        var radius: CGFloat = 0 { didSet { if radius != oldValue { setNeedsLayout() } } }

        override init(frame: CGRect) {
            super.init(frame: frame)
            backgroundColor = .quaternaryLabel
            layer.cornerCurve = .continuous
            layer.opacity = 0.75
        }

        override func layoutSubviews() {
            super.layoutSubviews()
            layer.cornerRadius = min(radius, bounds.height / 2, bounds.width / 2)
        }

        override func start() {
            let pulse = CABasicAnimation(keyPath: "opacity")
            pulse.fromValue = 0.9
            pulse.toValue = 0.5
            pulse.duration = 0.9
            pulse.autoreverses = true
            pulse.repeatCount = .infinity
            pulse.timingFunction = CAMediaTimingFunction(name: .easeInEaseOut)
            pulse.preferredFrameRateRange = .calm
            layer.add(pulse, forKey: "pulse")
        }

        override func stop() { layer.removeAnimation(forKey: "pulse") }
    }
}

/// Most of a circle, going round.
struct TurningRing: UIViewRepresentable {
    let still: Bool
    let tint: Color

    func makeUIView(context: Context) -> Ring { Ring() }

    func updateUIView(_ view: Ring, context: Context) {
        view.arc.strokeColor = tint.resolve(in: context.environment).cgColor
        view.runs = !still
    }

    final class Ring: LayerLoopView {
        let arc = CAShapeLayer()

        override init(frame: CGRect) {
            super.init(frame: frame)
            arc.fillColor = nil
            arc.lineWidth = 1.6
            arc.lineCap = .round
            layer.addSublayer(arc)
        }

        override func layoutSubviews() {
            super.layoutSubviews()
            CATransaction.begin()
            CATransaction.setDisableActions(true)
            arc.bounds = bounds
            arc.position = CGPoint(x: bounds.midX, y: bounds.midY)
            arc.path = UIBezierPath(
                arcCenter: CGPoint(x: bounds.midX, y: bounds.midY), radius: min(bounds.width, bounds.height) / 2,
                startAngle: 0, endAngle: 0.7 * 2 * .pi, clockwise: true
            ).cgPath
            CATransaction.commit()
        }

        override func start() {
            let turn = CABasicAnimation(keyPath: "transform.rotation.z")
            turn.fromValue = 0
            turn.toValue = 2 * Double.pi
            turn.duration = 0.9
            turn.repeatCount = .infinity
            turn.preferredFrameRateRange = .smooth
            arc.add(turn, forKey: "turn")
        }

        override func stop() { arc.removeAnimation(forKey: "turn") }
    }
}

/// A band of light that passes from one side to the other, again and again.
struct PassingLight: UIViewRepresentable {
    func makeUIView(context: Context) -> Light { Light() }
    func updateUIView(_ view: Light, context: Context) { view.runs = true }

    final class Light: LayerLoopView {
        private let band = CAGradientLayer()

        override init(frame: CGRect) {
            super.init(frame: frame)
            clipsToBounds = true
            let clear = UIColor.white.withAlphaComponent(0).cgColor
            band.colors = [clear, UIColor.white.withAlphaComponent(0.7).cgColor, clear]
            band.startPoint = CGPoint(x: 0, y: 0.5)
            band.endPoint = CGPoint(x: 1, y: 0.5)
            layer.addSublayer(band)
        }

        override func layoutSubviews() {
            super.layoutSubviews()
            guard band.bounds.size != bounds.size else { return }
            CATransaction.begin()
            CATransaction.setDisableActions(true)
            band.bounds = bounds
            // Out of sight until it sets off.
            band.position = CGPoint(x: -bounds.width / 2, y: bounds.midY)
            CATransaction.commit()
            again()
        }

        override func start() {
            guard bounds.width > 0 else { return }
            let pass = CABasicAnimation(keyPath: "position.x")
            pass.fromValue = -bounds.width / 2
            pass.toValue = bounds.width * 1.5
            pass.duration = 2.8
            pass.repeatCount = .infinity
            pass.timingFunction = CAMediaTimingFunction(name: .easeInEaseOut)
            pass.preferredFrameRateRange = .calm
            band.add(pass, forKey: "pass")
        }

        override func stop() { band.removeAnimation(forKey: "pass") }
    }
}
#else
/// A band of light that passes from one side to the other, again and again.
struct PassingLight: View {
    @State private var passed = false

    var body: some View {
        GeometryReader { area in
            LinearGradient(colors: [.clear, .white.opacity(0.7), .clear], startPoint: .leading, endPoint: .trailing)
                .offset(x: area.size.width * (passed ? 1 : -1))
        }
        .onAppear {
            withAnimation(.easeInOut(duration: 2.8).repeatForever(autoreverses: false)) { passed = true }
        }
    }
}
#endif
