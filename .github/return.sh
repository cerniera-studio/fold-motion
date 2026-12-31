#!/usr/bin/env bash
# Ritorno (Job 28, 31 Dec 2026): the close finishes on a locked cover. The light must cross the lock
# screen from the hinge, hide nothing, leave the phone locked, let touches through and leave nothing
# behind; a dark cover is never lit for it; and without the access everything is as it was.
NAME=return; . .github/lock-lib.sh
pip install -q pillow --break-system-packages 2>/dev/null || pip install -q pillow
events() { log | sed 's/&#10;/\n/g'; }
at_rest() { [ "$(size FoldMotionLockLight)$(size FoldMotionOverlay)" = restrest ]; }
arrived() { for i in $(seq 1 60); do since | grep -qE "Cover arrival done|Cover deadline|no arrival" && at_rest && break; sleep 1; done; sleep 1; }
# Shut once and opened again at life speed, so the stalls of a first drawing are over before the one that counts
warm() {  # style, access
  start $1 1 $2; mark; hinge 0; arrived; hinge 180; sleep 2; ended; unlock; hinge 179; sleep 0.5; hinge 180; sleep 1
}
slow() { adb shell settings put global animator_duration_scale $1; sleep 0.5; }
# What the log says of this fold alone: mark first, or the last fold's lines answer for it
mark() { sleep 1.1; MARK=$(adb shell date +%H:%M:%S | tr -d '\r'); }
since() { events | sed -n '/event_log/,/<\/string>/p' | sed 's/.*name="event_log">//' | awk -v m="$MARK" '$1>=m'; }
until_event() { for i in $(seq 1 60); do since | grep -q "$1" && return 0; sleep 0.2; done; return 1; }

if [ "$PART" = styles ]; then
for run in "FANALE_REVERSE 0" "FANALE 0" "CIRCUITO 0" "TRAVASO 0" "FANALE_REVERSE 1" "TRAVASO 1"; do
  set -- $run; n=$1-$2
  for try in 1 2 3; do
    warm $1 on; adb shell settings put system user_rotation $2; sleep 2; slow 20; rm -f shots/$n-*.png
    mark; hinge 0; until_event "arrival starts"
    # The light has its length by now; the lock screen, back at life speed, brings its clock up beneath it
    adb shell settings put global animator_duration_scale 1
    for i in $(seq 1 14); do shot $n-$i; [ "$(size FoldMotionLockLight)" = rest ] && break; done
    locked && lockedmid=yes || lockedmid=no
    arrived; since > shots/$n-log.txt; sleep 1; shot $n-after
    # Seen: a cover picture taken during the light differs from the lock screen after it, and the clock is still there
    python3 - $n >> shots/looks.txt <<'P'
import sys,glob
from PIL import Image
n=sys.argv[1]; a=Image.open(f'shots/{n}-after.png').convert('RGB'); best=(0,'none',0,0); seen=0
for f in sorted(glob.glob(f'shots/{n}-[0-9]*.png')):
    try: b=Image.open(f).convert('RGB')
    except Exception: continue
    if b.size!=a.size: print(n,f,b.size,'not the cover'); continue
    w,h=a.size; box=(0,int(h*.06),w,int(h*.94))
    p=list(b.crop(box).resize((270,500)).getdata()); q=list(a.crop(box).resize((270,500)).getdata())
    lit=sum(max(x[k]-y[k] for k in range(3))>40 for x,y in zip(p,q))     # brighter than the lock screen
    clock=[(x,y) for x,y in zip(p,q) if min(y)>170]; kept=round(100*sum(max(x)>150 for x,y in clock)/max(1,len(clock)))
    print(n,f,'lit',lit,'clock kept',kept,'%'); best=max(best,(lit,f,kept,len(clock)))
    if lit>200: seen=max(seen,kept)
print('BEST',n,*best[:2],seen)
P
    set -- $1 $2 $(grep "^BEST $n " shots/looks.txt | tail -1); [ "${5:-0}" -gt 200 ] && break
    note "$n: try $try, no picture of the light (the emulator draws once a second or less)"; set -- $run
  done
  grep -q "Cover arrival (.*over the lock screen" shots/$n-log.txt && note "$n: the close finishes over the lock screen ($(grep -oE 'from the [a-z]+ edge, [0-9x]+' shots/$n-log.txt | tail -1))" || fail "$n: no light over the lock screen"
  [ "${5:-0}" -gt 200 ] && note "$n: the light is seen on the cover ($5 points)" || fail "$n: the light was never seen on the cover"
  # The lock screen fades its own clock in, slowly here, so an early picture has none yet: noted, not failed
  [ "${7:-0}" -ge 90 ] && { note "$n: the clock reads through it ($7%)"; read_any=1; } || note "$n: no picture with both the clock and the light"
  [ $lockedmid = yes ] && locked || fail "$n: the phone didn't stay locked"
  at_rest && note "$n: nothing left behind" || fail "$n: something stayed"
