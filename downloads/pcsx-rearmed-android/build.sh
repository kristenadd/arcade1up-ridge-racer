#!/bin/bash
# Build the pcsx_rearmed_wheel core for the cabinet (Android, armeabi-v7a): the PCSX ReARMed the
# cabinet has (r26 e18c574), plus the PlayStation games' own controller vibration sent to the
# Wheel Bridge (0.5) as wheel feedback. libpcsxcore/wheel_ps1.c in the patch lists the discs.
# It's also called PCSX-ReARMed inside, so it uses the stock core's options, remaps and saves.
# Usage: build.sh [empty work directory]
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
ndk=${ANDROID_NDK:-$HOME/Library/Android/sdk/ndk/28.2.13676358}
rev=e18c57469424764a191275868fa292da5899cb42
work=${1:-$(mktemp -d)}
mkdir -p "$work"
[ -z "$(ls -A "$work")" ] || { echo "$work isn't empty" >&2; exit 1; }
cd "$work"
git init -q
git fetch -q --depth 1 https://github.com/libretro/pcsx_rearmed.git "$rev"
git checkout -q FETCH_HEAD
git submodule --quiet update --init --recursive --depth 1
git apply --whitespace=nowarn "$here/wheel-feedback.patch"
"$ndk/ndk-build" -j"$(sysctl -n hw.ncpu)" NDK_PROJECT_PATH="$PWD" APP_BUILD_SCRIPT="$PWD/jni/Android.mk" \
  NDK_APPLICATION_MK="$PWD/jni/Application.mk" APP_ABI=armeabi-v7a APP_PLATFORM=android-21
cp libs/armeabi-v7a/libretro.so "$here/pcsx_rearmed_wheel_libretro_android.so"
