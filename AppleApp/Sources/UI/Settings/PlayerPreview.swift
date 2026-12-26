import SwiftUI

/// The player as the Customize page has it, with the song that plays on it:
/// every button in its place, and nothing that is not there.
struct PlayerPreview: View {
    @Environment(PlaybackController.self) private var controller: PlaybackController?

    private var look: PlayerLook { .shared }

    var body: some View {
        VStack(spacing: 16) {
            phone
                .shadow(color: .black.opacity(0.35), radius: 18, y: 10)
            HStack(spacing: 8) {
                count(.player, "On the player")
                count(.menu, "In the ⋯ Menu")
                count(.off, "Off")
            }
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 14)
        .animation(.smooth(duration: 0.45), value: PlayerFeature.allCases.map(look.place))
        .animation(.smooth(duration: 0.3), value: look.style)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Preview")
        .accessibilityValue("\(features(.player).count) on the player, \(features(.menu).count) in the menu, \(features(.off).count) off")
    }

    private func features(_ place: FeaturePlace) -> [PlayerFeature] {
        PlayerFeature.allCases.filter { look.place($0) == place }
    }

    private func count(_ place: FeaturePlace, _ title: LocalizedStringKey) -> some View {
        VStack(spacing: 3) {
            HStack(spacing: 5) {
                Image(systemName: place.symbol)
                Text(verbatim: "\(features(place).count)").monospacedDigit().contentTransition(.numericText())
            }
            .font(.footnote.weight(.semibold))
            .foregroundStyle(place == .off ? AnyShapeStyle(.secondary) : AnyShapeStyle(Color.accentColor))
            Text(title).font(.caption2).foregroundStyle(.secondary).lineLimit(1).minimumScaleFactor(0.8)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 8)
        .background(.primary.opacity(0.05), in: .rect(cornerRadius: 12, style: .continuous))
    }

    // MARK: - The player

    /// Drawn at the size of a phone and then made small, so that its buttons are
    /// the player's own.
    private static let screen = CGSize(width: 393, height: 800), scale: CGFloat = 0.5

    private var phone: some View {
        ZStack(alignment: .top) {
            backdrop
            cover
            VStack(spacing: 0) {
                Spacer(minLength: 0)
                deck
            }
            .padding(.bottom, 26)
        }
        .foregroundStyle(.white)
        .frame(width: Self.screen.width, height: Self.screen.height)
        .clipShape(.rect(cornerRadius: 54, style: .continuous))
        .overlay {
            RoundedRectangle(cornerRadius: 54, style: .continuous).strokeBorder(.white.opacity(0.16), lineWidth: 3)
        }
        .environment(\.colorScheme, .dark)
        .allowsHitTesting(false)
        .scaleEffect(Self.scale)
        .frame(width: Self.screen.width * Self.scale, height: Self.screen.height * Self.scale)
    }

    @ViewBuilder private var backdrop: some View {
        if let entry = controller?.current {
            FullArtworkBlurBackdrop(entry: entry)
        } else {
            LinearGradient(
                colors: [Color(red: 0.42, green: 0.2, blue: 0.5), Color(red: 0.1, green: 0.1, blue: 0.24)],
                startPoint: .top, endPoint: .bottom
            )
        }
    }

    /// The cover from edge to edge, melting into the backdrop at its foot.
    private var cover: some View {
        Group {
            if let entry = controller?.current {
                ArtworkView(entry: entry, side: Self.screen.width)
            } else {
                PreviewCover()
            }
        }
        .frame(width: Self.screen.width, height: Self.screen.width)
        .clipped()
        .mask {
            LinearGradient(stops: [.init(color: .black, location: 0.58), .init(color: .clear, location: 1)], startPoint: .top, endPoint: .bottom)
        }
        .overlay(alignment: .top) {
            Capsule().fill(.white.opacity(0.45)).frame(width: 42, height: 5).padding(.top, 14)
        }
        .overlay(alignment: .top) {
            if look.place(.playingFrom) == .player {
                PlayingFromCaption(text: controller?.originCaption ?? String(localized: "Playing from \("YouTube")"), style: look.style)
                    .padding(.top, 40)
                    .padding(.horizontal, 40)
                    .transition(.opacity)
            }
        }
        .overlay(alignment: .bottom) {
            if look.place(.bestPart) == .player {
                Text("Best Part")
                    .font(.system(size: 14, weight: .semibold))
                    .padding(.horizontal, 14)
                    .padding(.vertical, 7)
                    .background(.white.opacity(0.22), in: Capsule())
                    .padding(.bottom, 20)
                    .transition(.opacity)
            }
        }
    }

