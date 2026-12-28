import SwiftUI
import BitChordShared

// Genres and backup, advanced options, About, and the search rows of the
// pages that are screens of their own.
extension SettingsView {
    func buildYourDataRows(_ rows: inout SettingsRows) {
        rows.group(footer: "Genres are looked up by sending artist names to Last.fm.")
        rows.row("Show Genres", "work out genres", "last.fm", "chart") {
            Toggle("Show Genres", isOn: $replayGenres)
        }

        rows.group()
        rows.row("Backup & Restore", "export", "import", "json", "history", "snapshot", "icloud", "google drive") {
            SettingsLink("Backup & Restore") { BackupSettingsView() }
        }
    }

    func buildAdvancedRows(_ rows: inout SettingsRows) {
        rows.group()
        rows.row("Energy Use", "battery", "heat", "hot", "cpu", "gpu", "power", "diagnostics", "consumption") {
            SettingsLink("Energy Use") { EnergyReportView() }
        }
        rows.row("Diagnostic Reports", "debug", "log", "problem", "bug") {
            SettingsLink("Diagnostic Reports") { DiagnosticReportsView() }
        }
    }

    /// A row that leaves the app, marked the way the system marks one.
    private func webRow(_ title: LocalizedStringKey, _ address: String) -> some View {
        Link(destination: URL(string: address)!) {
            LabeledContent {
                Image(systemName: "arrow.up.right")
                    .imageScale(.small)
                    .foregroundStyle(.tertiary)
                    .accessibilityHidden(true)
            } label: {
                Text(title).foregroundStyle(Color.primary)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    func buildAboutRows(_ rows: inout SettingsRows) {
        rows.group()
        rows.row("Software Update", "version", "newer", "release", "build", "ipa", "dmg", "sparkle", "nightly") {
            SettingsLink("Software Update", value: update.currentIdentity.version) { UpdatesSettingsPage() }
        }

        #if os(iOS)
        rows.row("Check for Updates", "new version", "update now") { UpdateCheckRow() }
        #endif

        rows.group()
        rows.row("GitHub", "source code", "website") {
            webRow("GitHub", HomeRepository.page)
        }
        rows.row("Discord Community", "chat", "help", "support") {
            webRow("Discord Community", "https://discord.gg/pDdKfrdHY6")
        }
        rows.row("Original BitChord for Apple", "developer", "author", "martin baguma", "upstream") {
            webRow("Original BitChord for Apple", "https://github.com/bagumamartin/BitChord")
        }

        rows.group()
        rows.row("Acknowledgements", "open source", "licenses", "third party") {
            SettingsLink("Acknowledgements") { LicenseAcknowledgementsView() }
        }
    }

    // MARK: - Search rows for pages that are screens of their own

    func buildAccountRows(_ rows: inout SettingsRows) {
        rows.row("Accounts", "sign in", "sign out", "login", "google", "youtube music", "profile", "channel",
                 "discord", "rich presence", "scrobbling", "last.fm", "lastfm", "listenbrainz", "resonance",
                 "integrations", "primary artist") {
            SettingsLink("Accounts") {
                AccountIntegrationsView(loginPresented: $loginPresented, discordPresented: $discordPresented)
            }
        }
    }

    func buildSourcesRows(_ rows: inout SettingsRows) {
        rows.row("Sources", "addon", "server", "priority", "webdav", "smb", "nas", "proxy", "jiosaavn",
                 "track length") {
            SettingsLink("Sources") { SourcesView() }
        }
    }

    var loginSheet: some View {
        NavigationStack {
            YtMusicLoginView(
                onCaptured: { session, done in
                    auth.accept(session) { accepted in
                        if accepted { loginPresented = false }
                        done(accepted)
                    }
                },
                onDismiss: { loginPresented = false }
            )
        }
        #if os(macOS)
        .frame(minWidth: 720, minHeight: 640)
        #endif
    }
}
