import BitChordShared
import Foundation
import Observation

/// Where a feature of the player is found.
enum FeaturePlace: String, CaseIterable, Identifiable {
    /// A button on the player itself.
    case player
    /// A row of the player's three-dot menu.
    case menu
    case off

    var id: String { rawValue }
    var title: String {
        switch self {
        case .player: String(localized: "Player")
        case .menu: String(localized: "Menu")
        case .off: String(localized: "Off")
        }
    }
}

/// Everything the player can do besides playing, each with a place of the
/// listener's choosing. The order is the one they are shown in.
enum PlayerFeature: String, CaseIterable, Identifiable {
    case karaoke, translate, romanize
    case musicVideo, listenTogether
    case audioOutput, playOn, airPlay, mixWithOthers
    case quality, playingFrom, audioPipeline
    case automix, automixOverview, speedPitch
    case lyricsSource, lyricsOffset, redoTiming, floatingLyrics, islandLyrics, shareLyrics
    case sleepTimer, bestPart
    case rating, changeQuality
    case playNext, addToQueue, radio, addToPlaylist, download, removeFromCache
    case openAlbum, openArtist, songInfo, trackLog

    var id: String { rawValue }

    /// What the three-dot menu and the settings page keep together.
    enum Group: String, CaseIterable, Identifiable {
        case song, lyrics, sound, more

        var id: Self { self }
        var title: String {
            switch self {
            case .song: String(localized: "Song")
            case .lyrics: String(localized: "Lyrics")
            case .sound: String(localized: "Sound")
            case .more: String(localized: "More")
            }
        }
    }

    var group: Group {
        switch self {
        case .translate, .romanize, .lyricsSource, .lyricsOffset, .redoTiming, .floatingLyrics, .islandLyrics, .shareLyrics: .lyrics
        case .karaoke, .audioOutput, .playOn, .airPlay, .mixWithOthers, .quality, .audioPipeline, .automix,
             .automixOverview, .speedPitch, .changeQuality: .sound
        case .musicVideo, .listenTogether, .playingFrom, .sleepTimer, .bestPart: .more
        case .rating, .playNext, .addToQueue, .radio, .addToPlaylist, .download, .removeFromCache, .openAlbum,
             .openArtist, .songInfo, .trackLog: .song
        }
    }

    var title: String {
        switch self {
        case .karaoke: String(localized: "Karaoke")
        case .translate: String(localized: "Translate Lyrics")
        case .romanize: String(localized: "Romanize Lyrics")
        case .musicVideo: String(localized: "Music Videos")
        case .listenTogether: String(localized: "Listen Together")
        case .audioOutput: String(localized: "Audio Output")
        case .playOn: String(localized: "Play On Other Devices")
        case .airPlay: String(localized: "AirPlay")
        case .mixWithOthers: String(localized: "Play Alongside Other Apps")
        case .quality: String(localized: "Audio Quality")
        case .playingFrom: String(localized: "Playing From")
        case .audioPipeline: String(localized: "Audio Pipeline")
        case .automix: String(localized: "Automix")
        case .automixOverview: String(localized: "Automix Overview")
        case .speedPitch: String(localized: "Speed & Pitch")
        case .lyricsSource: String(localized: "Lyrics Source")
        case .lyricsOffset: String(localized: "Lyrics Timing")
        case .redoTiming: String(localized: "Redo Word Timing")
        case .floatingLyrics: String(localized: "Floating Lyrics")
        case .islandLyrics: String(localized: "Dynamic Island Lyrics")
        case .shareLyrics: String(localized: "Share Lyrics")
        case .sleepTimer: String(localized: "Sleep Timer")
        case .bestPart: String(localized: "Best Part")
        case .rating: String(localized: "Like, Dislike and Share")
        case .changeQuality: String(localized: "Upgrade or Revert Quality")
        case .playNext: String(localized: "Play Next")
        case .addToQueue: String(localized: "Add to Queue")
        case .radio: String(localized: "Start Radio")
        case .addToPlaylist: String(localized: "Add to Playlist")
        case .download: String(localized: "Download")
        case .removeFromCache: String(localized: "Remove from Cache")
        case .openAlbum: String(localized: "Open Album")
        case .openArtist: String(localized: "Open Artist")
        case .songInfo: String(localized: "Song Info")
        case .trackLog: String(localized: "Track Log")
        }
    }

