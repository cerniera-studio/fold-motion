# Shared by lock.sh and return.sh: an emulated foldable with a real hinge and a PIN. Set NAME first.
set +e
PKG=com.fergusonconsultancy.foldmotion; SVC=$PKG/$PKG.LockLight; FAIL=0
mkdir -p shots; out=shots/$NAME.txt; : > $out
note() { echo "::notice::$NAME $*" | tee -a $out; }
fail() { echo "::error::$NAME $*" | tee -a $out; FAIL=1; }
# An adb command can hang for good on a busy emulator, and took a whole run with it (31 Dec 2026)
adb() { timeout -k 5 150 adb "$@"; }
for i in $(seq 1 60); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 2; done; sleep 40
APK=$(ls app/build/outputs/apk/debug/*.apk | head -1)
adb install -r "$APK"
adb shell settings put global hide_error_dialogs 1
adb shell settings put system screen_off_timeout 1800000
adb shell settings put system accelerometer_rotation 0
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS
adb shell appops set $PKG SYSTEM_ALERT_WINDOW allow
adb shell locksettings set-pin 1234
hinge() { adb emu sensor set hinge-angle0 $1 >/dev/null 2>&1; }
shot() { adb exec-out screencap -p </dev/null | python3 -c "import sys;b=sys.stdin.buffer.read();i=b.find(b'\\x89PNG');sys.stdout.buffer.write(b[max(i,0):])" > shots/$1.png; }
log() { adb shell run-as $PKG cat shared_prefs/fold_motion.xml </dev/null | tr -d '\r'; }
locked() { adb shell dumpsys window </dev/null | tr -d '\r' | grep -qE "(mDreamingLockscreen|isKeyguardShowing|KeyguardShowing|showing)=true"; }
size() { adb shell dumpsys window windows </dev/null | tr -d '\r' | python3 -c "
import sys,re
b=[x for x in re.split(r'\n  Window #',sys.stdin.read()) if '$1' in x.split('\n')[0]]
if not b: print('none'); sys.exit()
m=re.search(r'mAttrs=\{\(\d+,\d+\)\(([^)]*)\)',b[0]); print('rest' if m and m.group(1)=='1x1' else 'covering')"; }
access() { if [ "$1" = on ]; then adb shell settings put secure enabled_accessibility_services $SVC; adb shell settings put secure accessibility_enabled 1; else adb shell settings delete secure enabled_accessibility_services; adb shell settings put secure accessibility_enabled 0; fi; sleep 3; }
# Until the light has ended: the slowed light on a slow emulator has no fixed length. A light that never ends still fails
ended() { for i in $(seq 1 45); do [ "$(size FoldMotionLockLight)$(size FoldMotionOverlay)" = restrest ] && log | grep -q "Reveal d" && break; sleep 1; done; sleep 1; }
NOPIN=
unlock() { adb shell input keyevent KEYCODE_WAKEUP; sleep 1; adb shell wm dismiss-keyguard; sleep 2; [ -z "$NOPIN" ] && { adb shell input text 1234; adb shell input keyevent 66; }; sleep 3; adb shell input keyevent KEYCODE_HOME; sleep 1; }
# style, and how much slower than life (so that a screenshot lands inside the light)
# The access goes first: Android restarts the app for it after a force-stop, and that copy of the app then
# wrote its own settings over the ones laid down here (why the settings were sometimes found empty)
start() {
  for go in 1 2 3; do lay "$@"; log | grep -q "Service started" && return 0; note "$1: the app hadn't started its service, set up again"; done
  fail "$1: the service never started, so the test says nothing"
}
lay() {
  access off
  hinge 180; sleep 1; unlock; adb shell am force-stop $PKG
  adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 3; adb shell am force-stop $PKG
  printf '%s' "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><boolean name=\"auto_start\" value=\"true\" /><string name=\"style\">$1</string><string name=\"opening_effect\">$1</string><string name=\"closing_effect\">$1</string></map>" | adb exec-in run-as $PKG sh -c "mkdir -p shared_prefs; cat > shared_prefs/fold_motion.xml"
  adb shell settings put global animator_duration_scale $2
  adb install -r "$APK" >/dev/null; adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 5; access off; access $3
  adb shell input keyevent KEYCODE_HOME; sleep 1; hinge 179; sleep 0.5; hinge 180; sleep 1
}
# Shut, asleep, then woken on the cover: the lock screen, as when the time is checked before opening
shut_locked() { hinge 0; sleep 3; adb shell input keyevent KEYCODE_SLEEP; sleep 7; [ "$1" = awake ] && { adb shell input keyevent KEYCODE_WAKEUP; sleep 3; }; locked || fail "$2: the phone never locked, so the test says nothing"; }