    private var deck: some View {
        VStack(spacing: 20) {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(controller?.current?.title ?? String(localized: "Song"))
                        .font(.system(size: 21, weight: .bold))
                    Text(controller?.current?.artist ?? String(localized: "Artist"))
                        .font(.system(size: 18))
                        .foregroundStyle(.white.opacity(0.6))
                }
                .lineLimit(1)
                Spacer(minLength: 0)
                Image(systemName: "ellipsis")
                    .font(.system(size: 15, weight: .semibold))
                    .frame(width: 34, height: 34)
                    .background(.white.opacity(0.16), in: Circle())
            }
            .padding(.horizontal, 24)
            VStack(spacing: 8) {
                bar(0.36)
                ZStack {
                    HStack {
                        Text(verbatim: "1:17")
                        Spacer()
                        Text(verbatim: "-2:37")
                    }
                    .font(.system(size: 12, weight: .semibold).monospacedDigit())
                    .foregroundStyle(.white.opacity(0.55))
                    if look.place(.quality) == .player {
                        QualityMark(badge: PlaybackQualityBadge(title: String(localized: "Lossless"), symbol: "waveform", premium: true), style: look.style)
                            .transition(.opacity)
                    }
                }
            }
            .padding(.horizontal, 32)
            HStack(spacing: 58) {
                Image(systemName: "backward.fill").font(.system(size: 32))
                Image(systemName: "pause.fill").font(.system(size: 48))
                Image(systemName: "forward.fill").font(.system(size: 32))
            }
            .padding(.vertical, 4)
            HStack(spacing: 14) {
                Image(systemName: "speaker.fill").font(.system(size: 12))
                bar(0.62)
                Image(systemName: "speaker.wave.3.fill").font(.system(size: 12))
            }
            .foregroundStyle(.white.opacity(0.7))
            .padding(.horizontal, 32)
            PlayerFootPreview(tools: tools, style: look.style)
        }
    }

    private func bar(_ filled: CGFloat) -> some View {
        Capsule()
            .fill(.white.opacity(0.26))
            .frame(height: 7)
            .overlay(alignment: .leading) {
                GeometryReader { geo in
                    Capsule().fill(.white.opacity(0.85)).frame(width: geo.size.width * filled)
                }
            }
    }

    private var tools: [PlayerTool] { PlayerFootPreview.tools }
}

/// The foot of the player: Lyrics on the left, Up Next on the right, and between
/// them what the listener put there.
struct PlayerFootPreview: View {
    let tools: [PlayerTool]
    let style: PlayerButtonStyle

    var body: some View {
        HStack(spacing: 8) {
            Image(.bchLyrics).resizable().scaledToFit().frame(width: 23, height: 23).frame(width: 44, height: 44)
            Spacer(minLength: 0)
            if !tools.isEmpty {
                PlayerToolBar(tools: tools, style: style)
                    .layoutPriority(1)
                    .id(style)
                    .transition(.opacity)
                Spacer(minLength: 0)
            }
            Image(.bchQueue).resizable().scaledToFit().frame(width: 23, height: 23).frame(width: 44, height: 44)
        }
        .foregroundStyle(.white)
        .padding(.horizontal, tools.isEmpty ? 56 : 16)
        .allowsHitTesting(false)
    }

    /// The buttons that stand there now, as on the player's first page.
    static var tools: [PlayerTool] {
        PlayerFeature.allCases.filter { feature in
            guard PlayerLook.shared.place(feature) == .player else { return false }
            switch feature {
            case .quality, .playingFrom, .bestPart, .lyricsSource, .lyricsOffset, .redoTiming, .shareLyrics: return false
            default: return true
            }
        }.map { feature in
            feature == .automix
                ? PlayerTool(id: feature.rawValue, icon: .automix, label: feature.title)
                : PlayerTool(feature)
        }
    }
}

/// A cover for when nothing plays.
private struct PreviewCover: View {
    var body: some View {
        ZStack {
            LinearGradient(
                colors: [Color(red: 1, green: 0.62, blue: 0.42), Color(red: 0.86, green: 0.26, blue: 0.5), Color(red: 0.42, green: 0.2, blue: 0.5)],
                startPoint: .topLeading, endPoint: .bottom
            )
            Circle()
                .fill(LinearGradient(colors: [.white.opacity(0.75), .white.opacity(0.05)], startPoint: .top, endPoint: .bottom))
                .frame(width: 170, height: 170)
                .offset(y: -20)
            Image(systemName: "music.note").font(.system(size: 64, weight: .semibold)).foregroundStyle(.white.opacity(0.85)).offset(y: -20)
        }
    }
}

/// The three ways to begin, each with a drawing of the player it makes.
struct PresetCards: View {
    private var look: PlayerLook { .shared }

