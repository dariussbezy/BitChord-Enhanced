import SwiftUI
import BitChordShared
#if os(iOS)
import UIKit
#endif

// What concerns the whole app: its languages, how it feels, and what it does
// by itself.
extension SettingsView {
    func buildGeneralRows(_ rows: inout SettingsRows) {
        rows.group("Languages", footer: "Songs in your music languages come up a little higher when you search.")
        rows.row("Language", "app language", "locale", "english", "spanish", "french", "german", "portuguese",
                 "hindi", "japanese", "korean", "chinese") {
            SettingsPicker("Language", selection: $language) {
                Text("System").tag("")
                Divider()
                ForEach(["en", "es", "fr", "de", "pt", "hi", "ja", "ko", "zh-Hans"], id: \.self) { code in
                    Text(verbatim: Self.languageName(code)).tag(code)
                }
            }
        }
        rows.row("Music Languages", "search", "native language", "songs", "romanian", "order") {
            SettingsLink("Music Languages", value: MusicLanguages.chosen.prefix(2).map(MusicLanguages.name).joined(separator: ", ")) {
                MusicLanguagesView()
            }
        }

        rows.group("Feel")
        #if os(iOS)
        // iPad has no haptic motor for UIImpactFeedbackGenerator; the row is
        // iPhone-only, as upstream's haptic switch is a phone setting.
        if UIDevice.current.userInterfaceIdiom == .phone {
            rows.row("Haptic Feedback", "haptic", "vibration", "feedback", "touch", "buzz", "strength", "vibrate") {
                SettingsLink("Haptic Feedback", value: hapticFeedback ? String(localized: "On") : String(localized: "Off")) {
                    HapticsSettingsView(isOn: $hapticFeedback)
                }
            }
        }
        #endif
        rows.row("Keep Screen Awake", "idle", "timeout", "sleep", "display") {
            Toggle("Keep Screen Awake", isOn: $keepScreenOn)
        }
        #if os(macOS)
        rows.row("Show Player in Menu Bar", "status bar", "menu bar extra") {
            Toggle("Show Player in Menu Bar", isOn: $menuBarPlayer)
        }
        #endif
    }

    /// The row that says something switched on still waits for its download.
    func buildMissingModels(_ rows: inout SettingsRows, automix: Bool, wordTiming: Bool) {
        guard MissingModelsRow.isNeeded(automix: automix, wordTiming: wordTiming) else { return }
        rows.group()
        rows.row("Finish Setting Up", "download models", "install", "automix", "word timing", "missing") { MissingModelsRow() }
    }
}
