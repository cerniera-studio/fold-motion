#!/usr/bin/env bash
# Chiavistello (26 Dec 2026): the opening over the lock screen, on an emulated foldable with a real
# hinge and a PIN. The light must play above the clock, leave the phone locked, let touches through
# to the lock, leave nothing behind, and without its access everything must be as it was before.
set +e
PKG=com.fergusonconsultancy.foldmotion; SVC=$PKG/$PKG.LockLight; FAIL=0
mkdir -p shots; out=shots/lock.txt; : > $out
note() { echo "::notice::lock $*" | tee -a $out; }
fail() { echo "::error::lock $*" | tee -a $out; FAIL=1; }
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
start() {
  hinge 180; sleep 1; unlock; adb shell am force-stop $PKG
  adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 3; adb shell am force-stop $PKG
  printf '%s' "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><boolean name=\"auto_start\" value=\"true\" /><string name=\"style\">$1</string><string name=\"opening_effect\">$1</string><string name=\"closing_effect\">$1</string></map>" | adb exec-in run-as $PKG sh -c "cat > shared_prefs/fold_motion.xml"
  adb shell settings put global animator_duration_scale $2
  adb install -r "$APK" >/dev/null; adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 5; access off; access $3
  adb shell input keyevent KEYCODE_HOME; sleep 1; hinge 179; sleep 0.5; hinge 180; sleep 1
}
# Shut, asleep, then woken on the cover: the lock screen, as when the time is checked before opening
shut_locked() { hinge 0; sleep 3; adb shell input keyevent KEYCODE_SLEEP; sleep 7; [ "$1" = awake ] && { adb shell input keyevent KEYCODE_WAKEUP; sleep 3; }; locked || fail "$2: the phone never locked, so the test says nothing"; }

adb shell am start -W -n $PKG/.MainActivity --es open lock >/dev/null; sleep 4; shot sheet
start FANALE 1 on; hinge 90; sleep 8; hinge 180; sleep 10; shut_locked awake warm-up; hinge 180; sleep 12   # a cold emulator drops frames

for style in FANALE_REVERSE FANALE CIRCUITO TRAVASO; do
  start $style 6 on
  [ "$(size FoldMotionLockLight)" = rest ] || fail "$style: at rest the lock glass reads '$(size FoldMotionLockLight)', expected one pixel"
  shut_locked awake $style
  hinge 90; sleep 0.4; hinge 180
  for i in 1 2 3 4 5 6; do sleep 0.7; shot $style-$i; done
  locked && note "$style: still locked while the light plays" || fail "$style: the lock went while the light played"
  ended; log > shots/$style-log.txt
  grep -q "Revealing over the lock screen" shots/$style-log.txt && note "$style: the opening plays over the lock screen" || fail "$style: no opening over the lock screen"
  grep -q "Reveal done" shots/$style-log.txt || fail "$style: the opening never finished"
  [ "$(size FoldMotionLockLight)" = rest ] && note "$style: nothing left behind" || fail "$style: the light stayed on the lock screen"
  locked || fail "$style: unlocked afterwards"; shot $style-after
done

# Opened straight from sleep, at life speed
start FANALE_REVERSE 1 on; shut_locked asleep asleep; hinge 180; sleep 1; shot asleep-1; ended; log > shots/asleep-log.txt; adb shell input keyevent KEYCODE_WAKEUP; sleep 1; shot asleep-after
grep -q "Revealing over the lock screen" shots/asleep-log.txt && note "asleep: opens onto the lock screen with the light" || fail "asleep: no opening ($(grep -oE 'the phone stayed asleep' shots/asleep-log.txt | head -1))"
[ "$(size FoldMotionLockLight)" = rest ] || fail "asleep: the light stayed"

# A swipe during the light reaches the lock beneath it. Android's log is the witness: its PIN pad is
# hidden from screenshots (they come out black), and this emulator is too slow to time a PIN by.
start FANALE_REVERSE 12 on; shut_locked awake touch; hinge 180; sleep 1.5; adb logcat -c
# At 2 frames a second the lock screen can drop a swipe, so up to four; were the glass taking touches, none would land
for i in 1 2 3 4; do adb shell input swipe 1100 1500 1100 300 $((i*150)); sleep 1.2; adb logcat -d | grep -q "Bouncer is showing" && break; done
if adb logcat -d | grep -q "Bouncer is showing"; then
  [ "$(size FoldMotionLockLight)" = covering ] && note "touch: a swipe during the light brings up the PIN beneath it" || fail "touch: the light was over before the swipe landed, so the test says nothing"
