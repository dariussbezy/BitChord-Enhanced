#if os(iOS)
import BitChordShared
import SwiftUI

/// Which touches are answered with a tap of the phone, and how hard.
struct HapticsSettingsView: View {
    @Binding var isOn: Bool
    @AppStorage(Haptics.strengthKey) private var strength = Haptics.usualStrength

    var body: some View {
        Form {
            Section {
                Toggle("Haptic Feedback", isOn: $isOn.animation())
            } footer: {
                Text("Only while you touch BitChord. The Lock Screen, the Dynamic Island and your headphones never vibrate. Nothing is felt while the phone charges on some pads, or with System Haptics off in Settings.")
            }
            if isOn {
                Section("Strength") {
                    HStack(spacing: 14) {
                        Image(systemName: "iphone").foregroundStyle(.secondary).accessibilityHidden(true)
                        Slider(value: $strength, in: Haptics.strengths) { Text("Strength") }
                            .accessibilityValue(strength.formatted(.percent.precision(.fractionLength(0))))
                        Image(systemName: "iphone.radiowaves.left.and.right").foregroundStyle(.secondary).accessibilityHidden(true)
                    }
                    .onChange(of: (strength * 10).rounded()) { _, _ in Haptics.play(.resume) }
                    Button("Try It") { Haptics.play(.resume) }
                }
                Section("Vibrate For") {
                    ForEach(Haptics.Kind.allCases) { KindRow(kind: $0) }
                }
            }
        }
        .formStyle(.grouped)
        .navigationTitle("Haptic Feedback")
    }

    private struct KindRow: View {
        let kind: Haptics.Kind
        @State private var on: Bool

        init(kind: Haptics.Kind) {
            self.kind = kind
            _on = State(initialValue: Haptics.plays(kind))
        }

        var body: some View {
            SettingsToggle(LocalizedStringKey(kind.title), detail: LocalizedStringKey(kind.detail), isOn: $on)
                .onChange(of: on) { _, value in
                    Haptics.set(kind, value)
                    if value { Haptics.play(kind.example) }
                }
        }
    }
}
#endif
