import SwiftUI
import BitChordShared

// How the app, the player and the lyrics look.
extension SettingsView {
    func buildAppearanceRows(_ rows: inout SettingsRows) {
        rows.group("App Icon")
        rows.row("App Icon", "alternate icon", "home screen", "dock", "monochrome", "glass") {
            AppIconPicker()
        }

        rows.group()
        rows.row("Appearance", "theme", "dark mode", "light mode", "system") {
            SettingsPicker("Appearance", selection: $theme) {
                Text("System").tag("system")
                Text("Light").tag("light")
                Text("Dark").tag("dark")
            }
        }
        rows.group("Effects")
        rows.row("Reduce Motion", "reduce animation", "gradient", "drift", "still") {
            SettingsToggle("Reduce Motion", detail: "Keeps the player background still", isOn: $reduceAnimation)
        }
        rows.row("Reduce Transparency", "reduce dynamic blur", "glass", "frosted", "contrast") {
            SettingsToggle("Reduce Transparency", detail: "Uses solid colors in place of glass", isOn: $reduceBlur)
        }

        rows.group("Artist Pages")
        rows.row("Artist Videos", "artist", "motion", "loop", "photo", when: canvas) {
            SettingsToggle(
                "Artist Videos", detail: "Plays a looping video at the top of an artist’s page",
                isOn: Binding(get: { !artistVideoOff }, set: { artistVideoOff = !$0 })
            )
        }
        rows.row("Artist Signatures", "autograph", "wikimedia", "logo") {
            Toggle("Artist Signatures", isOn: Binding(
                get: { artistSignatures },
                set: { value in
                    withAnimation { artistSignatures = value }
                    AppSettings.shared.setArtistSignaturesEnabled(value: value)
                }
            ))
        }
        rows.row("Signature Source", "wikimedia", "commons", "url", when: artistSignatures) {
            SettingsField("Source", text: Binding(
                get: { artistSignaturesWikimediaUrl },
                set: { value in
                    artistSignaturesWikimediaUrl = value
                    AppSettings.shared.setArtistSignaturesWikimediaUrl(value: value)
                }
            ), prompt: "commons.wikimedia.org", kind: .url)
        }

        rows.group(footer: highPerf ? "Uses more battery while BitChord is open." : nil)
        rows.row("High Refresh Rate", "high performance mode", "promotion", "hz", "smooth", "frame rate") {
            Toggle("High Refresh Rate", isOn: $highPerf.animation())
        }
        rows.row("Refresh Rate", "hz", "display", when: highPerf) {
            SettingsPicker("Refresh Rate", selection: $refreshRate) {
                ForEach(PerformanceTuner.supportedRates, id: \.self) { Text("\($0) Hz").tag($0) }
            }
        }
    }

    /// Each language in its own words, so it can be found by someone who
    /// cannot read the one the app is in.
    static func languageName(_ code: String) -> String {
        let locale = Locale(identifier: code)
        return locale.localizedString(forIdentifier: code)?.capitalized(with: locale) ?? code
    }

    func buildNowPlayingRows(_ rows: inout SettingsRows) {
        rows.group("Artwork")
        rows.row("Full-Screen Cover Art", "full bleed", "sleeve", "edge") {
            Toggle("Full-Screen Cover Art", isOn: $fullBleed)
        }
        rows.row("Animated Cover Art", "canvas", "motion", "video", "loop") {
            Toggle("Animated Cover Art", isOn: $canvas.animation())
        }
        rows.row("Animate over Cellular", "canvas", "hotspot", "mobile data", when: canvas) {
            Toggle(MeteredNetwork.covers, isOn: $canvasCellular)
        }
        rows.row("Spotify Canvas", "sp_dc", "cookie", "motion art", when: canvas) {
            SettingsLink(
                "Spotify Canvas",
                value: spotifyCookie.isEmpty ? String(localized: "Not Set Up") : String(localized: "On")
            ) { SpotifyCanvasAuthView(cookie: $spotifyCookie) }
        }
        rows.row("Single-Color Background", "legacy mesh gradient", "backdrop", "wash") {
            SettingsToggle("Single-Color Background", detail: "Uses one color from the artwork", isOn: $legacyMesh)
        }

        rows.group("Show in Player")
        rows.row("Volume Slider", "hide volume bar") {
            Toggle("Volume Slider", isOn: inverted($hideVolume))
        }
        #if os(iOS)
        rows.row("Status Bar", "hide status bar", "immersive", "clock", "battery") {
            Toggle("Status Bar", isOn: inverted($hidePlayerStatusBar))
        }
        #endif

        rows.group()
        rows.row("Track Time", "total duration", "remaining", "elapsed", "timestamp") {
            SettingsPicker("Track Time", selection: $showTotalDuration) {
                Text("Time Remaining").tag(false)
                Text("Total Length").tag(true)
            }
        }
    }