else fail "touch: a swipe during the light never reached the lock"; fi
for i in $(seq 1 40); do [ "$(size FoldMotionLockLight)" = rest ] && break; sleep 1; done; log > shots/touch-log.txt; [ "$(size FoldMotionLockLight)" = rest ] || fail "touch: the light stayed"
adb shell settings put global animator_duration_scale 1; unlock
locked && fail "touch: the PIN didn't open the phone afterwards" || note "touch: the PIN opens the phone as ever"

# Unlocked half-way through (as a face or fingerprint does): the light carries on and ends as usual.
# No PIN for this one, so that one command is the unlock
adb shell locksettings clear --old 1234; NOPIN=1
start FANALE_REVERSE 12 on; shut_locked awake mid-light; hinge 180; sleep 2; adb shell wm dismiss-keyguard; sleep 2
[ "$(size FoldMotionLockLight)" = covering ] || fail "mid-light: unlocking cut the light short"
ended; log > shots/mid-log.txt; shot mid-after
locked && fail "mid-light: still locked" || note "mid-light: unlocked beneath the light, which played to its end"
grep -q "Reveal done" shots/mid-log.txt || fail "mid-light: the opening never finished"
[ "$(size FoldMotionLockLight)" = rest ] || fail "mid-light: the light stayed"

# Unlocked on the cover first, the opening is where it always was. The emulator locks as it shuts, so
# the cover is woken and unlocked before opening, as he does
start FANALE_REVERSE 1 on; hinge 0; sleep 3; adb shell input keyevent KEYCODE_WAKEUP; sleep 1; adb shell wm dismiss-keyguard; sleep 3
locked && fail "unlocked: the cover never unlocked, so the test says nothing"
hinge 180; ended; log > shots/unlocked-log.txt
grep -q "over the lock screen (display" shots/unlocked-log.txt && fail "unlocked: took itself for locked"
grep -q "Revealing above, already unlocked (display" shots/unlocked-log.txt && grep -q "Reveal done" shots/unlocked-log.txt && note "unlocked: the opening plays, above any app that hides overlays" || fail "unlocked: no ordinary opening"
[ "$(size FoldMotionLockLight)$(size FoldMotionOverlay)" = restrest ] || fail "unlocked: something stayed"

# The settings on the cover, both ways round: the switch, the access and its sheet
access off; hinge 0; sleep 2; adb shell input keyevent KEYCODE_WAKEUP; sleep 1; adb shell wm dismiss-keyguard; sleep 2
for r in 0 1; do
  adb shell settings put system user_rotation $r; sleep 2; adb shell am force-stop $PKG; adb shell am start -W -n $PKG/.MainActivity --es open lock >/dev/null; sleep 4; shot cover-$r-sheet
  adb shell input keyevent KEYCODE_HOME; adb shell am force-stop $PKG; adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 4
  read W H < <(adb shell wm size | tail -1 | grep -oE '[0-9]+x[0-9]+' | tr x ' '); [ $r = 1 ] && { T=$W; W=$H; H=$T; }
  for n in 1 2 3 4; do adb shell input swipe $((W*3/4)) $((H*4/5)) $((W*3/4)) $((H/4)) 900; sleep 1.5; shot cover-$r-settings-$n; done
done
adb shell settings put system user_rotation 0
adb shell locksettings set-pin 1234; NOPIN=

# Without the access: as before, the opening waits for the unlock
start FANALE_REVERSE 1 off; shut_locked awake no-access; hinge 180; sleep 6; log > shots/no-access-log.txt
grep -q "reveal waits for unlock" shots/no-access-log.txt && note "no access: waits for the unlock, as before" || fail "no access: expected it to wait for the unlock"
[ "$(size FoldMotionOverlay)" = rest ] || fail "no access: the overlay stayed"
adb shell locksettings clear --old 1234
adb logcat -d > shots/logcat.txt
grep -A2 "FATAL EXCEPTION" shots/logcat.txt | grep -q "Process: $PKG" && { grep -A 25 "FATAL EXCEPTION" shots/logcat.txt | head -30; fail "crashed"; }
exit $FAIL
