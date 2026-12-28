#!/bin/bash
# Builds WheelBridge.apk with only the Android SDK command-line tools (no Gradle).
set -euo pipefail
cd "$(dirname "$0")"
SDK="$HOME/Library/Android/sdk"
BT="$SDK/build-tools/36.0.0"
PLATFORM="$SDK/platforms/android-34/android.jar"
JAVA_HOME="$(/usr/libexec/java_home -v 17)"
OUT=build
rm -rf "$OUT"; mkdir -p "$OUT/classes" "$OUT/dex"

# 1. Link manifest (no resources) into a base APK
"$BT/aapt2" link -o "$OUT/base.apk" -I "$PLATFORM" --manifest AndroidManifest.xml

# 2. Compile Java against android.jar
"$JAVA_HOME/bin/javac" --release 8 -nowarn -classpath "$PLATFORM" -d "$OUT/classes" \
    $(find src -name '*.java') 2>&1 | grep -v 'warning: \[options\]' || true

# Check the steering responses and the wheel feedback
mkdir -p "$OUT/test"
"$JAVA_HOME/bin/javac" --release 8 -nowarn -Xlint:-options -classpath "$OUT/classes" -d "$OUT/test" test/*.java
"$JAVA_HOME/bin/java" -cp "$OUT/classes:$OUT/test" com.kaddington.wheelbridge.WheelModeTest
"$JAVA_HOME/bin/java" -cp "$OUT/classes:$OUT/test" com.kaddington.wheelbridge.WheelShakeTest

# 3. Dex
"$BT/d8" --release --min-api 21 --lib "$PLATFORM" --output "$OUT/dex" $(find "$OUT/classes" -name '*.class')

# 4. Add classes.dex, align, sign with a local debug key
cp "$OUT/base.apk" "$OUT/unsigned.apk"
(cd "$OUT/dex" && zip -q -j ../unsigned.apk classes.dex)
"$BT/zipalign" -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
KS=debug.keystore
if [ ! -f "$KS" ]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$KS" -storepass android -keypass android \
    -alias wheelbridge -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=WheelBridge" >/dev/null
fi
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
  --out WheelBridge.apk "$OUT/aligned.apk"
"$BT/apksigner" verify WheelBridge.apk && echo "Built $(pwd)/WheelBridge.apk"
