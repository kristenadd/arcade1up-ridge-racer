#!/bin/bash
# Runs the scale and button logic on this computer.
set -euo pipefail
cd "$(dirname "$0")"
JB="$(/usr/libexec/java_home -v 17)/bin"
T="$(mktemp -d)"; trap 'rm -rf "$T"' EXIT
S=../src/com/kaddington/wheelcalibration
"$JB/javac" -d "$T" $S/Scale.java $S/Buttons.java ScaleTest.java
"$JB/java" -cp "$T" com.kaddington.wheelcalibration.ScaleTest
