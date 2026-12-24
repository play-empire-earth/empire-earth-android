# How it works

The app runs the original `Empire Earth.exe` on a phone with direct touch controls.
Verified on Galaxy S9+ (Snapdragon 845, Android 10) and Galaxy S10e (Snapdragon 855, Android 12), and v1.0 on Pixel 9a (Tensor G4, 8 GB, Android 16). Download page: https://ee-android.pages.dev.

    APK (Kotlin, 11 MB) ─ proot (from the APK's native libraries)
                         └ Ubuntu arm64 rootfs ─ Xvfb + Mesa (GPU or CPU) ─ Box64 ─ Wine 11 (new WoW64) ─ Empire Earth.exe
    framebuffer file (Xvfb -fbdir) + X DAMAGE events → GameView (OpenGL ES texture, 4:3 letterbox)
    touch → Gestures → GameInput: cursor written into the game's memory, buttons and keys through XTEST
    Wine → ALSA → FIFO (/tmp/snd) → GameAudio → AudioTrack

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
| Two-finger drag | pan the map: `GameCursor.pan` writes the camera position; the game's own middle-button grab scroll, which moves in jumps, is the fallback |
| Pinch | zoom (mouse wheel) |
| Quick two-finger tap | right click |
| Side keys | Menu (F10; hold to quit the game), keyboard, Enter, zoom +/−, H (Capitol) |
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
| An audio output device (ALSA into the app's FIFO, `/etc/asound.conf` in the rootfs) | the game exits silently |
| `BOX64_DYNAREC_X87DOUBLE=1` | menus draw, the 3D world is black |
| The game's `Music Enabled` option 0 (reset before every start) | Wine `dmime` page fault 7–9 minutes into a match under Box64 |
| `redist/` (Miles sound providers) kept in the game folder | page fault in `Miles Sound System Mixer.dll` about 2 minutes in |

`FASTROUND`, `FASTNAN` and `X87_NO80BITS` stay off as the fidelity baseline requires. `Session.kt` pins `MALLOC_ARENA_MAX=2` (about 30 MiB less RSS on a Galaxy S9+), and `Launch.kt` saves startup failures and log tails for a one-shot report if initialization is interrupted.

## Speed

llvmpipe draws every pixel on the CPU, so drawing decides the frame rate. A frame is a chain: the game's thread, Wine's
Direct3D thread, then llvmpipe's threads. What keeps the chain short:

| Choice | Why |
|---|---|
| `LP_NUM_THREADS` = every core, set free by `Session.spreadDrawing` | two threads (v1.0.2 on 4 GB phones) saved about 25 MiB and cost a third of the frame rate |
| Everything but drawing on the fast cores (`Session.fastCores`, `EE_CORES` for our native arm64 `wineserver`) | on the slow cores the many short hand-offs between threads are slow. Wine's own server pins every thread to the cores awake when it starts, and Android parks idle ones, so the app names them. Phones with fewer than four faster cores use all: on two (imitated on a Galaxy S9+) a match took 80 s to load instead of 45 |
| Our `ddraw.dll` and `wined3d.dll` | the game's thread waited for the Direct3D thread about 40 000 times a second: after every blit, twice for every vertex buffer it read from system memory, and once per frame for its cursor image. Now it waits only when the data is really in use |
| Four Windows services off, `explorer.exe` by its full path | the game needs neither the services nor the `start.exe` that Wine puts in between: about 250 MiB less summed RSS at the menu on a Galaxy S9+ |
| Quit sends the game SIGQUIT first | Box64 then writes its translated code to `/ee/home/.cache/box64`, so the next start does not translate it again |

The three files are Wine 11.0 with `tools/wine/ee.patch`, built by `tools/wine/build.sh`. The APK carries them in
`assets/rootfs` and `Session` puts them into the runtime, so a fix needs no new runtime pack.

Measure real frames, not the view's: count `eglSwapBuffers` calls in the game (Wine 11 presents through EGL), and find
waits with `WINEDEBUG=+d3d_perf`. Tried on a Galaxy S9+ without success: a Box64 build from December 2026,
`BOX64_DYNAREC_BIGBLOCK=3`, Mesa 25.2, sleeping instead of yielding while the game waits for Direct3D (half the frame rate), the
game's "Direct3D Hardware TnL" renderer (28 % slower), 32-bit colour (no faster, 60 MiB more), `csmt=0` (crashes).

## Graphics

The game draws with Direct3D 7, which Wine's wined3d turns into OpenGL. Two Mesa drivers can carry that out:

- **GPU**: zink (OpenGL on Vulkan) on Turnip (Vulkan on Adreno), talking to Qualcomm's `/dev/kgsl-3d0`, which Android
  lets every app open. The APK carries this driver ([tools/gpu](../tools/gpu)); `Session` binds the APK's native
  library folder into the rootfs at `/opt/ee/gpu`.
- **CPU**: llvmpipe from the runtime pack. It works on every phone.

`Graphics.kt` picks one at every start. Before the game, `libgpu-probe.so` opens a window as Wine does, draws eight
textured, blended and depth-tested frames, and compares pixels in the back buffer and on the X screen (about a second).
Anything but the right picture within 15 seconds (an older Adreno, a driver bug) means the CPU for this start. Phones without
an Adreno GPU (Mali, PowerVR) skip the test and always use the CPU.

If a start on the GPU fails the test, crashes (Wine's log tells; its exit code is 0 either way) or never reaches the menu, the
next start uses the CPU; the one after tries the GPU again, and a second failure keeps the CPU until the app is updated.
Quitting while the game loads counts for neither side. No test sees a picture that is wrong or freezes later, so the first
screen has a switch between the two. The probe's verdict is in `gpu.log` and in the failure report.

Settings the GPU path depends on:

| Setting | Without it |
|---|---|
| `LIBGL_KOPPER_DRI2=1` and `MESA_VK_WSI_DEBUG=sw` | frames are drawn but never reach the window (Xvfb has no DRI3); `noshm` is a precaution, since Android has no System V shared memory |
| `zink-fence-overflow.patch` | wined3d's "infinite" fence waits expire at once and the game stalls at its first screen |
| the game's plain `Direct3D` renderer | its `Direct3D Hardware TnL` renderer draws correctly but runs three times slower |

Mesa 26.3.3's Turnip knows Adreno 6xx, 7xx and 8xx. Adreno 5xx and older use the CPU. The picture is copied from
the GPU to Xvfb and uploaded again by `GameView`; `ScreenChanges` triggers that upload once per new picture.

## Sound

Wine plays through ALSA. `Session` writes the rootfs's `/etc/asound.conf` before every start:

    pcm.!default { type plug; slave { pcm "ee"; format S16_LE; rate 48000; channels 2 } }
    pcm.ee { type file; slave.pcm { type null }; file "/tmp/snd"; format "raw" }

`plug` converts whatever Wine plays to 48 kHz 16-bit stereo, `file` writes it into a FIFO and `null` stands in for a
sound card. `GameAudio` creates the FIFO, opens it read-write (the game's open never waits for a reader and the read
never sees end-of-file between streams), shrinks the pipe to 16 KiB on Android 11+ (Android 10 keeps the default
64 KiB) and plays it through an `AudioTrack`. The null device has no clock, so the AudioTrack sets the pace: a full
pipe makes Wine wait. The reader waits in `Os.poll` beside a wake pipe and writes with `WRITE_NON_BLOCKING`, so
stopping never waits on the game or the AudioTrack. Sound mutes while the game is off screen and the volume keys set it.

The game's music stays off: under Box64, Wine's DirectMusic (`dmime`) page-faults 7–9 minutes into a match.
Sound effects, voices and the intro movies play.

## Why target SDK 28

The game runs from the app's private storage under proot. Android only lets apps that target SDK 28 or lower
execute files there (the same reason Termux targets 28). It installs fine from a link; the Play Store would refuse it.

## Verified on 2026-11-11 (Pixel 9a)

- Fresh install from https://ee-android.pages.dev: packs downloaded and installed in about 2.5 minutes.
- Touch through the phone's input system (`adb shell input`, `touchtest`): menus → Single Player → Random Map →
  Start; box select of three citizens, hold to move them, two-finger pan, pinch in and out, H, the game's Exit
  Game and hold-Menu → Quit both return to the app's Play screen with no processes left.
- `./gradlew :app:testDebugUnitTest`: 8 tests pass.

## Sound verified on 2026-11-11 (no phone yet)

- Desktop Wine 11 with the app's ALSA configuration: intro movies, menu clicks, match ambience and unit voices reach
  the FIFO at the playing speed, with no gaps once the stream opens.
- The phone runtime (the published packs: Box64, Wine, Ubuntu arm64 ALSA) under qemu-aarch64 with the app's
  configuration: the intro's sound reaches the FIFO.
- Android 17 emulator: `GameAudioDeviceTest` passes (3 s of sound written at the playing speed, prompt stop), and the
  real game's sound fed into the app's FIFO comes out of the emulator's speaker (envelope correlation 0.80).
- Not yet on a physical phone; the emulator cannot run proot (its ARM translation does not support ptrace).

## Known limits

- No music: the game's music option stays off (see Sound).
- Single player only. The game's Multiplayer button opens the old Sierra online screen, which freezes under the
  app (deadlock in the online add-on); hold Menu to quit.
- Software rendering: matches load in under a minute when the phone has free memory, much slower when it has not.

## Campaign selection

All 29 historical campaign missions are selectable from the first launch; the tutorial already lists all eight
lessons. `campaigns.tsv` binds the shipped campaign archives to their native scenario names and signed checksums.
The pack builder seeds native selection records for new installations. Before each launch, the app also fills
missing selection records in every local user profile, so existing installations receive the same defaults.
Existing civilization records and points remain intact, with an original `.ssa.before-unlock` backup made before
the first update. Newly selectable missions receive a neutral civilization and zero earned points; unlocking
selection does not grant campaign rewards. Saved games and original game assets are untouched.

## Related community ports

- [Empire-Unearthed/OpenEE64](https://github.com/Empire-Unearthed/OpenEE64) (open-source re-implementation with a native C++/Vulkan Android port supporting Classic, AoC and NeoEE multiplayer from converted retail files)
- [Protryon/empire_earth_next](https://github.com/Protryon/empire_earth_next) (Rust + wgpu AoC reconstruction)
