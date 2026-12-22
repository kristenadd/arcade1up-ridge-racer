#!/bin/bash
# Runs the calibration and button logic on this computer.
set -euo pipefail
cd "$(dirname "$0")"
JB="$(/usr/libexec/java_home -v 17)/bin"
T="$(mktemp -d)"; trap 'rm -rf "$T"' EXIT
S=../src/com/kaddington/wheelcalibration
"$JB/javac" -d "$T" $S/Calibration.java $S/Buttons.java CalibrationTest.java
"$JB/java" -cp "$T" com.kaddington.wheelcalibration.CalibrationTest
