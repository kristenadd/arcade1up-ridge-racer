#!/bin/bash
# Builds Moonlight.apk: Moonlight for Android with the cabinet's controls built in.
# Needs git, JDK 17, and the Android SDK with platform 37.0 and NDK 29.0.14206865.
# The first run downloads Moonlight's source and its libraries; later runs reuse them.
set -euo pipefail
cd "$(dirname "$0")"
TAG=v12.2
COMMIT=b48494cb96bff23d8886c4775cc4f39a1075495d
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
JAVA_HOME="$(/usr/libexec/java_home -v 17)"; export JAVA_HOME
BT="$ANDROID_HOME/build-tools/36.0.0"
here=$PWD
src=build/moonlight-android
mkdir -p build/test

# 1. Check the mapping, off the cabinet
"$JAVA_HOME/bin/javac" --release 8 -nowarn -Xlint:-options -d build/test \
    src/com/limelight/cabinet/CabinetPad.java test/CabinetPadTest.java
"$JAVA_HOME/bin/java" -cp build/test com.limelight.cabinet.CabinetPadTest

# 2. Moonlight's source at a fixed release, plus the cabinet's changes
if [ ! -d "$src/.git" ]; then
  git clone -q --depth 1 --branch "$TAG" https://github.com/moonlight-stream/moonlight-android.git "$src"
fi
[ "$(git -C "$src" rev-parse HEAD)" = "$COMMIT" ] || { echo "$src isn't at $TAG ($COMMIT)" >&2; exit 1; }
git -C "$src" submodule update -q --init --recursive --depth 1
git -C "$src" checkout -q -- app
git -C "$src" apply "$here/cabinet.patch"
rm -rf "$src/app/src/main/java/com/limelight/cabinet"
cp -R src/com/limelight/cabinet "$src/app/src/main/java/com/limelight/"

# 3. Build, then align and sign with a local key
(cd "$src" && ./gradlew -q --build-cache assembleNonRootRelease)
KS=debug.keystore
if [ ! -f "$KS" ]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$KS" -storepass android -keypass android \
    -alias moonlight -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Moonlight cabinet" >/dev/null
fi
"$BT/zipalign" -f -P 16 4 "$src/app/build/outputs/apk/nonRoot/release/app-nonRoot-release-unsigned.apk" build/aligned.apk
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android --out Moonlight.apk build/aligned.apk
"$BT/apksigner" verify Moonlight.apk && echo "Built $here/Moonlight.apk"
