#!/bin/bash
# Build supreme-runout's Flycast Lite for the cabinet (Android, armeabi-v7a).
# Usage: build.sh [empty work directory]
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
src=${RUNOUT_SRC:-$here/../../../supreme-runout/sources}
ndk=${ANDROID_NDK:-$HOME/Library/Android/sdk/ndk/28.2.13676358}
work=${1:-$(mktemp -d)}
[ -z "$(ls -A "$work" 2>/dev/null)" ] || { echo "$work isn't empty" >&2; exit 1; }
mkdir -p "$work"
(cd "$src" && shasum -a 256 -c SHA256SUMS | grep flycast)
tar -xzf "$src/flycast.tar.gz" -C "$work"
cd "$work/flycast"
# ndk-build's release default is -Oz; upstream's cabinet build uses -O3-class flags.
sed -i.bak 's|^LOCAL_CFLAGS .*|LOCAL_CFLAGS       := $(COREFLAGS) $(CFLAGS) -O3 -mcpu=cortex-a53 -mfpu=neon-fp-armv8 -fno-strict-aliasing|' jni/Android.mk
# The bundled libzip and zlib call POSIX functions without unistd.h, an error in current clang.
sed -i.bak2 '/^LOCAL_CXXFLAGS /i\
LOCAL_CONLYFLAGS   := -include unistd.h
' jni/Android.mk
# The recompilers' code buffers sit in .text, which makes that segment writable and executable.
# Android refuses to load that (RetroArch targets SDK 28). Put them in .bss; they're made
# executable at run time anyway.
sed -i.bak 's/^#if defined(_WIN32) || FEAT_SHREC != DYNAREC_JIT$/#if defined(_WIN32) || defined(__ANDROID__) || FEAT_SHREC != DYNAREC_JIT/' core/hw/sh4/dyna/driver.cpp
perl -0pi.bak -e 's/#ifdef _WIN32\n(u8 ARM7_TCB)/#if defined(_WIN32) || defined(__ANDROID__)\n$1/' core/hw/arm7/arm7.cpp
grep -q '__ANDROID__) || FEAT_SHREC' core/hw/sh4/dyna/driver.cpp
grep -q '^#if defined(_WIN32) || defined(__ANDROID__)$' core/hw/arm7/arm7.cpp
# Full speed on the cabinet: parses the display lists on their own thread, queues finished frames
# and merges draw calls. Build with CABFLAGS=-DCABPROF to log timings, or with
# CABFLAGS="-DCABPROF -DCABCOMPARE" to compare the picture with the unmerged one.
patch -p1 -s < "$here/cabinet-speed.patch"
# The Dreamcast games' own vibration goes to the Wheel Bridge (0.5) as wheel feedback. It needs the core
# option reicast_enable_purupuru. Four games have a Vibration option of their own, off by default: the
# patch turns it on in their memory.
patch -p1 -s < "$here/wheel-feedback.patch"
"$ndk/ndk-build" -j"$(sysctl -n hw.ncpu)" NDK_PROJECT_PATH="$PWD" APP_BUILD_SCRIPT="$PWD/jni/Android.mk" \
  NDK_APPLICATION_MK="$PWD"/jni/Application.mk APP_ABI=armeabi-v7a APP_PLATFORM=android-28 \
  HAVE_VULKAN=0 HAVE_OIT=0 HAVE_TEXUPSCALE=0 ENABLE_MODEM=0 'GIT_VERSION=" 8e4fa54"' "APP_CFLAGS=${CABFLAGS:-}"
readelf=$(echo "$ndk"/toolchains/llvm/prebuilt/*/bin/llvm-readelf)
if "$readelf" -lW libs/armeabi-v7a/libretro.so | grep -E 'LOAD.* RWE '; then
  echo "writable and executable segment: Android won't load this" >&2; exit 1
fi
cp libs/armeabi-v7a/libretro.so "$here/flycast_lite_libretro_android.so"
