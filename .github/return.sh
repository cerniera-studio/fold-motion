#!/usr/bin/env bash
# Ritorno (Job 28, 31 Dec 2026): the close finishes on a locked cover. The light must cross the lock
# screen from the hinge, hide nothing, leave the phone locked, let touches through and leave nothing
# behind; a dark cover is never lit for it; and without the access everything is as it was.
NAME=return; . .github/lock-lib.sh
pip install -q pillow --break-system-packages 2>/dev/null || pip install -q pillow
events() { log | sed 's/&#10;/\n/g'; }
at_rest() { [ "$(size FoldMotionLockLight)$(size FoldMotionOverlay)" = restrest ]; }
arrived() { for i in $(seq 1 40); do events | grep -qE "Cover arrival done|Cover deadline|no arrival" && at_rest && break; sleep 1; done; sleep 1; }
# Lamp-red in a picture, and how much of it is black, the bars left out
look() { python3 -c "
from PIL import Image
i=Image.open('shots/$1.png').convert('RGB'); w,h=i.size; i=i.crop((0,int(h*.05),w,int(h*.95))).resize((270,500)); p=list(i.getdata())
print(sum(r>110 and r-g>55 and r-b>40 for r,g,b in p), round(100*sum(max(c)<6 for c in p)/len(p)), '%dx%d'%(w,h))"; }

start FANALE 1 on; hinge 90; sleep 8; hinge 180; sleep 10; hinge 0; sleep 6   # a cold emulator drops frames

for run in "FANALE_REVERSE 0" "FANALE 0" "CIRCUITO 0" "TRAVASO 0" "FANALE_REVERSE 1" "TRAVASO 1"; do
  set -- $run; n=$1-$2
  for try in 1 2 3; do
    start $1 12 on; adb shell settings put system user_rotation $2; sleep 2
    hinge 0; for i in 1 2 3 4 5 6 7 8; do sleep 0.8; shot $n-$i; done
    locked && lockedmid=yes || lockedmid=no
    arrived; events > shots/$n-log.txt; shot $n-after
    grep -q "Cover deadline" shots/$n-log.txt || break; note "$n: the emulator stopped drawing on try $try"
  done
  grep -q "Cover arrival (.*over the lock screen" shots/$n-log.txt && grep -q "Cover arrival done" shots/$n-log.txt && note "$n: the close finishes over the lock screen ($(grep -oE 'from the [a-z]+ edge, [0-9x]+' shots/$n-log.txt | tail -1))" || fail "$n: no light over the lock screen"
  [ $lockedmid = yes ] && locked || fail "$n: the phone didn't stay locked"
  at_rest && note "$n: nothing left behind" || fail "$n: something stayed"
  b=$(look $n-after); best=0; for i in 1 2 3 4 5 6 7 8; do l=$(look $n-$i); echo "$n-$i: $l (after: $b)" >> shots/looks.txt; r=${l%% *}; [ $r -gt $best ] && best=$r; done
  [ $1 = TRAVASO ] || { [ $best -gt $(( ${b%% *} + 150 )) ] && note "$n: the lamp is seen over the clock ($best red points, ${b%% *} after)" || fail "$n: the lamp was never seen ($best red points, ${b%% *} after)"; }
done
adb shell settings put system user_rotation 0
log | grep -E 'name="(closings|returns)' > shots/counts.txt; grep -q 'closings_locked" value="[1-9]' shots/counts.txt && grep -q 'returns" value="[1-9]' shots/counts.txt && note "counted: $(tr -s ' \n' ' ' < shots/counts.txt)" || fail "not counted: $(cat shots/counts.txt)"

# A swipe during the light reaches the lock beneath it (Android's log is the witness, as in lock.sh)
start FANALE_REVERSE 20 on; hinge 0; for i in $(seq 1 20); do events | grep -q "Cover arrival (" && break; sleep 0.3; done; adb logcat -c
for i in 1 2 3 4; do adb shell input swipe 540 1700 540 400 $((i*150)); sleep 1; adb logcat -d | grep -q "Bouncer is showing" && break; done
if adb logcat -d | grep -q "Bouncer is showing"; then
  [ "$(size FoldMotionLockLight)" = covering ] && note "touch: a swipe during the light brings up the PIN beneath it" || fail "touch: the light was over before the swipe landed, so the test says nothing"
else fail "touch: a swipe during the light never reached the lock"; fi
arrived; at_rest || fail "touch: something stayed"

# Opened again while the light is crossing the lock screen: that light goes, the opening plays
start FANALE 12 on; hinge 0; for i in $(seq 1 20); do events | grep -q "arrival starts" && break; sleep 0.3; done
adb shell settings put global animator_duration_scale 1; hinge 180
for i in $(seq 1 30); do events | sed -n '/Opened again/,$p' | grep -qE "Reveal d" && break; sleep 1; done; sleep 1; events > shots/reopened-log.txt
grep -q "Opened again during the cover" shots/reopened-log.txt || fail "reopened: missed the light, so it says nothing"
sed -n '/Opened again/,$p' shots/reopened-log.txt | grep -qE "Reveal d" && at_rest && note "reopened during the light: the opening plays, nothing left" || fail "reopened: no opening, or something stayed"

# Put to sleep as it shuts, and woken much later: the fold is over, so no light then
start FANALE_REVERSE 12 on; hinge 0; adb shell input keyevent KEYCODE_SLEEP; sleep 6; adb shell input keyevent KEYCODE_WAKEUP; sleep 4; events > shots/late-log.txt
grep -q "Screen off" shots/late-log.txt || fail "late: never slept, so it says nothing"
grep -q "as the cover woke" shots/late-log.txt && fail "late: the light played on an ordinary waking" || note "woken long after: no light"
at_rest || fail "late: something stayed"
# Dark as it shuts, and lit straight away: it still finishes. Both keys in one go, as adb is slow
for try in 1 2 3 4; do
  start FANALE_REVERSE 1 on; adb emu sensor set hinge-angle0 0 >/dev/null 2>&1; adb shell "input keyevent 223; input keyevent 224"; sleep 5; events > shots/woken-log.txt
  grep -q "as the cover woke" shots/woken-log.txt && break
done
grep -q "as the cover woke" shots/woken-log.txt && note "dark, then lit straight away: the light arrives as it wakes" || fail "dark, then lit: no light in four tries"
arrived; at_rest || fail "woken: something stayed"

# Without the access, and with the switch off: a locked cover gets nothing, as before
start FANALE_REVERSE 1 off; hinge 0; sleep 6; events > shots/no-access-log.txt
grep -q "no arrival" shots/no-access-log.txt && ! grep -q "Cover arrival (" shots/no-access-log.txt && at_rest_own=$(size FoldMotionOverlay) && [ "$at_rest_own" = rest ] && note "no access: no light on a locked cover, as before" || fail "no access: not as before"

# Unlocked cover (nothing locks): the arrival is as it was, now above every app
adb shell locksettings clear --old 1234; NOPIN=1; adb shell locksettings set-disabled true; adb shell settings put system fold_lock_behavior_setting stay_awake_on_fold_key
start FANALE_REVERSE 12 on; hinge 0; for i in 1 2 3 4 5 6; do sleep 0.8; shot unlocked-$i; done; arrived; events > shots/unlocked-log.txt
grep -q "Cover arrival done" shots/unlocked-log.txt && ! grep -q "over the lock screen (\|edge.*over the lock" shots/unlocked-log.txt && at_rest && note "unlocked: the arrival plays as ever" || fail "unlocked: no ordinary arrival"
hinge 180
adb logcat -d > shots/logcat.txt
grep -A2 "FATAL EXCEPTION" shots/logcat.txt | grep -q "Process: $PKG" && { grep -A 25 "FATAL EXCEPTION" shots/logcat.txt | head -30; fail "crashed"; }
exit $FAIL
