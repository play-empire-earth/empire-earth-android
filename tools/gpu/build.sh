#!/usr/bin/env bash
# Build the GPU driver that the APK carries: Mesa's zink (OpenGL on Vulkan) and Turnip (Vulkan on Adreno 6xx and newer)
# for Android's /dev/kgsl-3d0, plus the self-test probe.c, all for the runtime's Ubuntu 24.04 glibc. They are named
# lib*.so so that Android installs them as real files. The CPU renderer stays the runtime's own Mesa.
#
#     tools/gpu/build.sh WORK        writes app/gpu/arm64-v8a; needs docker; about 10 minutes the first time
#
# JOBS (default 6) limits the compiler.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); out=$here/../../app/gpu/arm64-v8a; mkdir -p "$1" "$out"; work=$(cd "$1" && pwd); out=$(cd "$out" && pwd)
version=26.3.3 sha256=36d5dd6f96244ceb3ab27e93cd20da63c8c57800151d032955d4d7adc81df025
cd "$work"
[ -f mesa.tar.xz ] || curl -fsSL -o mesa.tar.xz "https://archive.mesa3d.org/mesa-$version.tar.xz"
echo "$sha256  mesa.tar.xz" | sha256sum -c -
[ -d mesa ] || { mkdir mesa.new; tar xf mesa.tar.xz -C mesa.new --strip-components=1; patch -p1 -d mesa.new < "$here/zink-fence-overflow.patch"; mv mesa.new mesa; }
docker build -q -t ee-gpu "$here"
docker run --rm -i -u "$(id -u):$(id -g)" -e HOME=/tmp -e JOBS="${JOBS:-6}" -e V=$version -v "$work:/w" -v "$here:/src:ro" -v "$out:/out" ee-gpu sh -eu <<'BUILD'
cd /w/mesa
[ -f ../build/build.ninja ] || meson setup ../build --cross-file /src/cross.txt --buildtype release -Db_ndebug=true \
  -Dplatforms=x11 -Dgallium-drivers=zink -Dvulkan-drivers=freedreno -Dfreedreno-kmds=kgsl -Dllvm=disabled -Dglvnd=enabled \
  -Degl=enabled -Dglx=dri -Dgbm=disabled -Dgles1=disabled -Dgles2=disabled -Dvulkan-layers= -Dvideo-codecs= -Dvalgrind=disabled \
  -Dlibunwind=disabled -Dlmsensors=disabled -Dbuild-tests=false
ninja -j"$JOBS" -C ../build src/egl/libEGL_mesa.so.0.0.0 src/gallium/targets/dri/libgallium-$V.so src/freedreno/vulkan/libvulkan_freedreno.so
cd ../build/src
strip=aarch64-linux-gnu-strip
$strip -o /out/libgallium-$V.so gallium/targets/dri/libgallium-$V.so
$strip -o /out/libvulkan_freedreno.so freedreno/vulkan/libvulkan_freedreno.so
$strip -o /out/libEGL_mesa.so egl/libEGL_mesa.so.0.0.0
patchelf --set-rpath '$ORIGIN' /out/libEGL_mesa.so
aarch64-linux-gnu-gcc -O2 -s -Wall -o /out/libgpu-probe.so /src/probe.c -lEGL -lGL -lX11
chmod 755 /out/*.so
BUILD
