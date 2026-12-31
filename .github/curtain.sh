#!/usr/bin/env bash
# The curtain (Job 8, 27 Dec 2026): nothing of the page is seen before the opening. On an emulated
# foldable the size of his Fold's main screen. Fold Motion is frozen just before the phone opens, so
# what is photographed is what Android shows by itself, however late the app hears of it: the page
# with build 177, black with this one. Then it is let go, and the opening must play and leave nothing.
set +e
PKG=com.fergusonconsultancy.foldmotion; SVC=$PKG/$PKG.LockLight; FAIL=0
mkdir -p shots; out=shots/curtain.txt; : > $out
note() { echo "::notice::curtain $*" | tee -a $out; }
fail() { echo "::error::curtain $*" | tee -a $out; FAIL=1; }
pip install -q pillow --break-system-packages 2>/dev/null || pip install -q pillow
for i in $(seq 1 60); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 2; done; sleep 40
APK=$(ls app/build/outputs/apk/debug/*.apk | head -1)
adb shell settings put global hide_error_dialogs 1
adb shell settings put system screen_off_timeout 1800000
adb shell settings put system accelerometer_rotation 0
hinge() { adb emu sensor set hinge-angle0 $1 >/dev/null 2>&1; }
shot() { adb exec-out screencap -p </dev/null | python3 -c "import sys;b=sys.stdin.buffer.read();i=b.find(b'\\x89PNG');sys.stdout.buffer.write(b[max(i,0):])" > shots/$1.png; }
log() { adb shell run-as $PKG cat shared_prefs/fold_motion.xml </dev/null | tr -d '\r'; }
# Percent of the picture that is black, the system's own bars left out
black() { python3 -c "
from PIL import Image
i=Image.open('shots/$1.png').convert('L'); w,h=i.size; i=i.crop((0,int(h*.08),w,int(h*.92))); n=i.histogram(); print(round(100*sum(n[:6])/sum(n)))"; }
wide() { python3 -c "
from PIL import Image
w,h=Image.open('shots/$1.png').size; print('main' if min(w,h)/max(w,h)>.75 else 'cover')"; }
leaves() { adb shell dumpsys window windows </dev/null | tr -d '\r' | grep -cE "^  Window #.*FoldMotionCurtain"; }
freeze() { P=$(adb shell pidof $PKG | tr -d '\r'); adb shell run-as $PKG kill -STOP $P; adb shell run-as $PKG cat /proc/$P/stat | tr -d '\r' | grep -q ") T " || fail "couldn't freeze the app, so the test says nothing"; }
thaw() { adb shell run-as $PKG kill -CONT $P; }
unlock() { adb shell input keyevent KEYCODE_WAKEUP; sleep 1; adb shell wm dismiss-keyguard; sleep 3; }
# Not Settings: it hides every app's ordinary overlay, so nothing of Fold Motion's shows over it. hidden says if a page does
page() { adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.APP_CONTACTS >/dev/null; sleep 4; }
hidden() { adb shell dumpsys window windows | tr -d '\r' | grep -iE "Window #|hidden|hideNonSystem|HIDE_NON|isVisible=|mHasSurface|Surface: shown|fl=" > shots/windows-$1.txt; adb shell dumpsys window windows | tr -d '\r' | grep -q HIDE_NON_SYSTEM_OVERLAY_WINDOWS && note "$1: the page in front hides ordinary overlays"; adb shell dumpsys SurfaceFlinger | tr -d '\r' | grep -A25 "Curtain" | head -150 > shots/sf-$1.txt; }
access() { if [ "$1" = on ]; then adb shell settings put secure enabled_accessibility_services $SVC; adb shell settings put secure accessibility_enabled 1; else adb shell settings delete secure enabled_accessibility_services; adb shell settings put secure accessibility_enabled 0; fi; sleep 3; }
setup() {  # apk
  hinge 180; sleep 2; unlock; adb install -r "$1" || { adb uninstall $PKG; adb install "$1"; }
  adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS; adb shell appops set $PKG SYSTEM_ALERT_WINDOW allow
  adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 3; adb shell am force-stop $PKG
  printf '%s' "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><boolean name=\"auto_start\" value=\"true\" /><string name=\"style\">FANALE</string><string name=\"opening_effect\">FANALE</string><string name=\"closing_effect\">FANALE</string></map>" | adb exec-in run-as $PKG sh -c "cat > shared_prefs/fold_motion.xml"
  adb install -r "$1" >/dev/null; adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 6
  adb shell input keyevent KEYCODE_HOME; sleep 1; hinge 179; sleep 0.5; hinge 180; sleep 1
}
# Shut, then unlocked on the cover with a page open: how he opens it when he sees the page first
shut_page() { hinge 0; sleep 5; unlock; page; sleep 2; }

# Every frame Android composes, not pictures: is Fold Motion over the whole main screen from the first
# of them until its light has finished? (27 Dec 2026: he still saw the page, and pictures miss moments)
trace() {  # name, then the opening itself as a command
  n=$1; shift
  printf 'buffers {\n size_kb: 200000\n fill_policy: DISCARD\n}\ndata_sources {\n config {\n  name: "android.surfaceflinger.layers"\n  surfaceflinger_layers_config {\n   mode: MODE_ACTIVE\n  }\n }\n}\nduration_ms: 20000\n' | adb shell "perfetto --txt -c - -o /data/misc/perfetto-traces/$n.pftrace" > shots/trace-$n-perfetto.txt 2>&1 &
  T0=$!; sleep 3; "$@"; wait $T0
  adb pull /data/misc/perfetto-traces/$n.pftrace /tmp/$n.pftrace >/dev/null 2>&1; adb shell rm -f /data/misc/perfetto-traces/$n.pftrace
  gzip -c /tmp/$n.pftrace > shots/trace-$n.pftrace.gz
  timeout 200 python3 .github/covered.py /tmp/$n.pftrace > shots/trace-$n.txt 2>&1; log > shots/trace-$n-log.txt; tail -1 shots/trace-$n.txt
}
reopen() { hinge 0; sleep 1.2; hinge 180; }
traces() {  # build
  adb shell locksettings set-disabled true >/dev/null; access on
  adb shell settings put system fold_lock_behavior_setting stay_awake_on_fold_key
  for i in 1 2; do hinge 0; sleep 5; unlock; page; note "$1 open $i: $(trace $1-open$i hinge 180)"; done
  # If the emulator goes to the cover and back before drawing the cover once, there was no reopening to judge
  for k in 1 2 3; do R=$(trace $1-reopen reopen); grep -q "ms cover" shots/trace-$1-reopen.txt && break; sleep 4; unlock; page; done
  note "$1 reopened during the cover's arrival: $R"
  hinge 0; sleep 5; unlock; adb shell am start -W -a android.settings.SETTINGS >/dev/null; sleep 3
  note "$1 over Settings: $(trace $1-settings hinge 180)"
  access off; adb shell locksettings set-disabled false >/dev/null; adb shell settings delete system fold_lock_behavior_setting >/dev/null
}
setup build-181.apk; traces build181
adb uninstall $PKG >/dev/null; setup "$APK"; traces new
for t in open1 open2 reopen settings; do tail -1 shots/trace-new-$t.txt | grep -q "^covered from the first frame" || fail "trace $t: $(tail -1 shots/trace-new-$t.txt)"; done
adb uninstall $PKG >/dev/null

# Build 177, for comparison
setup build-177.apk; shut_page; shot before-cover; freeze; hinge 180; sleep 3; shot before-main; thaw; sleep 5
[ "$(wide before-main)" = main ] || fail "build 177: the main screen never came, so the test says nothing"
b=$(black before-main); [ $b -lt 50 ] && note "build 177: the page shows before the opening ($b% black)" || fail "build 177 already black ($b%), so the test says nothing"

adb uninstall $PKG >/dev/null; setup "$APK"
[ "$(leaves)" = 0 ] && note "main screen at rest: no curtain" || fail "curtain on the main screen at rest"
shut_page; [ "$(leaves)" = 4 ] && note "cover: four leaves waiting" || fail "cover: $(leaves) leaves"
adb shell dumpsys window windows | tr -d '\r' | grep -A40 "FoldMotionCurtain" | grep -E "Window #|Frames|mFrame|frame=" > shots/leaves-cover.txt
# Nothing of it on the cover, whichever way round, nor while it turns
for r in 0 1 2 3; do
  adb shell settings put system user_rotation $r; for i in 1 2 3; do shot cover-$r-turn$i; done; sleep 2; shot cover-$r
  for f in cover-$r-turn1 cover-$r-turn2 cover-$r-turn3 cover-$r; do b=$(black $f); [ $b -lt 25 ] || fail "$f: $b% black on the cover"; done
done
note "cover: clear in all four turns"
adb shell settings put system user_rotation 0; sleep 2; page
# Touch reaches the page
adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 2; shot touch-a; adb shell input swipe 800 1700 800 500 400; sleep 2; shot touch-b
python3 -c "
from PIL import Image,ImageChops
a,b=[Image.open('shots/touch-%s.png'%x).convert('L') for x in 'ab']; raise SystemExit(0 if ImageChops.difference(a,b).getbbox() else 1)" && note "cover: touch goes through" || fail "cover: a swipe did nothing"
page
# Both ways round, without the lock screen access and with it (as on his Fold)
for run in "0 off" "1 off" "0 on" "1 on"; do
  set -- $run; access $2; T=$1; turn=$1-access-$2
  hinge 0; sleep 3; unlock; adb shell settings put system user_rotation $T; sleep 2; page
  freeze; hinge 180; for i in 1 2 3; do shot after-$turn-early$i; done; sleep 2; shot after-$turn; hidden $turn
  adb shell dumpsys window windows | tr -d '\r' | grep -A40 "FoldMotionCurtain" | grep -E "Window #|Frames|mFrame|frame=" > shots/leaves-main-$turn.txt
  [ "$(wide after-$turn)" = main ] || fail "turn $turn: the main screen never came"
  for f in after-$turn-early1 after-$turn-early2 after-$turn-early3 after-$turn; do [ "$(wide $f)" = main ] && { b=$(black $f); [ $b -ge 99 ] || fail "$f: the page shows before the opening ($b% black)"; }; done
  note "turn $turn: black from the first picture of the main screen ($(black after-$turn)%)"
  thaw; sleep 7; log > shots/after-$turn-log.txt; shot after-$turn-done
  grep -q "inner screen, already covered" shots/after-$turn-log.txt || fail "turn $turn: the log doesn't say it was covered"
  grep -q "Reveal done" shots/after-$turn-log.txt && note "turn $turn: the opening plays" || fail "turn $turn: no opening"
  [ "$(leaves)" = 0 ] && [ $(black after-$turn-done) -lt 50 ] && note "turn $turn: nothing left behind" || fail "turn $turn: something stayed ($(leaves) leaves, $(black after-$turn-done)% black)"
done
adb shell settings put system user_rotation 0
# Reopened while the light is still crossing the cover. This emulator always locks as it shuts, and a
# locked cover has no light, so the screen's size is changed in place of the switch: to the app they are the same
hinge 0; sleep 4; unlock; hinge 180; sleep 8; page; adb shell settings put global animator_duration_scale 4
hinge 90; sleep 0.6; adb shell "wm size 1080x2256; sleep 1.5; wm size reset"; for i in $(seq 1 30); do sleep 1; log | grep -A30 event_log | sed 's/&#10;/\n/g' | sed -n '/Opened again/,$p' | grep -q "Reveal done" && break; done
log > shots/reopened-log.txt; adb shell settings put global animator_duration_scale 1; hinge 180; sleep 6; shot reopened
grep -q "Opened again during the cover" shots/reopened-log.txt || fail "reopened: missed the cover's light, so it says nothing"
sed 's/&#10;/\n/g' shots/reopened-log.txt | sed -n '/Opened again/,$p' | grep -q "Reveal done" && note "reopened during the cover's light: the opening plays" || fail "reopened during the cover's light: no opening"
[ "$(leaves)" = 0 ] && [ $(black reopened) -lt 50 ] || fail "reopened: something stayed ($(leaves) leaves, $(black reopened)% black)"
# Unfrozen, opened and shut again and again
for i in 1 2 3 4; do hinge 0; sleep 2.5; unlock; hinge 180; sleep 0.$((i*2)); done
for i in $(seq 1 20); do sleep 1; log | grep event_log | tail -1 >/dev/null; [ "$(adb shell dumpsys window windows | tr -d '\r' | grep -A40 -E "Window #.*FoldMotion(LockLight|Overlay)" | grep -cE "Requested w=(2[0-9]{3}|3[0-9]{3})")" = 0 ] && [ "$(leaves)" = 0 ] && break; done; sleep 2; shot flurry
[ "$(leaves)" = 0 ] && [ $(black flurry) -lt 50 ] && note "opened and shut four times: nothing left" || fail "flurry: $(leaves) leaves, $(black flurry)% black"
# The lock screen, with Accessibility access: covered too, then opened onto
adb shell settings put secure enabled_accessibility_services $SVC; adb shell settings put secure accessibility_enabled 1; sleep 3
hinge 0; sleep 3; adb shell input keyevent KEYCODE_SLEEP; sleep 6; adb shell input keyevent KEYCODE_WAKEUP; sleep 3
[ "$(leaves)" = 4 ] || fail "lock: $(leaves) leaves"; shot lock-cover; freeze; hinge 180; sleep 3; shot lock-main; thaw; sleep 7; log > shots/lock-log.txt; shot lock-done
b=$(black lock-main); [ $b -ge 99 ] && note "lock screen: black before the opening" || fail "lock screen: $b% black"
grep -q "Revealing over the lock screen" shots/lock-log.txt || fail "lock: no opening over the lock screen"
[ "$(leaves)" = 0 ] || fail "lock: the curtain stayed"
# Access withdrawn on the cover: the curtain moves to Fold Motion's own window. Then the app dies: it goes too
hinge 0; sleep 4; unlock; adb shell settings delete secure enabled_accessibility_services; sleep 3; [ "$(leaves)" = 4 ] || fail "access withdrawn: $(leaves) leaves"
adb shell am force-stop $PKG; sleep 2; [ "$(leaves)" = 0 ] && note "app stopped: the curtain goes with it" || fail "app stopped: the curtain stayed"
adb logcat -d > shots/logcat.txt
grep -A2 "FATAL EXCEPTION" shots/logcat.txt | grep -q "Process: $PKG" && { grep -A 25 "FATAL EXCEPTION" shots/logcat.txt | head -30; fail "crashed"; }
exit $FAIL
