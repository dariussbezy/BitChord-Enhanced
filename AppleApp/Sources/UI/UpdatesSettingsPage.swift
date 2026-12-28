import SwiftUI
#if os(iOS)
import UIKit
#endif

/// Settings ▸ About ▸ Software Update.
struct UpdatesSettingsPage: View {
    @State private var checker = UpdateChecker.shared
    @State private var showingRelease = false
    @State private var channel = UpdateChannel.current

    /// The published release, when it is newer than this build.
    private var newer: AppReleaseUpdate? {
        guard let latest = checker.latest,
              latest.identity.compared(to: checker.currentIdentity) == .newer else { return nil }
        return latest
    }

    var body: some View {
        Form {
            Section {
                VStack(alignment: .leading, spacing: 2) {
                    if let newer {
                        Text("BitChord Enhanced \(newer.identity.version)").font(.headline)
                        if let date = newer.publishedAt {
                            Text(date, format: .dateTime.day().month(.wide).year())
                                .font(.footnote).foregroundStyle(.secondary)
                        }
                    } else {
                        Text("BitChord Enhanced \(checker.currentIdentity.version)").font(.headline)
                        Text(checker.status).font(.footnote).foregroundStyle(.secondary)
                        if let last = checker.lastAnswered {
                            Text("Last checked \(last.formatted(.relative(presentation: .named)))")
                                .font(.footnote).foregroundStyle(.secondary)
                        }
                    }
                }
                .padding(.vertical, 4)
                if checker.latest != nil {
                    Button("What’s New") { showingRelease = true }
                }
                Button {
                    Task { await checker.check() }
                } label: {
                    HStack {
                        Text("Check for Updates")
                        Spacer()
                        if checker.checking { ProgressView().controlSize(.small) }
                    }
                }
                .disabled(checker.checking)
                #if os(iOS)
                UpdateNoticeRows()
                #endif
                Button("Show a Test Update") { checker.showSample() }
            } footer: {
                Text("BitChord Enhanced looks for an update each time it opens, and about twice a day in the background: when a song begins, and when iOS lets it. It asks once, and leaves a card on Home. Installing it is up to you, with your signing app. The test shows all of that for an update that does not exist.")
            }
            #if os(iOS)
            RenewalSection()
            Section("Install") {
                if let newer {
                    ReleaseInstallationView(release: newer)
                } else {
                    IOSSourceInstaller(ipa: nil, channel: channel)
                }
            }
            #else
            Section {
                if newer != nil {
                    Button("Install Update…") { MacUpdateManager.shared.checkNow() }
                }
                MacUpdateSettings()
            }
            #endif
            Section {
                SettingsPicker("Update Channel", selection: Binding(
                    get: { channel },
                    set: { picked in
                        channel = picked
                        Task { await checker.switchChannel(picked) }
                    }
                )) {
                    ForEach(UpdateChannel.allCases) { Text($0.label).tag($0) }
                }
            } footer: {
                Text(channel.detail)
            }
            Section("This Build") {
                LabeledContent("Version", value: checker.currentVersion)
                LabeledContent("Type", value: checker.buildChannel)
                if let revision = checker.revision {
                    LabeledContent("Revision", value: revision).textSelection(.enabled)
                }
                Link("All Releases", destination: checker.openReleaseURL)
            }
        }
        .formStyle(.grouped)
        .tint(Color.accentColor)
        .navigationTitle("Software Update")
        .task { await checker.pollOnce() }
        .sheet(isPresented: $showingRelease) {
            if let release = checker.latest { UpdateSheet(release: release) }
        }
    }
}

#if os(iOS)
/// Checks at a touch and says what came of it, at the head of Settings.
struct UpdateCheckRow: View {
    @State private var checker = UpdateChecker.shared
    @State private var shown: AppReleaseUpdate?

    private var newer: AppReleaseUpdate? { checker.comparison == .newer ? checker.latest : nil }

    var body: some View {
        Button {
            Haptics.play(.tap)
            if let newer { return shown = newer }
            Task { shown = await checker.check() }
        } label: {
            HStack(spacing: 14) {
                Image(systemName: newer == nil ? "arrow.triangle.2.circlepath" : "arrow.down.app.fill")
                    .scaledFont(size: 18, weight: .medium)
                    .foregroundStyle(Color.accentColor)
                    .frame(width: 26)
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 2) {
                    Text(newer == nil ? "Check for Updates" : "Update Available").foregroundStyle(Color.primary)
                    Text(checker.summary)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
                Spacer(minLength: 8)
                if checker.checking { ProgressView().controlSize(.small) }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(checker.checking)
        .sheet(item: $shown) { UpdateSheet(release: $0) }
    }
}

/// Whether an update found in the background is told of, and how loudly.
private struct UpdateNoticeRows: View {
    @State private var renewal = AppRenewal.shared
    @Environment(\.openURL) private var openURL

    var body: some View {
        Toggle("Notify Me About Updates", isOn: Binding(
            get: { renewal.updateNoticesOn },
            set: { on in Task { await renewal.setUpdateNotices(on) } }
        ))
        .task { await renewal.refresh() }
        if renewal.notificationsDenied {
            settingsButton("Allow Notifications in Settings", UIApplication.openNotificationSettingsURLString)
        } else if renewal.updateNoticesOn, renewal.notificationsQuiet {
            Button {
                Task { await renewal.setUpdateNotices(true) }
            } label: {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Show Them on the Lock Screen")
                    Text("For now they arrive silently in Notification Center.").font(.footnote).foregroundStyle(.secondary)
                }
            }
        }
        if renewal.updateNoticesOn, UIApplication.shared.backgroundRefreshStatus != .available {
            settingsButton("Turn On Background App Refresh", UIApplication.openSettingsURLString)
        }
    }

    private func settingsButton(_ title: LocalizedStringKey, _ address: String) -> some View {
        Button(title) { if let url = URL(string: address) { openURL(url) } }
    }
}
#endif
