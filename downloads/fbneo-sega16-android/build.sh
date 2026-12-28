#!/bin/bash
# Build the fbneo_sega16 core for the cabinet (Android, armeabi-v7a): FBNeo with only Sega's X Board and
# the boards that share its code, for Super Monaco GP (smgpd). The game's own steering wheel motor is
# sent to the Wheel Bridge (0.5). It has the Cyclone CPU core, and keeps the name FinalBurn Neo, so it
# uses the same options and saves as the stock core.
# Usage: build.sh [empty work directory]
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
ndk=${ANDROID_NDK:-$HOME/Library/Android/sdk/ndk/28.2.13676358}
rev=b59dfeaced5f1e5f20c7ce3dbc3d063361fab7a6
work=${1:-$(mktemp -d)}
mkdir -p "$work"
[ -z "$(ls -A "$work")" ] || { echo "$work isn't empty" >&2; exit 1; }
cd "$work"
git init -q
git fetch -q --depth 1 https://github.com/libretro/FBNeo.git "$rev"
git checkout -q FETCH_HEAD
git apply --whitespace=nowarn "$here/super-monaco-gp.patch"
cd src/burner/libretro
make SUBSET=sega16 REGEN_HEADERS=0 generate-files
"$ndk/ndk-build" -j"$(sysctl -n hw.ncpu)" NDK_PROJECT_PATH="$PWD" APP_BUILD_SCRIPT="$PWD/jni/Android.mk" \
  NDK_APPLICATION_MK="$PWD/jni/Application.mk" SUBSET=sega16 APP_ABI=armeabi-v7a APP_PLATFORM=android-21 \
  APP_CFLAGS="-O3 -mcpu=cortex-a53 -mfpu=neon-fp-armv8 -fno-math-errno -Wno-everything"
cp libs/armeabi-v7a/libretro.so "$here/fbneo_sega16_libretro_android.so"
