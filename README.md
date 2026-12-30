<div align="center">

<img src="artwork/readme/icon.png" alt="BitChord app icon" width="112" height="112">

# BitChord Enhanced

**BitChord for iPhone and Android, with a calmer player and every feature where you want it.**

[![Release](https://img.shields.io/github/v/release/dariussbezy/BitChord-Enhanced?style=for-the-badge&label=release&color=FA2D55)](https://github.com/dariussbezy/BitChord-Enhanced/releases/latest)
[![iPhone](https://img.shields.io/badge/iPhone-iOS%2018%2B-3A3A3C?style=for-the-badge&logo=apple&logoColor=white)](#install)
[![Android](https://img.shields.io/badge/Android-8%2B-3A3A3C?style=for-the-badge&logo=android&logoColor=white)](#install)
[![License](https://img.shields.io/badge/license-GPL--3.0-E8743B?style=for-the-badge)](LICENSE)

[**Download**](https://github.com/dariussbezy/BitChord-Enhanced/releases/latest) · [Install](#install) · [What is different](#what-is-different) · [Updates](#updates) · [Build it](BUILDING.md) · [Report a problem](https://github.com/dariussbezy/BitChord-Enhanced/issues/new/choose)

| Player | Lyrics | Queue | Customize |
| :---: | :---: | :---: | :---: |
| <img src="artwork/readme/player.jpg" alt="The player, with one line of the lyric under the song" width="190"> | <img src="artwork/readme/lyrics.jpg" alt="Lyrics lit word by word" width="190"> | <img src="artwork/readme/queue.jpg" alt="The queue under the song" width="190"> | <img src="artwork/readme/customize.jpg" alt="The Customize page with its preview of the player" width="190"> |

<sub>The Android app. The iPhone app has the same screens.</sub>

</div>

BitChord does a lot, but its screens were crowded. This version starts clean, with the music in front, and lets you bring back anything you miss. On the home screen the app is still called BitChord.

> [!IMPORTANT]
> An unofficial, modified version. The iPhone app is made from [BitChord for Apple platforms](https://github.com/bagumamartin/BitChord) by Martin BAGUMA, a port of [BitChord](https://github.com/kushagrasinghx/BitChord) by Kushagra Singh. The Android app is this iPhone app written again. Not affiliated with, endorsed by, or connected to them, YouTube or Google.

## Install

| | File, under [Releases](https://github.com/dariussbezy/BitChord-Enhanced/releases/latest) | Needs |
| --- | --- | --- |
| **iPhone** | the one that ends in `ios-unsigned.ipa` | iOS 18 or later, and a signing app |
| **Android** | the one that ends in `.apk` | Android 8 or later, on a 64-bit phone |

**iPhone.** iOS runs only signed apps, so the IPA has to be signed first, with an app such as SideStore, AltStore, ESign or Feather. Dynamic Island lyrics in the download style need iOS 26.

**Android.** Open the APK and allow the app you opened it with to install others. It installs beside the original BitChord, not over it.

## Updates

Both apps look for a new release here when they open. They ask once, and leave a card on Home until you update or put it away. With **Notify Me About Updates** on, in Settings, Software Update, a notification comes while you are listening with the app in the background.

- **iPhone:** install the new IPA over the old one, with the same signing app and identity. Deleting the app first deletes its data.
- **Android:** the app downloads the update, checks it, and hands it to Android's installer.

## What is different

**Customize**
- Every feature of the player goes on the player, in the three-dot menu, or off, with a live preview.
- Three starting points: Clean, Everything in the Menu, and Like the Original.
- Four button styles: Glass, Bubbles, Minimal and Original.
- Explore and Radio can be hidden, and the player's controls can stay beside the lyrics.

**Lyrics**
- Word Timing listens to the song on the phone and lights each word as it is sung, in most languages. It is an optional download.
- Songs nobody has the lyrics of can have them written by Gemini, Groq or ChatGPT, with a key of your own, a second voice under the line it answers. Claude can check the words.
- Lyrics float over other apps, and on the iPhone they show in the Dynamic Island too.
- Three dots count out the breaks, and holding a line repeats it.

**AutoMix**
- Joins songs where they fit best, not only end to start, one voice at a time.
- Does not speed songs up unless you ask.
- Preview a mix between two songs, and sort a playlist by tempo and key.

**Sound**
- Lossless copies from addons you add yourself are looked for ahead of time, checked to be the same recording, and kept to play again.
- Music comes up softly on Play and resume, for as long as you like.
- The player's slider moves the phone's own volume.

**The rest**
- Liked Songs without an account, with a star in the player and among the system's media controls.
- Haptics have a strength, and a switch for each kind of button.
- Search shows songs above suggestions.
- A diagnostic report says in plain words what went wrong.

Everything the original has is still in the iPhone app: Karaoke, Listen Together, music videos, translation, casting, downloads, the equalizer and more.

<details>
<summary><b>What is particular to Android</b></summary>

- The same screens, animations and settings as on the iPhone, with the same engine for playback and AutoMix.
- Dolby Atmos plays through the phone's own decoder. Where a phone has none, the song plays in stereo from another source.
- Casting reaches Google Cast devices, not AirPlay ones.
- A folder of music on a computer or a NAS plays over SMB or WebDAV.

</details>

## Questions

<details>
<summary><b>What are the two releases that are not versions of the app?</b></summary>

`models-v1` and `lyrics-writer-v1` hold the models the apps download when you switch on Word Timing, AutoMix or Karaoke. You do not need them, and the apps never take them for an update.

</details>

<details>
<summary><b>Does it come with addons?</b></summary>

No. You add the ones you use. [Automatic addon renewal](ADDON_REFRESH.md) works with a link you supply. Listen Together needs a server of your own.

</details>

<details>
<summary><b>Something does not work. What do I send?</b></summary>

[Open an issue](https://github.com/dariussbezy/BitChord-Enhanced/issues/new/choose) with a diagnostic report from the app's settings. It begins with a summary of the problems found.

</details>

## What is in here

| Folder | What is in it |
| --- | --- |
| [`AppleApp`](AppleApp) | The iPhone app, in SwiftUI |
| [`android`](android) | The Android app: the iPhone app's screens written again in Compose |
| [`native-core`](native-core) | Playback, AutoMix and lyric timing for both phones, in Rust |
| [`shared`](shared) | Catalog, sources and lyrics lookup for both phones, in Kotlin Multiplatform |

How to build either app is in [BUILDING.md](BUILDING.md).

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