done
[ "$read_any" = 1 ] || fail "the clock was never seen through the light"
adb shell settings put system user_rotation 0
log | grep -E 'name="(closings|returns)' > shots/counts.txt; grep -q 'closings_locked" value="[1-9]' shots/counts.txt && grep -q 'returns" value="[1-9]' shots/counts.txt && note "counted: $(tr -s ' \n' ' ' < shots/counts.txt)" || fail "not counted: $(cat shots/counts.txt)"
exit $FAIL
fi

# A swipe during the light reaches the lock beneath it. Android's log is the witness: either the PIN comes
# up, or the lock screen's guard against pocket touches (FalsingManager) weighs the swipe. Both mean it had it
reached() { adb logcat -d | grep -qE "Bouncer is showing|FalsingManager: .belief"; }
for try in 1 2 3; do
  warm FANALE_REVERSE on; slow 20; mark; hinge 0; until_event "arrival starts"; sleep 1; adb logcat -c
  for i in 1 2 3 4; do adb shell input swipe 540 1700 540 400 $((i*150)); [ "$(size FoldMotionLockLight)" = covering ] || break; reached && { TOUCH=yes; break; }; done
  [ "$TOUCH" = yes ] && break
done
[ "$TOUCH" = yes ] && note "touch: a swipe during the light reaches the lock screen beneath it" || fail "touch: no swipe reached the lock during the light, in three tries"
events > shots/touch-log.txt; arrived; at_rest || fail "touch: something stayed"

# Opened again while the light is crossing the lock screen: that light goes, the opening plays
warm FANALE on; slow 20; mark; hinge 0; until_event "arrival starts"
adb shell settings put global animator_duration_scale 1; hinge 180
for i in $(seq 1 30); do since | sed -n '/Opened again/,$p' | grep -qE "Reveal d" && break; sleep 1; done; sleep 1; since > shots/reopened-log.txt
grep -q "Opened again during the cover" shots/reopened-log.txt || fail "reopened: missed the light, so it says nothing"
sed -n '/Opened again/,$p' shots/reopened-log.txt | grep -qE "Reveal d" && at_rest && note "reopened during the light: the opening plays, nothing left" || fail "reopened: no opening, or something stayed"

# Put to sleep as it shuts, and woken much later: the fold is over, so no light then
start FANALE_REVERSE 12 on; hinge 0; adb shell input keyevent KEYCODE_SLEEP; sleep 6; adb shell input keyevent KEYCODE_WAKEUP; sleep 4; events > shots/late-log.txt
grep -q "Screen off" shots/late-log.txt || fail "late: never slept, so it says nothing"
grep -q "as the cover woke" shots/late-log.txt && fail "late: the light played on an ordinary waking" || note "woken long after: no light"
at_rest || fail "late: something stayed"
# Dark as it shuts, and lit straight away: it still finishes. Both keys in one go, as adb is slow
for try in 1 2 3 4 5 6; do
  start FANALE_REVERSE 12 on; hinge 0; adb shell "input keyevent 223; sleep 0.$((try*15)); input keyevent 224"; sleep 6; events > shots/woken-$try-log.txt; cp shots/woken-$try-log.txt shots/woken-log.txt
  grep -q "as the cover woke" shots/woken-log.txt && break
done
grep -q "as the cover woke" shots/woken-log.txt && note "dark, then lit straight away: the light arrives as it wakes" || fail "dark, then lit: no light in six tries"
arrived; at_rest || fail "woken: something stayed"

# Without the access, and with the switch off: a locked cover gets nothing, as before
start FANALE_REVERSE 1 off; hinge 0; sleep 6; events > shots/no-access-log.txt
grep -q "no arrival" shots/no-access-log.txt && ! grep -q "Cover arrival (" shots/no-access-log.txt && at_rest_own=$(size FoldMotionOverlay) && [ "$at_rest_own" = rest ] && note "no access: no light on a locked cover, as before" || fail "no access: not as before"

# Unlocked cover: the arrival is as it was, now above every app. This emulator locks as it shuts, so the
# screen's size is changed in place of the switch, as in curtain.sh: to the app they are the same
warm FANALE_REVERSE on; slow 12; mark; hinge 90; sleep 1; adb shell wm size 1080x2092
for i in 1 2 3 4 5 6; do shot unlocked-$i; done; arrived; since > shots/unlocked-log.txt; at_rest && rest=yes || rest=no; adb shell wm size reset; sleep 3
cat shots/unlocked-log.txt | grep "Cover arrival (" | tail -1 | grep -qv "over the lock screen" && grep -q "Cover arrival done" shots/unlocked-log.txt && [ $rest = yes ] && note "unlocked: the arrival plays as ever" || fail "unlocked: no ordinary arrival"
hinge 180
adb logcat -d > shots/logcat.txt
grep -A2 "FATAL EXCEPTION" shots/logcat.txt | grep -q "Process: $PKG" && { grep -A 25 "FATAL EXCEPTION" shots/logcat.txt | head -30; fail "crashed"; }
exit $FAIL
