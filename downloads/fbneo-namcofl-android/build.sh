#!/bin/bash
# Build the fbneo_namcofl core for the cabinet (Android, armeabi-v7a): FBNeo with only the
# Namco System FL board in it, which stock FBNeo doesn't have, for Final Lap R.
# The game's own seat motion signal goes to the Wheel Bridge (0.5) as wheel feedback.
# Sets: finalapr, finalapr1, finalaprj, finalaprj1, each with namcoc75.zip beside it.
# Usage: build.sh [empty work directory]
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
ndk=${ANDROID_NDK:-$HOME/Library/Android/sdk/ndk/28.2.13676358}
rev=463c546b4d200d5c6b56139b1dd04a1cfea9ed4e
work=${1:-$(mktemp -d)}
mkdir -p "$work"
[ -z "$(ls -A "$work")" ] || { echo "$work isn't empty" >&2; exit 1; }
cd "$work"
git init -q
git fetch -q --depth 1 https://github.com/libretro/FBNeo.git "$rev"
git checkout -q FETCH_HEAD
git apply --whitespace=nowarn "$here/namco-system-fl.patch"
cd src/burner/libretro
make SUBSET=namcofl REGEN_HEADERS=0 generate-files
"$ndk/ndk-build" -j"$(sysctl -n hw.ncpu)" NDK_PROJECT_PATH="$PWD" APP_BUILD_SCRIPT="$PWD/jni/Android.mk" \
  NDK_APPLICATION_MK="$PWD/jni/Application.mk" SUBSET=namcofl APP_ABI=armeabi-v7a APP_PLATFORM=android-21 \
  APP_CFLAGS="-O3 -mcpu=cortex-a53 -mfpu=neon-fp-armv8 -fno-math-errno -Wno-everything"
cp libs/armeabi-v7a/libretro.so "$here/fbneo_namcofl_libretro_android.so"
