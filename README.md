<div align="center">

<img src="artwork/readme/icon.png" alt="BitChord app icon" width="112" height="112">

# BitChord Enhanced

**BitChord for iPhone and Android, with a calmer player and every feature where you want it.**

[![License](https://img.shields.io/badge/license-GPL--3.0-E8743B?style=for-the-badge)](LICENSE)

</div>

BitChord does a lot, but its screens were crowded. This version starts clean, with the music in front, and lets you bring back anything you miss. The app itself is still called BitChord.

> [!IMPORTANT]
> An unofficial, modified version. The iPhone app is made from [BitChord for Apple platforms](https://github.com/bagumamartin/BitChord) by Martin BAGUMA, a port of [BitChord](https://github.com/kushagrasinghx/BitChord) by Kushagra Singh. The Android app is this iPhone app written again. Not affiliated with, endorsed by, or connected to them, YouTube or Google.

## What is different

**Customize**
- Every feature of the player goes on the player, in the three-dot menu, or off, with a live preview.
- Three starting points: Clean, Everything in the Menu, and Like the Original.
- Four button styles: Glass, Bubbles, Minimal and Original.
- Explore and Radio can be hidden, and the player's controls can stay beside the lyrics.

**Lyrics**
- Word Timing listens to the song on the phone and lights each word as it is sung, in most languages. It is an optional download.
- Songs nobody has the lyrics of can have them written down on the phone, a second voice under the line it answers. It is an optional download. On the iPhone, Gemini, Groq or ChatGPT can write them instead, with a key of your own, and Claude can check the words.
- Lyrics in the Dynamic Island and in a floating window, following the song in other apps.
- Three dots count out the breaks, and holding a line repeats it.

**Automix**
- Joins songs where they fit best, not only end to start, and does not speed songs up unless you ask.
- Preview a mix between two songs, and sort a playlist by tempo and key.

**The rest**
- Liked Songs without an account, with a star in the player and among the system's media controls.
- Music comes up softly on Play and resume, for as long as you like.
- Haptics have a strength, and a switch for each kind of button.
- The player's slider moves the phone's own volume.
- Search shows songs above suggestions.
- Settings has an energy report of what the app spends.

**On Android**
- The same screens, animations and settings as on the iPhone, with the same engine for playback and Automix.
- Words light one by one where a source has their times. For the rest, the phone listens for them once the word timing model is downloaded.
- Lyrics float over other apps in a small window.
- Dolby Atmos plays through the phone's own decoder; where a phone has none, the song plays in stereo from another source. Casting reaches Google Cast devices, not AirPlay ones.
- A folder of music on a computer or a NAS plays over SMB or WebDAV.
- It installs beside the original BitChord, not over it.

On the iPhone everything the original has is still here: Karaoke, Listen Together, music videos, translation, casting, downloads, lossless sources, the equalizer and more.

## Install

No release has been published yet. When there is one, it will be on the [Releases](https://github.com/dariussbezy/BitChord-Enhanced/releases) page.

**iPhone:** an unsigned IPA, which a signing app such as SideStore or ESign has to sign before iOS will run it. It needs iOS 18 or later. Dynamic Island lyrics in the download style need iOS 26.

To update, install the new IPA over the old one with the same signing app and identity. Deleting the app first deletes its data.

**Android:** an APK for Android 8 or later on a 64-bit phone. Open it and allow the app you opened it with to install others. From then on BitChord Enhanced finds its own updates.

## Build the IPA

**On Codemagic:** connect this repository and start the `iPhone IPA` workflow. [`codemagic.yaml`](codemagic.yaml) has every step, and the IPA is among the build's artifacts.

**On a Mac** with Xcode 27, XcodeGen, a JDK, CMake, and Rust through `rustup`:

```sh
git clone https://github.com/dariussbezy/BitChord-Enhanced.git
cd BitChord-Enhanced
rustup target add aarch64-apple-darwin aarch64-apple-ios aarch64-apple-ios-sim
./scripts/build-shared-framework.sh
./scripts/build-native-core.sh
xcodegen generate --spec AppleApp/project.yml
open AppleApp/BitChord.xcodeproj
```

## Build the APK

**On Codemagic:** add a keystore named `bitchord_enhanced` under Code signing identities, Android keystores, and start the `Android APK` workflow. Android takes an update only from the same key, so keep it.

**On any computer** with JDK 21, Rust through `rustup`, and the Android SDK with platform 37.2, build-tools 36, CMake 3.22.1 and NDK 27:

```sh
./scripts/build-android-core.sh
cd android
./gradlew :app:assembleDebug
```

The code for iPad and Mac is still in the project, but this version is made for and used on iPhone.

| Folder | What is in it |
| --- | --- |
| [`AppleApp`](AppleApp) | The app, in SwiftUI |
| [`android`](android) | The Android app: the iPhone app's screens written again in Compose |
| [`native-core`](native-core) | Playback, Automix and lyric timing, in Rust. for both phones |
| [`shared`](shared) | Catalog, sources and lyrics lookup for both phones, in Kotlin Multiplatform |

Listen Together needs a server of your own. [Automatic addon renewal](ADDON_REFRESH.md) uses a link you supply; no addon providers are bundled.

## Disclaimer

BitChord Enhanced plays local libraries and accesses sources and services that you configure. It hosts no media and grants no rights to any. You are responsible for following copyright law and the terms of the services you use, YouTube and YouTube Music included. Those services can change at any time. The software comes without warranty, as sections 15 and 16 of the [license](LICENSE) say.

## Credits

- [BitChord](https://github.com/TeamBitChord/BitChord), © Kushagra Singh and BitChord contributors, GPLv3: the app both are made from.
- [BitChord for Apple platforms](https://github.com/bagumamartin/BitChord), © 2026 Martin BAGUMA, GPLv3: the app this one is made from.
- [InnerTubeX](https://github.com/MetrolistGroup/innertubex), which reads YouTube Music.
- [Orchard](https://github.com/SFG5453/Orchard) by SFG545, parts of the song analysis, AGPLv3 or later.
- [LastWave-native](https://github.com/Clash-Projects/LastWave-native), the audio clarity contour.
- [am-lyrics](https://github.com/binimum/am-lyrics), credited by the original for its lyrics animation.

## License

[GNU General Public License v3.0](LICENSE). Some files and libraries have terms of their own, listed in [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).
