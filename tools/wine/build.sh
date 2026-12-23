#!/usr/bin/env bash
# Builds the three Wine 11.0 files the app carries, with ee.patch applied:
#   wineserver  native arm64 (the rest of Wine stays amd64 and runs under Box64)
#   ddraw.dll, wined3d.dll   32-bit, without the waits that made the game, Direct3D and drawing take turns
#   tools/wine/build.sh WORKDIR
# Needs curl, make, flex, bison, clang + lld + llvm (PE), aarch64-linux-gnu-gcc and glibc 2.39 or older for arm64.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); out=$here/../../app/src/main/assets/rootfs/opt/wine
mkdir -p "$1"; cd "$1"
export PATH=$(ls -d /usr/lib/llvm*/bin | tail -1):$PATH
sha=c07a6857933c1fc60dff5448d79f39c92481c1e9db5aa628db9d0358446e0701
[ -f wine.tar.xz ] || curl -fsSLo wine.tar.xz https://dl.winehq.org/wine/source/11.0/wine-11.0.tar.xz
echo "$sha  wine.tar.xz" | sha256sum -c -
rm -rf src pe server; mkdir -p src pe server
tar xf wine.tar.xz -C src --strip-components=1
patch -d src -p1 < "$here/ee.patch"
common=(--without-x --without-freetype --without-gnutls --disable-tests)

(cd pe && ../src/configure --enable-archs=i386,x86_64 "${common[@]}" >configure.log
 make -j"${JOBS:-4}" dlls/ddraw/i386-windows/ddraw.dll dlls/wined3d/i386-windows/wined3d.dll >make.log)
(cd server && ../src/configure --host=aarch64-linux-gnu --with-wine-tools=../pe "${common[@]}" >configure.log
 mkdir obj
 for c in ../src/server/*.c; do
   aarch64-linux-gnu-gcc -O2 -Iinclude -I../src/include -I../src/server -D__WINESRC__ -D__WINE_PURE_UNIX__ \
     -DWINE_UNIX_LIB -DBINDIR='"/opt/wine/bin"' -DDATADIR='"/opt/wine/share"' -DLIBDIR='"/opt/wine/lib"' \
     -fno-strict-aliasing -c -o "obj/$(basename "$c" .c).o" "$c"
 done
 aarch64-linux-gnu-gcc -s -o wineserver obj/*.o)

mkdir -p "$out/bin" "$out/lib/wine/i386-windows"
for d in ddraw wined3d; do llvm-strip --strip-debug -o "$out/lib/wine/i386-windows/$d.dll" "pe/dlls/$d/i386-windows/$d.dll"; done
cp server/wineserver "$out/bin/wineserver"
sha256sum "$out/bin/wineserver" "$out"/lib/wine/i386-windows/*.dll