    /// A line for the ones whose name does not say it all.
    var detail: String? {
        switch self {
        case .karaoke: String(localized: "Turns the voice, drums, bass and the rest up or down")
        case .romanize: String(localized: "Writes the words in Latin letters")
        case .listenTogether: String(localized: "Needs a server of your own")
        case .playOn: String(localized: "Cast speakers and TVs, and other devices with BitChord")
        case .mixWithOthers: String(localized: "iOS shows no player on the Lock Screen while it is on")
        case .quality: String(localized: "Lossless, Dolby Atmos or the codec, between the times")
        case .playingFrom: String(localized: "The playlist or the source, over the cover")
        case .bestPart: String(localized: "Jumps to the most replayed moment")
        case .redoTiming: String(localized: "When words light at the wrong time: hears the song again, closer")
        default: nil
        }
    }

    var symbol: String {
        switch self {
        case .karaoke: "music.mic"
        case .translate: "translate"
        case .romanize: "globe"
        case .musicVideo: "play.rectangle"
        case .listenTogether: "person.2"
        case .audioOutput: "headphones"
        case .playOn: "tv.and.hifispeaker.fill"
        case .airPlay: "airplayaudio"
        case .mixWithOthers: "square.2.layers.3d"
        case .quality: "waveform"
        case .playingFrom: "music.note.house"
        case .audioPipeline: "waveform.path.ecg"
        case .automix: "arrow.triangle.merge"
        case .automixOverview: "waveform"
        case .speedPitch: "gauge.with.needle"
        case .lyricsSource: "text.badge.checkmark"
        case .lyricsOffset: "stopwatch"
        case .redoTiming: "arrow.clockwise"
        case .floatingLyrics: "pip"
        case .islandLyrics: "platter.filled.top.iphone"
        case .shareLyrics: "quote.bubble"
        case .sleepTimer: "moon.zzz"
        case .bestPart: "flame"
        case .rating: "star"
        case .changeQuality: "sparkles"
        case .playNext: "text.line.first.and.arrowtriangle.forward"
        case .addToQueue: "text.badge.plus"
        case .radio: "dot.radiowaves.left.and.right"
        case .addToPlaylist: "music.note.list"
        case .download: "arrow.down.circle"
        case .removeFromCache: "trash"
        case .openAlbum: "square.stack"
        case .openArtist: "music.microphone"
        case .songInfo: "info.circle"
        case .trackLog: "doc.text.magnifyingglass"
        }
    }

    /// The places it can have. AirPlay's own button is the only way iOS gives an
    /// app to open its list, and what acts on the queue belongs in the menu.
    var places: [FeaturePlace] {
        switch self {
        case .airPlay: [.player, .off]
        case .rating, .changeQuality, .playNext, .addToQueue, .download, .removeFromCache, .openAlbum, .openArtist,
             .trackLog, .automixOverview: [.menu, .off]
        default: FeaturePlace.allCases
        }
    }

    /// Where it is until the listener says otherwise: a clean player, with what
    /// it does every day in the menu.
    var standard: FeaturePlace {
        switch self {
        case .karaoke, .translate, .romanize, .musicVideo, .listenTogether, .audioOutput, .playOn, .airPlay,
             .mixWithOthers, .quality, .playingFrom, .audioPipeline, .automix, .bestPart, .trackLog, .shareLyrics: .off
        // What is wanted once in a while, and made the menu long for every day.
        case .radio, .removeFromCache, .songInfo, .automixOverview, .speedPitch: .off
        default: .menu
        }
    }

    /// Where the original BitChord has it.
    var original: FeaturePlace {
        switch self {
        case .karaoke, .translate, .romanize, .musicVideo, .listenTogether, .audioOutput, .mixWithOthers, .quality,
             .playingFrom, .lyricsSource, .bestPart: .player
        case .automix, .playOn, .airPlay, .floatingLyrics, .islandLyrics: .off
        default: .menu
        }
    }

    /// Off in the clean player, on in the original: what was taken out.
    var broughtBack: Bool { standard == .off }

    static func inGroup(_ group: Group) -> [PlayerFeature] { allCases.filter { $0.group == group } }
}

/// How the player's buttons are drawn.
enum PlayerButtonStyle: String, CaseIterable, Identifiable {
    /// One capsule of glass, with a light disc behind what is on.
    case glass
    /// A disc of glass each.
    case bubbles
    /// Only the glyphs, with a dot under what is on.
    case minimal
    /// The original's divided grey capsule.
    case original

    var id: String { rawValue }
    var title: String {
        switch self {
        case .glass: String(localized: "Glass")
        case .bubbles: String(localized: "Bubbles")
        case .minimal: String(localized: "Minimal")
        case .original: String(localized: "Original")
        }
    }
}

