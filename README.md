<h1 align="center">Empire Earth for Android</h1>

<p align="center">The original <b>Empire Earth</b> (2001) on an Android phone, with direct touch controls.</p>

<p align="center">
  <a href="https://github.com/play-empire-earth/empire-earth-android/releases/latest/download/EmpireEarth.apk"><b>Download the latest APK</b></a> ·
  <a href="https://ee-android.pages.dev/">Website</a> ·
  <a href="docs/HOW-IT-WORKS.md">How it works</a> ·
  <a href="docs/VERIFY.md">Verify your download</a> ·
  <a href="docs/ROADMAP.md">Roadmap</a> ·
  <a href="https://discord.gg/dHhvsrzCQk">Discord</a>
</p>

This app does not reimplement the game. It runs your copy of the original `Empire Earth.exe` on the phone:
Box64 translates the x86 game and Wine to ARM, Mesa draws it (on the GPU of phones with a supported Adreno, otherwise
in software), and the app shows the picture and turns touch into the game's own mouse and keys.

| | |
|---|---|
| Phones | Android 10 or newer, 64-bit ARM (v1.0.3 verified on Galaxy S10e / Android 12, v1.0.2 on Galaxy S9+ / Android 10; v1.0 verified on Pixel 9a / Android 16) |
| Download | an 11 MB app, then 570 MB of game and runtime on first start (about 2.5 GB on disk) |
| Plays | single player: random maps, campaigns, scenarios, saved games |
| Sound | sound effects and voices; the game's music option stays off ([why](docs/HOW-IT-WORKS.md#sound)) |
| Not supported | multiplayer (the game's online screen freezes under the app) |

## Install

1. On your phone, [download the latest APK from GitHub](https://github.com/play-empire-earth/empire-earth-android/releases/latest/download/EmpireEarth.apk). The [public website](https://ee-android.pages.dev/) serves the same APK without a GitHub sign-in.
2. Open `EmpireEarth.apk`. Android warns about apps from outside the Play Store and about apps built for an older
   Android; both are expected ([why target SDK 28](docs/HOW-IT-WORKS.md#why-target-sdk-28)).
3. Open Empire Earth, confirm you own the game and tap **Download**, then **Play**.

The [latest release](https://github.com/play-empire-earth/empire-earth-android/releases/latest) includes the signed APK and its [SHA-256 checksum](https://github.com/play-empire-earth/empire-earth-android/releases/latest/download/EmpireEarth.apk.sha256). See [Verify your download](docs/VERIFY.md) for the signing certificate and verification steps.

## Touch

| Gesture | Game input |
|---|---|
| Tap | left click exactly under the finger |
| Touch and hold | right click (move, gather, attack, rally point) |
| Drag | box select |
| Two-finger drag | pan the map |
| Pinch | zoom |
| Side keys | Menu (F10; hold to quit), keyboard, Enter, zoom, H (Capitol) |
| Back | Esc |

## What is in this repository

| Path | What |
|---|---|
| [`app/`](app) | the Android app (Kotlin, no third-party UI code) |
| [`app/src/main/jniLibs/`](app/src/main/jniLibs) | proot and its two libraries, prebuilt from Termux packages ([notices](THIRD-PARTY-NOTICES.md)) |
| [`tools/`](tools) | builds the download packs, the website upload and the [GPU driver](tools/gpu) the APK carries |
| [`site/`](site) | the download page at ee-android.pages.dev |
| [`touchtest/`](touchtest) | test-only helper that injects real multi-finger touch |

No game files are in this repository or in the APK. The packs the app downloads hold the runtime (Ubuntu arm64
userland, Box64, Wine) and the game files; you confirm you own the game before downloading.

## Build

```sh
./gradlew :app:testDebugUnitTest      # unit tests
./gradlew :app:assembleDebug          # app/build/outputs/apk/debug/app-debug.apk
```

Needs JDK 17 and the Android SDK (platform 35). Releases, packs and the website: [docs/RELEASING.md](docs/RELEASING.md).

## Related projects

- [OpenEE64](https://github.com/Empire-Unearthed/OpenEE64) — open-source re-implementation with a native C++/Vulkan Android port, PC asset conversion and NeoEE multiplayer support.
- [empire_earth_next](https://github.com/Protryon/empire_earth_next) — Rust + wgpu reconstruction focused on *The Art of Conquest*.

This app is independent from those projects and bundles none of their code; it runs the unmodified retail executable through Box64 and Wine so players without a PC can download and play on a phone with direct touch controls.

## Licence

The app's own code is [GPL-3.0-or-later](LICENSE). Bundled and downloaded open-source components keep their own
licences: [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md).

An independent, non-commercial project, not affiliated with, endorsed by or sponsored by the publishers or rights
holders of Empire Earth. Use requires a legitimately obtained copy of the game. Empire Earth is a trademark of its
owners and is used only to describe what the player's own copy is.
