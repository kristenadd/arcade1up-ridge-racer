#!/bin/bash
# Build two MAME 2003-Plus cores for the cabinet (Android, armeabi-v7a):
#   mame2003_plus_dial   wheel-position steering and an analog gas pedal for RoadBlasters
#   mame2003_plus_wheel  the same, plus Final Lap 1-3 (steering, analog gas and brake) and
#                        Chase H.Q. (each press of the gear button changes gear), Continental
#                        Circus and Top Speed (steering, analog gas and brake, gear); START also
#                        inserts the coin on all six, which have no free play setting. WEC Le Mans 24
#                        and Hot Chase: steering, analog gas over the pedal's whole travel, free play, mph.
#                        Both, the three Taito games and the Final Laps also
#                        send their wheel feedback to the Wheel Bridge (0.5)
# Usage: build.sh [empty work directory]
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
ndk=${ANDROID_NDK:-$HOME/Library/Android/sdk/ndk/28.2.13676358}
rev=b713018f26dcc26c68bbca8cbe1665fd21a42388
work=${1:-$(mktemp -d)}
mkdir -p "$work"
[ -z "$(ls -A "$work")" ] || { echo "$work isn't empty" >&2; exit 1; }
cd "$work"
git init -q
git fetch -q --depth 1 https://github.com/libretro/mame2003-plus-libretro.git "$rev"
git checkout -q FETCH_HEAD
git apply "$here/dial-steering.patch"
build() {
  "$ndk/ndk-build" -j"$(sysctl -n hw.ncpu)" NDK_PROJECT_PATH="$PWD" NDK_OUT="$PWD/obj-$1" APP_BUILD_SCRIPT="$PWD/jni/Android.mk" \
    NDK_APPLICATION_MK="$PWD/jni/Application.mk" APP_ABI=armeabi-v7a APP_PLATFORM=android-21 "${@:2}"
  cp libs/armeabi-v7a/libretro.so "$here/$1_libretro_android.so"
}
build mame2003_plus_dial
git apply "$here/wheel-games.patch"
# Tuned for the cabinet's CPU: about 20% faster, which Top Speed needs (it filled up to 96% of a core)
build mame2003_plus_wheel APP_CFLAGS="-O3 -mcpu=cortex-a53 -mfpu=neon-fp-armv8 -Wno-everything"
