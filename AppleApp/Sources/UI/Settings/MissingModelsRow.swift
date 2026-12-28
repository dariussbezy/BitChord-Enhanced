import SwiftUI

/// Said at the head of Settings, and of the pages it matters to, for as long as
/// something that is switched on waits for its download.
struct MissingModelsRow: View {
    @AppStorage(LyricModelFile.switchKey) private var wordTiming = false
    @State private var offered = false

    @MainActor static func isNeeded(automix: Bool, wordTiming: Bool) -> Bool {
        let store = AutomixModelStore.shared
        return automix && !store.allInstalled || wordTiming && !store.status(of: .lyrics).isInstalled
    }

    private var ids: [AutomixModelStore.ModelID] {
        AutomixModelStore.ModelID.allCases + (wordTiming ? [.lyrics] : [])
    }

    var body: some View {
        let download = ModelDownload(ids: ids)
        Button { offered = true } label: {
            HStack(spacing: 14) {
                Image(systemName: "arrow.down.circle.fill")
                    .scaledFont(size: 26)
                    .foregroundStyle(.white, Color.accentColor)
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 3) {
                    Text("Finish Setting Up").font(.headline).foregroundStyle(Color.primary)
                    Text(detail(download.stage))
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                    if download.stage == .downloading {
                        ProgressView(value: Double(download.arrivedBytes), total: Double(max(download.totalBytes, 1)))
                    }
                }
                Spacer(minLength: 8)
                if download.stage != .downloading {
                    Text("Download").font(.subheadline.weight(.semibold)).foregroundStyle(Color.accentColor)
                }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .sheet(isPresented: $offered) { AutomixModelsSheet() }
        .task { await download.store.refresh() }
    }

    private func detail(_ stage: ModelDownload.Stage) -> String {
        switch stage {
        case .downloading: String(localized: "Downloading what Automix and Word Timing listen with")
        case .waitingForWifi: String(localized: "Waiting for Wi-Fi")
        case .paused: String(localized: "The download is paused")
        default: wordTiming
            ? String(localized: "Automix and Word Timing need one download to work")
            : String(localized: "Automix needs one download to keep two voices apart. Word Timing can come with it.")
        }
    }
}
