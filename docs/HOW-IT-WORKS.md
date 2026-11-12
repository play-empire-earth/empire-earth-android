# How it works

The app runs the original `Empire Earth.exe` on a phone with direct touch controls.
Verified on a physical Pixel 9a (Tensor G4, 8 GB, Android 16). Download page: https://ee-android.pages.dev.

    APK (Kotlin, 3 MB) ─ proot (from the APK's native libraries)
                         └ Ubuntu arm64 rootfs ─ Xvfb + Mesa llvmpipe ─ Box64 ─ Wine 11 (new WoW64) ─ Empire Earth.exe
    framebuffer file (Xvfb -fbdir) → GameView (OpenGL ES texture, 4:3 letterbox)
    touch → Gestures → GameInput: cursor written into the game's memory, buttons and keys through XTEST

## Player flow

1. Install `EmpireEarth.apk` (Android 10+, arm64). Android warns about apps from outside the Play Store and about
   apps built for an older Android; both are expected (see "Why target SDK 28").
2. Confirm ownership and tap **Download**: three packs, 567 MB, verified part by part and resumable. About 2.5 GB
   on disk. About 2.5 minutes on Wi-Fi.
3. **Play**. The first start takes about two minutes (Wine updates its prefix once), later starts about 40 seconds.

## Touch

| Gesture | Game input |
|---|---|
| Tap | left click exactly under the finger |
| Touch and hold | right click there (move, gather, attack, rally point) |
| Drag | left-button drag (box select) |
| Two-finger drag | pan the map (the game's middle-button grab scroll) |
| Pinch | zoom (mouse wheel) |
| Quick two-finger tap | right click |
| Side keys | Menu (Esc; hold to quit the game), keyboard, Enter, zoom +/−, H (Capitol) |
| Back | Esc |

The game reads a relative DirectInput mouse and draws its own cursor, so X pointer positions mean nothing to it.
`Empire Earth.exe` 2.00 keeps a pointer to its cursor object at `0x9197a8`; the position is two floats at +4 in
game-window pixels. `GameCursor` writes them through `/proc/PID/mem` (Box64 maps the 32-bit game at its own
addresses), which puts the cursor exactly under the finger; a click is held 110 ms because the game samples the
buttons once per frame.

## The settings that decide whether it runs

Each fails without a useful error. `Session.kt` and the packs apply all of them.

| Setting | Without it |
|---|---|
| Wine virtual desktop (`explorer /desktop=EE,1024x768`) | no usable display mode; crash before the menu |
| An audio output device (null ALSA sink, `/etc/asound.conf` in the rootfs) | the game exits silently |
| `BOX64_DYNAREC_X87DOUBLE=1` | menus draw, the 3D world is black |
| The game's `Music Enabled` option 0 (reset before every start) | Wine `dmime` page fault 7–9 minutes into a match under Box64 |
| `redist/` (Miles sound providers) kept in the game folder | page fault in `Miles Sound System Mixer.dll` about 2 minutes in |

`FASTROUND`, `FASTNAN` and `X87_NO80BITS` stay off as the fidelity baseline requires.

## Why target SDK 28

The game runs from the app's private storage under proot. Android only lets apps that target SDK 28 or lower
execute files there (the same reason Termux targets 28). It installs fine from a link; the Play Store would refuse it.

## Verified on 2026-11-11 (Pixel 9a)

- Fresh install from https://ee-android.pages.dev: packs downloaded and installed in about 2.5 minutes.
- Touch through the phone's input system (`adb shell input`, `touchtest`): menus → Single Player → Random Map →
  Start; box select of three citizens, hold to move them, two-finger pan, pinch in and out, H, the game's Exit
  Game and hold-Menu → Quit both return to the app's Play screen with no processes left.
- `./gradlew :app:testDebugUnitTest`: 8 tests pass.

## Known limits

- No sound yet (null audio device).
- Single player only. The game's Multiplayer button opens the old Sierra online screen, which freezes under the
  app (deadlock in the online add-on); hold Menu to quit.
- Software rendering: matches load in under a minute when the phone has free memory, much slower when it has not.
