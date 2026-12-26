import SwiftUI

/// The color of what this version added.
private enum EnhancedTint {
    static let colors = [Color(red: 0.98, green: 0.27, blue: 0.42), Color(red: 0.62, green: 0.3, blue: 0.96)]
    static var gradient: LinearGradient { LinearGradient(colors: colors, startPoint: .topLeading, endPoint: .bottomTrailing) }
}

/// The mark of BitChord Enhanced, on its way into the Customize page.
struct EnhancedIcon: View {
    var side: CGFloat = 40

    var body: some View {
        Image(systemName: "wand.and.stars")
            .font(.system(size: side * 0.5, weight: .semibold))
            .foregroundStyle(.white)
            .frame(width: side, height: side)
            .background(EnhancedTint.gradient, in: .rect(cornerRadius: side * 0.26, style: .continuous))
            .accessibilityHidden(true)
    }
}

/// Customize, as it stands in Settings and on the last page of the welcome.
struct CustomizeEntry: View {
    var body: some View {
        HStack(spacing: 14) {
            EnhancedIcon()
            VStack(alignment: .leading, spacing: 2) {
                Text("Customize").font(.headline)
                Text(verbatim: "BitChord Enhanced")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(EnhancedTint.gradient)
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
            }
        }
        .padding(.vertical, 4)
        .accessibilityElement(children: .combine)
    }
}

/// A trace of the same color behind the entry in Settings.
struct EnhancedBackdrop: View {
    var body: some View {
        ZStack {
            #if os(iOS)
            Color(uiColor: .secondarySystemGroupedBackground)
            #endif
            LinearGradient(
                colors: EnhancedTint.colors.map { $0.opacity(0.16) }, startPoint: .topLeading, endPoint: .bottomTrailing
            )
        }
    }
}