    func buildLyricsRows(_ rows: inout SettingsRows) {
        buildMissingModels(&rows, automix: false, wordTiming: lyricWordTiming && syncedLyrics)
        rows.group()
        rows.row("Synced Lyrics", "karaoke", "time-synced") {
            SettingsToggle("Synced Lyrics", detail: "Lyrics follow the song as it plays", isOn: $syncedLyrics.animation())
        }
        rows.row("Prefer Word-by-Word", "word-synced", "syllable", "timing", when: syncedLyrics) {
            Toggle("Prefer Word-by-Word", isOn: $syllableSync)
        }
        rows.row("Blur Other Lines", "unfocused", "focus", when: syncedLyrics) {
            Toggle("Blur Other Lines", isOn: $lyricsBlur)
        }
        rows.row("Show Current Line in Player", "lyrics on player", "preview", "hide lyrics preview", when: syncedLyrics) {
            // Stored as two switches that must agree for the line to show.
            Toggle("Show Current Line in Player", isOn: Binding(
                get: { playerLyricLine && !hideLyricsPreview },
                set: { shown in
                    playerLyricLine = shown
                    if shown { hideLyricsPreview = false }
                }
            ))
        }
        rows.group("Word Timing")
        #if !arch(x86_64)
        rows.row("Word Timing", "word-by-word", "karaoke", "align", "download", "storage", when: syncedLyrics) {
            SettingsLink("Word Timing", value: WordTimingView.summary(isOn: lyricWordTiming)) {
                WordTimingView(isOn: $lyricWordTiming, changed: controller.lyricsTimingChanged)
            }
        }
        rows.row("Lyrics Timing", "offset", "delay", "bluetooth", "headphones", "sync", "late", "early", when: syncedLyrics) {
            Button { lyricsTimingShown = true } label: {
                LabeledContent {
                    Text(verbatim: LyricsOffsetBridge.format(LyricsOffsetBridge.offsetMs()))
                } label: {
                    Text("Lyrics Timing").foregroundStyle(Color.primary)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .sheet(isPresented: $lyricsTimingShown) { LyricsOffsetSheet() }
        }
        rows.row("Write Missing Lyrics", "transcribe", "no lyrics", "make", "create", "second voice", "ai", "api key", "gemini", "groq", "chatgpt", "claude", when: syncedLyrics) {
            SettingsLink("Write Missing Lyrics", value: LyricWritingView.summary) { LyricWritingView() }
        }
        rows.row("Timed Lyrics", "cache", "delete", "saved", "word timing", "storage", when: syncedLyrics) {
            SettingsLink("Timed Lyrics") { TimedLyricsView() }
        }
        #endif

        #if os(iOS)
        rows.group("Floating Lyrics")
        rows.row("Word by Word", "floating lyrics", "word timing", "karaoke", "window", "picture in picture", when: syncedLyrics && LyricsWindow.supported) {
            SettingsToggle(
                "Word by Word",
                detail: "Lights each word in the floating window as it is sung. Uses a little more battery, and rests in Low Power Mode and while the phone is hot.",
                isOn: $floatingWords
            )
        }
        rows.group("Dynamic Island", footer: "Lyrics show there and on the Lock Screen when you leave BitChord.")
        rows.row("Dynamic Island Lyrics", "live activity", "lyrics on lock screen", when: syncedLyrics) {
            SettingsPicker("Dynamic Island Lyrics", selection: Binding(
                get: { IslandLyrics.shared.style },
                set: { (style: IslandLyrics.Style) in IslandLyrics.shared.use(style, controller: controller) }
            )) {
                ForEach(IslandLyrics.Style.offered) { Text($0.title).tag($0) }
            }
        }
        rows.row("How Dynamic Island Lyrics Work", "task failed", "stop", "help", when: syncedLyrics) {
            IslandNoteRow()
        }
        rows.row("Hide the Music Player There", "dynamic island", "activity", "collapse", "minimize",
                 when: syncedLyrics && IslandLyrics.shared.style != .off) {
            SettingsToggle(
                "Hide the Music Player There",
                detail: "The island is the lyrics’ alone for as long as they are on. The Lock Screen, Control Center and the headphone buttons have no player meanwhile, and other apps play over the song.",
                isOn: Binding(get: { lyricsIslandAlone }, set: { lyricsIslandAlone = $0; controller.audioPolicyChanged() })
            )
        }
        #endif

        rows.group()
        rows.row("Lyrics Sources", "provider", "paxsenix", "api key", "lrc", "genius", "musixmatch") {
            SettingsLink("Lyrics Sources", value: LyricsSourceOption.summary(lyricsSources)) {
                LyricsSourcesView(selection: $lyricsSources, order: $lyricsSourceOrder, syllableSync: $syllableSync)
            }
        }
    }

    /// A "hide" preference shown as the thing it hides, so on means shown.
    private func inverted(_ hidden: Binding<Bool>) -> Binding<Bool> {
        Binding(get: { !hidden.wrappedValue }, set: { hidden.wrappedValue = !$0 })
    }
}

/// The cookie that lets Spotify's looping artwork be looked up.
struct SpotifyCanvasAuthView: View {
    @Binding var cookie: String

    var body: some View {
        Form {
            Section {
                SettingsField("sp_dc Cookie", text: $cookie, prompt: String(localized: "Paste"), kind: .secret)
                if !cookie.isEmpty {
                    Button("Remove Cookie", role: .destructive) { cookie = "" }
                }
            } footer: {
                Text("Sign in at open.spotify.com, then copy the cookie named sp_dc from your browser. BitChord uses it only to find looping artwork.")
            }
        }
        .formStyle(.grouped)
        .navigationTitle("Spotify Canvas")
    }
}
