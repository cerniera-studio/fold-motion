#!/usr/bin/env bash
# The Android 16 check (22 Dec 2026), the same in every cerniera-studio app.
#
# Why: the full emulator walk runs on Android 13 (API 33), which can't see rules that arrived in
# Android 14 and later. On 5 Dec 2026 Officina build 36 closed every time it opened on the Fold
# (a job booked with a network condition, without ACCESS_NETWORK_STATE), yet passed on Android 13.
#
# What: installs the build on an Android 16 emulator (the Fold's Android) and opens it in the Fold's four shapes (cover
# and main, portrait and turned). Any crash of the app, at install or in any shape, fails the run,
# so a build that can't open on newer Android never reaches main green (and Officina's overnight
# Tagliando never installs it). The full walk and the pop-up window tests stay on Android 13.
#
# Usage: bash .github/android16.sh [path/to/app.apk]   (default: the first .apk under a16-apk/)
set -u

APK="${1:-$(find a16-apk -name '*.apk' | head -1)}"
[ -f "$APK" ] || { echo "::error::Android 16 check: no APK found"; exit 1; }
AAPT="$(ls -d "$ANDROID_HOME"/build-tools/*/ | sort -V | tail -1)aapt2"
PKG="$("$AAPT" dump packagename "$APK" | tr -d '\r')"
LABEL="$("$AAPT" dump badging "$APK" 2>/dev/null | sed -n "s/^application-label:'\(.*\)'$/\1/p" | head -1)"
LABEL="${LABEL:-$PKG}"
OUT=android16.txt; : > "$OUT"
fail=0
say() { echo "$1" | tee -a "$OUT"; }
bad() { say "::error::$LABEL on Android 16: $1"; fail=1; }

until [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; do sleep 2; done
sleep 10
adb shell input keyevent 82
adb shell settings put global hide_error_dialogs 1   # a crash dialog would hold up the next shape
adb shell settings put system accelerometer_rotation 0
say "::notice::$LABEL on Android 16: device $(adb shell getprop ro.build.version.release | tr -d '\r') (API $(adb shell getprop ro.build.version.sdk | tr -d '\r'))"

adb logcat -b all -c
crashed() { adb logcat -b crash -d | grep -q "Process: $PKG\b"; }

if ! adb install -r -g "$APK" > install.txt 2>&1; then
  cat install.txt; bad "would not install ($(tail -1 install.txt))"
  exit 1
fi

ACT="$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER "$PKG" | tr -d '\r' | tail -1)"
if [[ "$ACT" != */* ]]; then
  say "::warning::$LABEL on Android 16: no launcher screen to open; checked the install only"
else
  for s in "cover-portrait 823x1920 320 0" "cover-landscape 823x1920 320 1" "main-portrait 1503x1568 280 0" "main-landscape 1503x1568 280 1"; do
    set -- $s
    adb shell am force-stop "$PKG"
    adb shell wm density "$3"; adb shell wm size "$2"; adb shell settings put system user_rotation "$4"; sleep 3
    adb shell am start -W -n "$ACT" > /dev/null
    sleep 10
    adb exec-out screencap -p > "a16-$1.png" 2>/dev/null
    if crashed; then bad "closed on opening, $1"; break
    elif [ -z "$(adb shell pidof "$PKG" | tr -d '\r')" ]; then bad "not running 10 s after opening, $1"
    else say "::notice::$LABEL on Android 16: opens, $1"
    fi
  done
  adb shell settings put system user_rotation 0
  adb shell wm size reset; adb shell wm density reset
fi

crashed && [ "$fail" = 0 ] && bad "crashed"
adb logcat -b crash -d > android16-crash.txt
adb logcat -d > android16-log.txt
[ -s android16-crash.txt ] && grep -A30 "Process: $PKG" android16-crash.txt | head -60
cat "$OUT" >> "${GITHUB_STEP_SUMMARY:-/dev/null}"
exit $fail
