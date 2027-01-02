#!/usr/bin/env bash
# Drives Raah Test on an emulator and checks the results. Needs one running emulator or device.
set -uo pipefail
PKG=app.raah.probe
OUT=emulator-results
mkdir -p "$OUT"
FAILS=0

# One summary message at the end: GitHub shows only the first 10 messages of each kind.
SUMMARY=""
note() { echo "$1"; SUMMARY="$SUMMARY$1%0A"; }
pass() { note "PASS $1"; }
fail() { note "FAIL $1"; FAILS=$((FAILS + 1)); }
shot() { adb exec-out screencap -p > "$OUT/$1.png"; }
ui() { adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb exec-out cat /sdcard/ui.xml; }
# Tap the button with this text, scrolling down until it is found.
tap() {
  local label="$1" b n
  for n in $(seq 1 25); do
    b=$(ui | grep -oE "text=\"$label\"[^>]*bounds=\"\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]\"" | head -1 | grep -oE '[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+' | tr '][' ',,' | tr -s ',')
    if [ -n "$b" ]; then
      IFS=, read -r x1 y1 x2 y2 <<< "$b"
      if [ $((y2 - y1)) -ge 40 ]; then adb shell input tap $(((x1 + x2) / 2)) $(((y1 + y2) / 2)); sleep 1; return 0; fi
    fi
    adb shell input swipe 640 640 640 240 700
  done
  fail "button not found: $label"; return 1
}
events() { adb shell run-as $PKG cat /data/user_de/0/$PKG/files/events.log 2>/dev/null; }
results() { adb shell run-as $PKG cat /data/user_de/0/$PKG/shared_prefs/results.xml 2>/dev/null; }
# Prints crash blocks of this app that we did not cause. Succeeds if there are any.
unexpected_crashes() {
  awk -v pkg="Process: $PKG," '
    function flush() { if (block ~ pkg && block !~ /shell-induced crash/) { printf "%s", block; found = 1 } block = ""; n = 0 }
    /FATAL EXCEPTION/ { flush(); n = 9 }
    n > 0 { block = block $0 "\n"; if (--n == 0) flush() }
    END { flush(); exit !found }' "$1"
}
expect() { if grep -qE "$2" <<< "$3"; then pass "$1"; else fail "$1"; fi; }
wait_boot() { adb wait-for-device; until [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; do sleep 1; done; }
start() { adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 3; }

adb root >/dev/null 2>&1; sleep 2; adb wait-for-device
adb shell wm density 160; adb shell settings put system accelerometer_rotation 0
SIZE=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1)
if [ "$SIZE" = 1280x720 ]; then pass "screen is 1280x720"; else echo "::error::The emulator screen is $SIZE, not 1280x720, so taps would miss"; exit 1; fi
adb logcat -c
adb install -r app/build/outputs/apk/debug/app-debug.apk || exit 1
HOME_BEFORE=$(adb shell cmd package resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN | tail -1)

start; shot 01-first-screen
expect "opens and shows the device card" "1. Device" "$(ui)"

adb shell cmd notification allow_listener $PKG/$PKG.MediaAccessService; sleep 2
expect "notification access connects" "Notification access connected" "$(events)"

tap "1. Offer Raah Test as home"
adb shell cmd package set-home-activity $PKG/.HomeAlias >/dev/null; sleep 3
expect "can become the home app" 'home.canBeDefault">Yes' "$(results)"
tap "Switch start-up test ON"; sleep 3
expect "start-up test runs" "Start-up test running" "$(events)"

adb shell input keyevent 223; sleep 3; adb shell input keyevent 224; adb shell wm dismiss-keyguard; sleep 6
expect "screen off and on is noticed" "Event SCREEN_ON" "$(events)"
expect "chime plays after waking" "Start-up chime: .* after the screen came back" "$(events)"

adb shell pm grant $PKG android.permission.ACCESS_FINE_LOCATION
adb shell settings put secure location_mode 3
tap "Start GPS test"
for i in $(seq 1 12); do adb emu geo fix 74.3587 31.5204 200 8 20 >/dev/null; sleep 1; done
tap "Stop"
expect "GPS positions arrive" "First position after" "$(events)"
if (events; results) | grep -qE "74\.35|31\.52"; then fail "position was saved"; else pass "position is never saved"; fi

