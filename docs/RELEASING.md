# Releasing

## App

1. Raise `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Build the GPU driver into `app/gpu/` (not in Git; a release build refuses to run without it):

   ```sh
   tools/gpu/build.sh /path/to/work       # Mesa from its release tarball, cross-compiled in Docker
   ```

3. Build and sign (the keystore and its password live outside Git):

   ```sh
   EE_KEYSTORE=/path/ee-release.jks EE_KEYSTORE_PASSWORD=… ./gradlew :app:testDebugUnitTest :app:assembleRelease &&
     cp app/build/outputs/apk/release/app-release.apk EmpireEarth.apk &&
     sha256sum EmpireEarth.apk > EmpireEarth.apk.sha256
   ```

4. Tag and publish the release with both files:

   ```sh
   gh release create vX.Y EmpireEarth.apk EmpireEarth.apk.sha256 --title "Empire Earth for Android X.Y" --notes "…SHA-256…"
   ```

5. Put the same `EmpireEarth.apk` on the website (below) and check it with [VERIFY.md](VERIFY.md).

## Packs

```sh
python3 tools/build_packs.py STACK OUT     # runtime / prefix / game packs (zstd, 24 MiB parts); needs zstd, aarch64-linux-gnu-gcc
```

`STACK` holds an Ubuntu 24.04 arm64 root with the display packages (`software-display/display-root`), Box64 0.4.5
with its glibc (`glibc/`), Wine 11.0 amd64 new-WoW64 (`wine-full/`), a Wine prefix (`glibc/wine-prefix-console`) and
an installed Empire Earth 2.00 (`game-test/Empire Earth`). The app installs a pack again only when its SHA-256 changes.

## Our Wine files

`app/src/main/assets/rootfs/opt/wine` holds `wineserver` (arm64), `ddraw.dll` and `wined3d.dll` (32-bit). After
changing `tools/wine/ee.patch`, rebuild them with `tools/wine/build.sh WORKDIR`; the pack builder uses the same files.

## Website

```sh
python3 tools/stage_site.py OUT/ EmpireEarth.apk SITE      # checks every part against the manifest
wrangler pages deploy SITE --project-name ee-android --branch main
```

## Native libraries

`app/src/main/jniLibs/arm64-v8a/` holds Termux's `proot` 5.1.107-102 (`libproot.so`, `libproot-loader.so`),
`libtalloc` 2.5.0 and `libandroid-shmem` 0.7, renamed to `lib*.so` so Android installs them as executables and given
`RUNPATH $ORIGIN` with `patchelf`. Sources: the Termux packages of those versions
([termux-packages](https://github.com/termux/termux-packages)).

## Tests

```sh
./gradlew :app:testDebugUnitTest                            # gestures, tar extraction, sound pump
./gradlew :app:connectedDebugAndroidTest                    # GameAudio on a device or emulator
```

`GameAudioDeviceTest#holdForHostFeed` (`-e holdSeconds N`) keeps the app's sound FIFO playing so a host can feed it
the real game's sound with `adb exec-in run-as com.aryanpoonacha.empireearth sh -c 'cat > files/x/snd'`.

## Testing on a phone

`touchtest` injects real two-finger touch (adb's `input` has one finger):
`am instrument -w -e gesture pan|pinch|tap2 -e args "…" com.aryanpoonacha.empireearth.touchtest/.TouchInjector`.
Debug builds started with `--ez overLock true` show over the lock screen for automated checks; release builds never do.
