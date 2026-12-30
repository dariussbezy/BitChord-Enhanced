# Building BitChord Enhanced

## The IPA

**On Codemagic:** connect this repository and start the `iPhone IPA` workflow. [`codemagic.yaml`](codemagic.yaml) has every step. The IPA and its `release.json` are among the build's artifacts.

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

The code for iPad and Mac is still in the project, but this version is made for and used on iPhone.

## The APK

**On Codemagic:** add a keystore named `bitchord_enhanced` under Code signing identities, Android keystores, and start the `Android APK` workflow. Android takes an update only from the same key, so keep it.

**On any computer** with JDK 21, Rust through `rustup`, and the Android SDK with platform 37.2, build-tools 36, CMake 3.22.1 and NDK 27:

```sh
./scripts/build-android-core.sh
cd android
./gradlew :app:assembleDebug
```

## Publishing a version

The apps find updates by the tag and the files of a release, so both have to be right.

1. Raise the version. iPhone: `MARKETING_VERSION` and `CURRENT_PROJECT_VERSION` in [`AppleApp/project.yml`](AppleApp/project.yml). Android: `versionName` and `versionCode` in [`android/app/build.gradle.kts`](android/app/build.gradle.kts). The build number and the version code only ever go up.
2. Build both, and write the notes in [`release-notes`](release-notes).
3. Create a release with the tag `v` and the version, such as `v1.0.1`, with these files, under the names they were built with:
   - `BitChord-1.0.1-build29-ios-unsigned.ipa` and the `release.json` that came with it;
   - `BitChord-Enhanced-1.0.1.apk`.
4. Leave **Set as the latest release** on and **Set as a pre-release** off.

A version for one kind of phone only is fine: the other one passes over it. A beta has the tag `beta-v1.1.0` and is a pre-release. It is offered only to those who chose the Beta channel.

`models-v1` and `lyrics-writer-v1` are not versions. They hold what the apps download, and have to stay, as pre-releases, under these names.

After a release, the `Install site` workflow renews the page and the source for signing apps, once GitHub Pages is switched on for this repository.