/// The changes made to the original that are not a button, each a switch.
enum PlayerSwitch: String, CaseIterable {
    // The new way, and on.
    case phoneVolume, dragAnywhere, returnsToPlayer, songsFirst, cascade, dotsAhead, freeJoins
    // The original's way, and off.
    case speedsUp, queueModes, queueMarks, outputName, lyricsCredit, miniProgress, originalKeys
    // Neither: the listener's own, which no preset touches.
    case exploreTab, radioTab, controlsStay

    var key: String { "customize_" + rawValue }

    var standard: Bool {
        switch self {
        case .phoneVolume, .dragAnywhere, .returnsToPlayer, .songsFirst, .cascade, .dotsAhead, .freeJoins, .exploreTab, .radioTab: true
        case .speedsUp, .queueModes, .queueMarks, .outputName, .lyricsCredit, .miniProgress, .originalKeys, .controlsStay: false
        }
    }

    /// Those that a preset sets.
    static let ofPresets = allCases.filter { ![.exploreTab, .radioTab, .controlsStay].contains($0) }

    /// The original's answer to these is always the other one.
    var original: Bool { !standard }
}

/// What the listener made of the player. Read by anything, on any thread; the
/// views read ``PlayerLook`` instead, which says when it changes.
enum Customize {
    static func on(_ item: PlayerSwitch) -> Bool {
        UserDefaults.standard.object(forKey: item.key) as? Bool ?? item.standard
    }

    static func place(_ feature: PlayerFeature) -> FeaturePlace {
        let stored = UserDefaults.standard.string(forKey: key(feature)).flatMap(FeaturePlace.init)
        return stored.flatMap { feature.places.contains($0) ? $0 : nil } ?? feature.standard
    }

    static func key(_ feature: PlayerFeature) -> String { "place_" + feature.rawValue }
    static let styleKey = "player_button_style"
    static let orderKey = "player_feature_order"
    static let groupsKey = "player_menu_groups"

    /// A stored order, with what it does not know put after what comes before
    /// it by itself: a feature added by an update has a place at once.
    static func arranged<Item: RawRepresentable & CaseIterable & Equatable>(_ stored: [String]) -> [Item] where Item.RawValue == String {
        var order: [Item] = []
        for item in stored.compactMap({ Item(rawValue: $0) }) where !order.contains(item) { order.append(item) }
        let all = Array(Item.allCases)
        for (index, item) in all.enumerated() where !order.contains(item) {
            let before = all[..<index].last.flatMap { item in order.firstIndex { $0 == item } }
            order.insert(item, at: before.map { $0 + 1 } ?? 0)
        }
        return order
    }
    static let islandAloneKey = "lyrics_island_alone"

    static var movesPhoneVolume: Bool { on(.phoneVolume) }

    /// The listener wants the lyrics to have the Dynamic Island to themselves,
    /// and has them there. `IslandRoom` says when.
    static var islandHasOnlyLyrics: Bool {
        #if os(iOS)
        let settings = UserDefaults.standard
        return (settings.object(forKey: islandAloneKey) as? Bool ?? true)
            && (settings.bool(forKey: "lyrics_live_activity") || settings.bool(forKey: "lyrics_island_progress"))
        #else
        false
        #endif
    }

    static func applyAutomixWishes() {
        setAutomixWishes(freeJoins: on(.freeJoins), maySpeedUp: on(.speedsUp))
    }
}

/// The same, for views: reading it makes them follow it.
@MainActor
@Observable
final class PlayerLook {
    static let shared = PlayerLook()

    private var places: [PlayerFeature: FeaturePlace] = [:]
    private var switches: [PlayerSwitch: Bool] = [:]
    private(set) var style: PlayerButtonStyle = .glass
    /// The order of everything, on the player and in the menu alike.
    private(set) var order = PlayerFeature.allCases
    /// The order of the menu's parts.
    private(set) var groups = PlayerFeature.Group.allCases

    private init() {
        read()
        // Choosing Clean used to leave Share Lyrics in the menu.
        let moved = "customize_clean_without_share"
        leave([.shareLyrics], once: moved)
        leave([.radio, .removeFromCache, .songInfo, .automixOverview, .speedPitch], once: "customize_clean_shorter")
    }

    /// Takes out of the menu of whoever has Clean what Clean no longer has.
    private func leave(_ gone: [PlayerFeature], once: String) {
        guard !UserDefaults.standard.bool(forKey: once) else { return }
        UserDefaults.standard.set(true, forKey: once)
        guard PlayerFeature.allCases.allSatisfy({ gone.contains($0) ? place($0) == .menu : place($0) == $0.standard }) else { return }
        for feature in gone {
            places[feature] = .off
            UserDefaults.standard.set(FeaturePlace.off.rawValue, forKey: Customize.key(feature))
        }
    }