tap "Sound A: just play"; sleep 5
expect "sound A plays" "Sound A.*sound played" "$(events)"
tap "Start animation"; sleep 5; shot 02-animation; sleep 9
expect "animation is measured" "frames per second" "$(results)"

start; tap "Start 60 second headlight test"; adb shell cmd uimode night yes >/dev/null; sleep 4; adb shell cmd uimode night no >/dev/null
sleep 3; expect "day/night change is noticed" "Changed from .*mode night" "$(events)"

echo "Restarting the emulator"
adb shell sync; adb reboot; sleep 10; wait_boot; sleep 25
adb root >/dev/null 2>&1; sleep 2; adb wait-for-device
expect "boot event arrives" "Event BOOT_COMPLETED" "$(events)"
expect "start-up test restarts by itself" "New power-on" "$(events)"
expect "home choice survives a restart" 'home.survived">Yes' "$(results)"
expect "shown as home after restart" "shown as the home screen" "$(events)"
shot 03-after-restart

home_now() { adb shell cmd package resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN | tail -1; }
# Safety net 1: one crash as the home app must bring the original home screen back.
sleep 8; adb shell am crash $PKG; sleep 6
expect "a crash is noticed" "\[?GUARD.*Raah Test crashed" "$(events)"
if [ "$(home_now)" = "$HOME_BEFORE" ]; then pass "after a crash the original home is back"; else fail "after a crash the home is $(home_now)"; fi
shot 04-home-after-crash
# Safety net 2: being killed three times before start-up finishes must do the same.
start; tap "1. Offer Raah Test as home"; adb shell cmd package set-home-activity $PKG/.HomeAlias >/dev/null; sleep 10
for i in 1 2 3; do adb shell am force-stop $PKG; sleep 1; adb shell am start -n $PKG/.MainActivity >/dev/null; sleep 3; done
expect "repeated failed starts are noticed" "did not finish starting 3 times" "$(events)"
if [ "$(home_now)" = "$HOME_BEFORE" ]; then pass "after failed starts the original home is back"; else fail "after failed starts the home is $(home_now)"; fi
# The button that puts the original home back.
tap "1. Offer Raah Test as home"; adb shell cmd package set-home-activity $PKG/.HomeAlias >/dev/null; sleep 3
tap "3. Put the unit.s own home back"; sleep 2
if [ "$(home_now)" = "$HOME_BEFORE" ]; then pass "the put-back button restores the original home"; else fail "after the button the home is $(home_now)"; fi

start; tap "Save report"; sleep 2; shot 04-photo-page
FILE=$(adb shell ls /sdcard/Download/Raah/ | tr -d '\r' | tail -1)
adb exec-out cat "/sdcard/Download/Raah/$FILE" > "$OUT/report.txt"
expect "report file is complete" "END OF REPORT" "$(cat "$OUT/report.txt")"
tap "Next"; shot 05-photo-page-2

MEM=$(adb shell dumpsys meminfo $PKG | grep -m1 -E "TOTAL" | grep -oE '[0-9]+' | head -1)
note "Memory in use ${MEM} KB (limit 150000)"
if [ "${MEM:-999999}" -lt 150000 ]; then pass "memory under 150 MB"; else fail "memory under 150 MB"; fi

adb uninstall $PKG >/dev/null; sleep 4
HOME_AFTER=$(adb shell cmd package resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN | tail -1)
if [ "$HOME_BEFORE" = "$HOME_AFTER" ]; then pass "uninstalling restores the original home screen"; else fail "home after uninstall is $HOME_AFTER, was $HOME_BEFORE"; fi

adb logcat -d > "$OUT/logcat.txt"
# Our deliberate crash is labelled by Android as "shell-induced". Any other crash of this app is a failure.
if unexpected_crashes "$OUT/logcat.txt" > "$OUT/crash.txt"; then
  fail "the app crashed"; note "$(head -20 "$OUT/crash.txt" | tr '\n' '~')"
else pass "no unexpected crashes"; fi
echo "::notice title=Emulator results::${SUMMARY}Failures: $FAILS"
# The report itself, in parts, so that it can be read on the GitHub page without downloading.
split -b 3000 -d "$OUT/report.txt" "$OUT/part-"
for f in "$OUT"/part-0[0-3]; do [ -f "$f" ] && echo "::notice title=Report $(basename "$f")::$(sed 's/%/%25/g' "$f" | tr -d '\r' | awk '{printf "%s%%0A", $0}')"; done
rm -f "$OUT"/part-*
exit $((FAILS > 0))
