#!/usr/bin/env python3
"""Writes the texts behind Settings › About › Acknowledgements of the Android app.

usage: android-licences.py
"""
import os
root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
def text(*path): return open(os.path.join(root, *path), encoding="utf-8").read().strip()
audio = ("AppleApp", "Resources", "AudioLicenses")
MIT = """Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files (the "Software"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE."""
parts = [
    ("BitChord Enhanced — GPL-3.0", "Made from BitChord for Apple platforms, © 2026 Martin BAGUMA, itself made from BitChord, © Kushagra Singh and BitChord contributors. The source is at github.com/dariussbezy/BitChord-Enhanced.\n\n" + text("LICENSE")),
    ("Orchard — AGPL-3.0", "Parts of the song analysis, by SFG545.\n\n" + text("LICENSES", "AGPL-3.0.txt")),
    ("LastWave-native", text(*audio, "Lastwave-license.txt")),
    ("Android and Kotlin libraries — Apache-2.0", "Jetpack Compose, Activity, Core, Lifecycle and Media3, © The Android Open Source Project. Kotlin, kotlinx.coroutines, kotlinx.serialization and Ktor, © JetBrains. OkHttp and Okio, © Square. Coil, © Coil Contributors. AndroidLiquidGlass (backdrop, shapes), © Kyant. Java Native Access, © Timothy Wall and others.\n\n" + text(*audio, "Apache-2.0.txt")),
    ("Framework7 Icons — MIT", "Copyright (c) 2016 Vladimir Kharlampidi\n\n" + MIT),
    ("Material Icons", text(*audio, "material-icons.txt")),
    ("Phosphor Icons — MIT", text(*audio, "PhosphorIcons-MIT.txt")),
    ("Inter — SIL Open Font License 1.1", text("LICENSES", "third-party", "Inter-OFL.txt")),
    ("Symphonia — MPL-2.0", text(*audio, "MPL-2.0.txt")),
    ("Opus — BSD-3-Clause", text(*audio, "BSD-3-Clause-Opus.txt")),
    ("Opus adapter for Symphonia — MIT", text(*audio, "MIT-Symphonia-Opus-Adapter.txt")),
    ("ebur128 — MIT", text(*audio, "ebur128-MIT.txt")),
    ("libsoxr — LGPL-2.1", text(*audio, "libsoxr-notice.txt") + "\n\n" + text(*audio, "libsoxr-LGPL-2.1.txt")),
    ("Models — MIT", text(*audio, "MIT-Model-Weights.txt")),
    ("yt-ejs", text(*audio, "yt-ejs-dependencies.txt")),
    ("Rust libraries", text(*audio, "Cargo-data-licenses.txt")),
]
path = os.path.join(root, "android/app/src/main/assets/licences.txt")
open(path, "w", encoding="utf-8").write("\n=====\n".join(name + "\n" + body for name, body in parts))
print(len(parts), "parts,", os.path.getsize(path) // 1024, "KB")