    private func read() {
        places = Dictionary(uniqueKeysWithValues: PlayerFeature.allCases.map { ($0, Customize.place($0)) })
        switches = Dictionary(uniqueKeysWithValues: PlayerSwitch.allCases.map { ($0, Customize.on($0)) })
        style = UserDefaults.standard.string(forKey: Customize.styleKey).flatMap(PlayerButtonStyle.init) ?? .glass
        order = Customize.arranged(UserDefaults.standard.stringArray(forKey: Customize.orderKey) ?? [])
        groups = Customize.arranged(UserDefaults.standard.stringArray(forKey: Customize.groupsKey) ?? [])
    }

    func place(_ feature: PlayerFeature) -> FeaturePlace { places[feature] ?? feature.standard }
    /// What stands in the row between Lyrics and Up Next: all that is on the
    /// player, but for the three that have a place of their own there.
    var barFeatures: [PlayerFeature] {
        order.filter { ![.quality, .playingFrom, .bestPart].contains($0) && place($0) == .player }
    }
    /// A part of the menu, as the listener ordered it.
    func menuFeatures(_ group: PlayerFeature.Group) -> [PlayerFeature] {
        order.filter { $0.group == group && place($0) == .menu }
    }

    /// Puts some of the features in a new order among themselves. The rest stay
    /// where they are.
    func arrange(_ features: [PlayerFeature]) {
        var next = features.makeIterator()
        let moved = order.map { features.contains($0) ? next.next() ?? $0 : $0 }
        guard moved != order else { return }
        order = moved
        UserDefaults.standard.set(moved.map(\.rawValue), forKey: Customize.orderKey)
    }

    func arrange(groups: [PlayerFeature.Group]) {
        guard groups != self.groups else { return }
        self.groups = groups
        UserDefaults.standard.set(groups.map(\.rawValue), forKey: Customize.groupsKey)
    }

    var hasOwnOrder: Bool { order != PlayerFeature.allCases || groups != PlayerFeature.Group.allCases }

    func resetOrder() {
        order = PlayerFeature.allCases
        groups = PlayerFeature.Group.allCases
        for key in [Customize.orderKey, Customize.groupsKey] { UserDefaults.standard.removeObject(forKey: key) }
    }
    func on(_ item: PlayerSwitch) -> Bool { switches[item] ?? item.standard }

    func put(_ feature: PlayerFeature, _ place: FeaturePlace) {
        places[feature] = place
        UserDefaults.standard.set(place.rawValue, forKey: Customize.key(feature))
        if feature == .bestPart { AppServices.shared.controller.bestPartPlaceChanged() }
    }

    func set(_ item: PlayerSwitch, _ on: Bool) {
        guard switches[item] != on else { return }
        switches[item] = on
        UserDefaults.standard.set(on, forKey: item.key)
        switch item {
        case .phoneVolume:
            #if os(iOS)
            AppServices.shared.controller.volumeMeaningChanged()
            #endif
        case .freeJoins, .speedsUp: Customize.applyAutomixWishes()
        default: break
        }
    }

    func use(_ style: PlayerButtonStyle) {
        self.style = style
        UserDefaults.standard.set(style.rawValue, forKey: Customize.styleKey)
    }

    // MARK: - All at once

    enum Preset: CaseIterable, Identifiable {
        case clean, everythingInMenu, original

        var id: Self { self }
        var title: String {
            switch self {
            case .clean: String(localized: "Clean")
            case .everythingInMenu: String(localized: "Everything in the Menu")
            case .original: String(localized: "Like the Original")
            }
        }
    }

    func apply(_ preset: Preset) {
        for feature in PlayerFeature.allCases {
            switch preset {
            case .clean: put(feature, feature.standard)
            case .everythingInMenu: put(feature, feature.places.contains(.menu) ? .menu : .off)
            case .original: put(feature, feature.original)
            }
        }
        for item in PlayerSwitch.ofPresets { set(item, preset == .original ? item.original : item.standard) }
        use(preset == .original ? .original : .glass)
        resetOrder()
    }

    /// The preset everything is set to, if it is one.
    var preset: Preset? {
        guard !hasOwnOrder else { return nil }
        let places = PlayerFeature.allCases.map(place)
        let switches = PlayerSwitch.ofPresets.map(on)
        if switches == PlayerSwitch.ofPresets.map(\.original), places == PlayerFeature.allCases.map(\.original) { return .original }
        guard switches == PlayerSwitch.ofPresets.map(\.standard) else { return nil }
        if places == PlayerFeature.allCases.map(\.standard) { return .clean }
        return zip(PlayerFeature.allCases, places).allSatisfy { $1 == ($0.places.contains(.menu) ? .menu : .off) }
            ? .everythingInMenu : nil
    }
}
