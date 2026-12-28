#!/bin/bash
# Build the flycast_wheel core for the cabinet (Android, armeabi-v7a): the stock Flycast the cabinet has
# (v2.7-124, ec8e714), plus the Dreamcast vibration pack sent to the Wheel Bridge (0.5) as wheel feedback.
# Only for 18 Wheeler, which Flycast Lite (../flycast-lite-android) draws without its text. The patch also
# turns that game's own Vibration option on in its memory.
# It's also called Flycast inside, so it uses the stock core's options, remaps and saves.
# Needs cmake and ninja. Usage: build.sh [empty work directory]
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
ndk=${ANDROID_NDK:-$HOME/Library/Android/sdk/ndk/29.0.14206865}
rev=ec8e7148994762bc5f6778add4f460558a19c96a
work=${1:-$(mktemp -d)}
mkdir -p "$work"
[ -z "$(ls -A "$work")" ] || { echo "$work isn't empty" >&2; exit 1; }
cd "$work"
git init -q
git fetch -q --depth 1 https://github.com/flyinghead/flycast.git "$rev"
git checkout -q FETCH_HEAD
git submodule --quiet update --init --recursive --depth 1
git apply --whitespace=nowarn "$here/wheel-feedback.patch"
# As upstream's .gitlab-ci.yml. On a Mac, CMakeLists.txt would otherwise build for the Mac's processors.
cmake -G Ninja -B build -DCMAKE_BUILD_TYPE=Release -DLIBRETRO=ON -DUSE_OPENMP=OFF -DCMAKE_OSX_ARCHITECTURES= \
  -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" -DANDROID_PLATFORM=android-21 \
  -DANDROID_STL=c++_static -DANDROID_ABI=armeabi-v7a -DANDROID_ARM_MODE=arm -DANDROID_WEAK_API_DEFS=ON
cmake --build build --target flycast_libretro
"$(echo "$ndk"/toolchains/llvm/prebuilt/*/bin/llvm-strip)" build/flycast_libretro.so \
  -o "$here/flycast_wheel_libretro_android.so"