    var body: some View {
        VStack(spacing: 12) {
            HStack(alignment: .top, spacing: 10) {
                ForEach(PlayerLook.Preset.allCases) { preset in
                    Button {
                        Haptics.play(.select)
                        withAnimation(.smooth(duration: 0.3)) { look.apply(preset) }
                    } label: {
                        card(preset, chosen: look.preset == preset)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(preset.title)
                    .accessibilityHint(preset.detail)
                    .accessibilityAddTraits(look.preset == preset ? .isSelected : [])
                }
            }
            Text(look.preset?.detail ?? String(localized: "Your own arrangement"))
                .font(.footnote)
                .foregroundStyle(.secondary)
                .frame(maxWidth: .infinity)
                .contentTransition(.opacity)
        }
        .padding(.vertical, 8)
    }

    private func card(_ preset: PlayerLook.Preset, chosen: Bool) -> some View {
        VStack(spacing: 8) {
            drawing(preset)
                .padding(5)
                .overlay {
                    RoundedRectangle(cornerRadius: 19, style: .continuous)
                        .strokeBorder(chosen ? Color.accentColor : .primary.opacity(0.1), lineWidth: chosen ? 2.5 : 1)
                }
            Text(preset.title)
                .font(.footnote.weight(.semibold))
                .multilineTextAlignment(.center)
                .lineLimit(2)
                .fixedSize(horizontal: false, vertical: true)
            Image(systemName: chosen ? "checkmark.circle.fill" : "circle")
                .foregroundStyle(chosen ? AnyShapeStyle(Color.accentColor) : AnyShapeStyle(.tertiary))
                .contentTransition(.opacity)
        }
        .frame(maxWidth: .infinity)
        .contentShape(Rectangle())
    }

    private func drawing(_ preset: PlayerLook.Preset) -> some View {
        VStack(spacing: 5) {
            RoundedRectangle(cornerRadius: 7, style: .continuous)
                .fill(LinearGradient(colors: [Color(red: 1, green: 0.62, blue: 0.42), Color(red: 0.86, green: 0.26, blue: 0.5)], startPoint: .topLeading, endPoint: .bottomTrailing))
                .frame(height: 46)
                .overlay(alignment: .top) {
                    if preset == .original { Capsule().fill(.white.opacity(0.6)).frame(width: 26, height: 4).padding(.top, 4) }
                }
            HStack {
                Capsule().fill(.white.opacity(0.85)).frame(width: 28, height: 4)
                Spacer(minLength: 0)
                Image(systemName: "ellipsis")
                    .font(.system(size: 6, weight: .black))
                    .frame(width: 12, height: 12)
                    .background(preset == .everythingInMenu ? Color.accentColor : .white.opacity(0.2), in: Circle())
            }
            Capsule().fill(.white.opacity(0.4)).frame(height: 3)
            HStack(spacing: 9) {
                ForEach(["backward.fill", "pause.fill", "forward.fill"], id: \.self) { Image(systemName: $0).font(.system(size: 8)) }
            }
            .padding(.vertical, 1)
            HStack(spacing: 3) {
                dot
                Spacer(minLength: 0)
                if preset == .original {
                    HStack(spacing: 3) { dot; dot; dot }
                        .padding(.horizontal, 4)
                        .padding(.vertical, 2)
                        .background(.white.opacity(0.2), in: Capsule())
                    Spacer(minLength: 0)
                }
                dot
            }
        }
        .foregroundStyle(.white)
        .padding(8)
        .frame(width: 80)
        .background {
            LinearGradient(colors: [Color(red: 0.36, green: 0.16, blue: 0.4), Color(red: 0.1, green: 0.1, blue: 0.24)], startPoint: .top, endPoint: .bottom)
        }
        .clipShape(.rect(cornerRadius: 14, style: .continuous))
        .overlay(alignment: .topTrailing) {
            // What waits behind the three dots.
            if preset == .everythingInMenu {
                VStack(alignment: .leading, spacing: 3) {
                    ForEach(0..<5, id: \.self) { row in
                        HStack(spacing: 3) {
                            Circle().fill(Color.accentColor).frame(width: 4, height: 4)
                            Capsule().fill(.white.opacity(0.75)).frame(width: row % 2 == 0 ? 20 : 15, height: 3)
                        }
                    }
                }
                .padding(6)
                .background(Color(white: 0.22), in: .rect(cornerRadius: 7, style: .continuous))
                .padding(.top, 14)
                .padding(.trailing, 6)
            }
        }
        .accessibilityHidden(true)
    }

    private var dot: some View { Circle().fill(.white.opacity(0.85)).frame(width: 5, height: 5) }
}
