# Third-party notices

The app's own code is GPL-3.0-or-later (`LICENSE`). These components keep their own licences.

## In the APK

| Component | Version | Licence | Source |
|---|---|---|---|
| proot (`libproot.so`, `libproot-loader.so`) | Termux 5.1.107-102 | GPL-2.0 | https://github.com/termux/proot |
| talloc (`libtalloc.so`) | 2.5.0 | LGPL-3.0 | https://www.samba.org/ftp/talloc/ |
| libandroid-shmem (`libandroid-shmem.so`) | 0.7 | BSD-3-Clause | https://github.com/termux/libandroid-shmem |
| Wine (`wineserver`, `ddraw.dll`, `wined3d.dll`) | 11.0 with `tools/wine/ee.patch` | LGPL-2.1-or-later | https://gitlab.winehq.org/wine/wine; build: `tools/wine/build.sh` |
| zstd-jni | 1.5.6-9 | BSD-2-Clause | https://github.com/luben/zstd-jni |
| Mesa: zink, Turnip, EGL (`libgallium-*.so`, `libvulkan_freedreno.so`, `libEGL_mesa.so`) | 26.3.3 with [one patch](tools/gpu/zink-fence-overflow.patch) | MIT and [others](https://docs.mesa3d.org/license.html) | https://archive.mesa3d.org/mesa-26.3.3.tar.xz |

The APK holds the notices of Mesa and Wine as `assets/licences/mesa.txt` and `wine.txt`. The Mesa libraries are built by
[tools/gpu/build.sh](tools/gpu/build.sh), which also collects their notices. The other native libraries are the Termux builds of those versions, renamed and given `RUNPATH $ORIGIN`
([termux-packages](https://github.com/termux/termux-packages) has the build recipes).

## In the downloaded runtime pack

| Component | Version | Licence | Source |
|---|---|---|---|
| Box64 | 0.4.5 | MIT | https://github.com/ptitSeb/box64 |
| Wine | 11.0 | LGPL-2.1-or-later | https://gitlab.winehq.org/wine/wine |
| glibc (Box64's loader) | as built for Box64 | LGPL-2.1-or-later | https://sourceware.org/glibc/ |
| Ubuntu 24.04 arm64 packages (X.Org Xvfb 21.1.12, Mesa, ALSA, fonts and their dependencies) | Ubuntu 24.04 | each package's own; see `/usr/share/doc/*/copyright` in the runtime | https://packages.ubuntu.com/noble/ |

## Game files

Empire Earth's files are not open source and are not in this repository. The game pack serves a player who confirms
they own the game.
