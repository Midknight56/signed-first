#!/bin/bash
# Takes one picture of a screen in the lane's own simulator: tools/screens.sh <name> <out.png> [launch args...]
# The app is started fresh with `-reset`, so each picture starts from the same place.
set -euo pipefail
export DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer
SIM=AAFDC1E9-6D87-4BD4-9CCD-124331BD3C42
APP=com.midknightltd.signedfirst
name="$1"; out="$2"; shift 2
xcrun simctl terminate "$SIM" "$APP" >/dev/null 2>&1 || true
xcrun simctl launch "$SIM" "$APP" -reset "$@" >/dev/null
sleep "${SHOT_WAIT:-3}"
xcrun simctl io "$SIM" screenshot "$out" >/dev/null 2>&1
echo "$name -> $out"
