#!/usr/bin/env bash
# Drives Raah on an emulator and checks the results. Needs one running emulator or device.
set -uo pipefail
# A mistyped or missing step must fail the run, not be skipped quietly.
# Bash runs this in a process of its own, so the result travels in a file.
MISSING=$(mktemp)
command_not_found_handle() { echo "test step missing: $1" >> "$MISSING"; return 127; }
PKG=app.raah.home
OUT=home-results
mkdir -p "$OUT"
FAILS=0

# One summary message at the end: GitHub shows only the first 10 messages of each kind.
SUMMARY=""
note() { echo "$1"; SUMMARY="$SUMMARY$1%0A"; }
pass() { note "PASS $1"; }
fail() { note "FAIL $1"; FAILS=$((FAILS + 1)); }
shot() { adb exec-out screencap -p > "$OUT/$1.png"; }
# The old copy goes first, so that a failed dump can never pass a check with yesterday's screen.
# Now and then uiautomator returns no screen at all. Then it is asked again, and the log says so.
ui() {
  local n why page
  for n in 1 2 3 4 5; do
    adb shell rm -f /sdcard/ui.xml; why=$(adb shell uiautomator dump /sdcard/ui.xml 2>&1); page=$(adb exec-out cat /sdcard/ui.xml 2>/dev/null)
    if grep -q "<node" <<< "$page"; then printf '%s\n' "$page"; return 0; fi
    echo "SCREEN NOT READ (try $n): $why" >&2; sleep 1
  done
  return 1
}
# Tap the button with this text, scrolling down until it is found.
tap() {
  local label="$1" b n page
  for n in $(seq 1 14); do
    page=$(ui)
    b=$(grep -oE "text=\"$label\"[^>]*bounds=\"\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]\"" <<< "$page" | head -1 | grep -oE '[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+' | tr '][' ',,' | tr -s ',')
    if [ -n "$b" ]; then
      IFS=, read -r x1 y1 x2 y2 <<< "$b"
      # Half-scrolled buttons are skipped. The labels of the bottom row are small but never scroll.
      if [ $((y2 - y1)) -ge 40 ] || [ "$y1" -gt 610 ]; then adb shell input tap $(((x1 + x2) / 2)) $(((y1 + y2) / 2)); sleep 1; return 0; fi
    fi
    # Sometimes the screen cannot be read for a moment. Scrolling then would pass a button that is in view.
    if ! grep -q "<node" <<< "$page"; then sleep 1; continue; fi
    if [ "$n" -le 6 ]; then adb shell input swipe 900 560 900 260 700; else adb shell input swipe 900 260 900 560 300; fi
  done
  fail "button not found: $label"; return 1
}
# Prints crash blocks of this app that we did not cause. Succeeds if there are any.
unexpected_crashes() {
  awk -v pkg="Process: $PKG," '
    function flush() { if (block ~ pkg && block !~ /shell-induced crash/) { printf "%s", block; found = 1 } block = ""; n = 0 }
    /FATAL EXCEPTION/ { flush(); n = 9 }
    n > 0 { block = block $0 "\n"; if (--n == 0) flush() }
    END { flush(); exit !found }' "$1"
}
# Raah's own settings are at the top of All apps.
raah() { tap "All apps"; tap "Raah settings"; }
# Taps a widget: the words that it says to a screen reader, then how far across and down it in hundredths.
part() {
  local b; b=$(ui | grep -oE "content-desc=\"$1[^\"]*\"[^>]*bounds=\"[^\"]*\"" | head -1 | grep -oE 'bounds.*' | grep -oE '[0-9]+' | xargs)
  if [ -z "$b" ]; then fail "widget not found: $1"; return 1; fi
  read -r x1 y1 x2 y2 <<< "$b"; PX=$((x1 + (x2 - x1) * $2 / 100)); PY=$((y1 + (y2 - y1) * $3 / 100)); [ "${4:-}" = where ] || adb shell input tap $PX $PY; sleep 1
}
expect() { if grep -qE "$2" <<< "$3"; then pass "$1"; else fail "$1"; fi; }
wait_boot() { adb wait-for-device; until [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; do sleep 1; done; }
prefs() { adb shell run-as $PKG cat /data/data/$PKG/shared_prefs/raah.xml 2>/dev/null; }
journal() { adb shell run-as $PKG cat /data/data/$PKG/files/journal.txt 2>/dev/null; }
front() { adb shell dumpsys activity activities | grep -m1 mResumedActivity; }
home_now() { adb shell cmd package resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN | tail -1 | tr -d '\r'; }
same_home() { if [ "$(home_now)" = "$HOME_BEFORE" ]; then pass "$1"; else fail "$1, home is $(home_now)"; fi; }
key_off_on() { adb shell input keyevent 223; sleep 3; adb shell input keyevent 224; adb shell wm dismiss-keyguard; }
# Waits up to $3 seconds until $2 is in front.
wait_front() { local i; for i in $(seq 1 "$3"); do if front | grep -qE "$2"; then pass "$1"; return; fi; sleep 0.5; done; fail "$1, in front: $(front)"; }

adb root >/dev/null 2>&1; sleep 2; adb wait-for-device
adb shell wm density 160; adb shell settings put system accelerometer_rotation 0
adb shell settings put secure location_mode 3
SIZE=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1)
if [ "$SIZE" = 1280x720 ]; then pass "screen is 1280x720"; else echo "::error::The emulator screen is $SIZE, not 1280x720, so taps would miss"; exit 1; fi
adb logcat -c; adb shell setprop log.tag.RaahGps DEBUG
adb install -r home/build/outputs/apk/debug/home-debug.apk || exit 1
HOME_BEFORE=$(home_now)
# Something to import: a two second tone and a picture.
python3 -c "
import wave, math, struct
w = wave.open('/tmp/tone.wav', 'wb'); w.setnchannels(2); w.setsampwidth(2); w.setframerate(44100)
w.writeframes(b''.join(struct.pack('<hh', *(2 * [int(2000 * math.sin(i / 16))])) for i in range(88200)))"
adb push /tmp/tone.wav /sdcard/tone.wav >/dev/null
adb exec-out screencap -p > /tmp/mycar.png; adb push /tmp/mycar.png /sdcard/mycar.png >/dev/null

# First setup, step by step, as the owner would do it.
adb shell am start -W -n $PKG/.HomeActivity >/dev/null; sleep 4; shot 01-setup
expect "first start opens the setup" "What should Raah call you" "$(ui)"
tap "Next"; tap "Drawing"; tap "Crossover"; expect "a car can be chosen" 'car.body">crossover' "$(prefs)"
adb shell pm grant $PKG android.permission.ACCESS_FINE_LOCATION
adb shell pm grant $PKG android.permission.READ_EXTERNAL_STORAGE
adb shell cmd notification allow_listener $PKG/$PKG.MediaAccessService
tap "Use my own photo"; tap "Internal storage"; tap "mycar.png"; sleep 3
expect "a photo can be used" 'car.photo">1' "$(prefs)"; shot 02-photo
tap "My Yaris"; expect "the Yaris can be chosen" 'car.mine">1' "$(prefs)"; tap "Next"; tap "Amber"; tap "Next"
tap "Use my own sound"; tap "Internal storage"; tap "tone.wav"; sleep 4
expect "a sound can be used" 'sound">own' "$(prefs)"; shot 03-sound
tap "Next"; tap "Next"; shot 04-permissions; tap "Next"; tap "Done"; sleep 3
expect "setup ends on the home screen" "All apps" "$(ui)"; shot 05-home

# GPS at 20 m/s (72 km/h)
for i in $(seq 1 15); do adb emu geo fix 74.3587 31.5$((i + 10)) 200 8 20 >/dev/null; [ $i = 8 ] && GPS8=$(adb shell dumpsys location | grep -A6 -iE 'Last Known Locations:|Records by Provider' | sed -E 's/[0-9]+\.[0-9]+,-?[0-9]+\.[0-9]+/(position)/'); sleep 1; done
S=$(for i in $(seq 1 12); do adb emu geo fix 74.3587 31.5400 200 8 20 >/dev/null; sleep 1; done & ui); shot 06-driving
note "Speed card: $(grep -oE '(text|content-desc)="[^"]*"' <<< "$S" | grep -v '""' | head -30 | tr '\n' ' ')"
note "Last GPS: $(adb shell dumpsys location | grep -m1 -oE "Location\[gps.*" | sed -E "s/[0-9]+\.[0-9]+,[0-9]+\.[0-9]+/(position)/")"
expect "speed comes from GPS" 'Speed (6[5-9]|7[0-9]) km/h' "$S"
note "App received: $(adb logcat -d -s RaahGps | tail -25 | sed "s/.*RaahGps: //" | tr '\n' '~')"
note "GPS half-way: $(tr '\n' '~' <<< "$GPS8" | cut -c1-900)"
# Speed chime: still driving at 72 km/h, so a limit of 60 must chime, with the home screen not in front.
fix() { adb emu geo fix 74.3587 31.5400 200 8 "$1" >/dev/null; sleep 1; }
raah; adb shell input swipe 150 600 150 100 300; sleep 1; tap "Speed"; tap "60"
for i in $(seq 1 5); do fix 20; done; sleep 2; shot 05-chime
expect "a chime speed can be set" 'chime.limit">60' "$(prefs)"; expect "the chime sounds above it" "Speed chime played" "$(journal)"
tap "Mute the chime"; expect "the chime can be muted" 'chime.muted">1' "$(prefs)"
adb shell input keyevent 4; sleep 1; for i in 1 2; do fix 20; done; part "Speed" 50 45; wait_front "a tap on the speed opens Sport" SportActivity 6
fix 0; fix 0; for v in 2 4 6 8 10 12 14 16 18 20 22 24 26 28 30; do fix $v; done; shot 05-sport
note "Sport: $(prefs | grep sport | tr '\n' ' ')"; expect "Sport saves a best time" 'sport.best.60">[0-9]{4}' "$(prefs)"
adb shell input keyevent 4; sleep 1; for i in 1 2 3; do fix 20; done
# The widgets: the ring turns the volume, a swipe on the artwork changes the widget, a long touch opens the list.
loud() { adb shell dumpsys audio | grep -A8 "STREAM_MUSIC" | grep -m1 -oE "streamVolume:[0-9]+|Current:.*"; }
BEFORE=$(loud); part "(Play|Pause)" 50 50 where; X=$PX; Y=$PY; adb shell input swipe $((X - 125)) $Y $X $((Y - 125)) 400; sleep 2; shot 05a-volume
note "Volume before: $BEFORE, after the turn: $(loud)"; if [ "$BEFORE" != "$(loud)" ]; then pass "turning the ring changes the volume"; else fail "turning the ring changes the volume"; fi
expect "turning does not change the widget" 'content-desc="(Play|Pause)\.' "$(ui)"
adb shell input swipe $((X + 50)) $Y $((X - 60)) $Y 150; sleep 2; if ui | grep -qE 'content-desc="(Play|Pause)\.'; then fail "a swipe on the artwork changes the widget"; else pass "a swipe on the artwork changes the widget"; fi
for i in 1 2 3 4; do fix 0; done; adb shell input swipe $X $Y $X $Y 1200; sleep 1; shot 05a-widgets; expect "a long touch opens the list" 'content-desc="Music"' "$(ui)"; part "Music" 50 50; expect "and music can be chosen again" 'content-desc="(Play|Pause)\.' "$(ui)"
# The dial, the light around the edge and the waves, all at once. An emulator draws far more slowly than the unit, so this is only noted.
adb shell dumpsys gfxinfo $PKG reset >/dev/null; for i in 1 2 3 4 5 6; do fix 20; done; shot 05b-home
note "Home drawing: $(adb shell dumpsys gfxinfo $PKG | grep -E 'Total frames|Janky|percentile' | tr '\n' ' ')"
# The music screen. It is not open to other apps, so it is started as root.
adb shell am start -W -n $PKG/.MusicActivity >/dev/null; sleep 2; shot 05c-music; expect "the music screen opens" 'text="Energetic"' "$(ui)"
MUSICMEM=$(adb shell dumpsys meminfo $PKG | grep -m1 -E "TOTAL" | grep -oE '[0-9]+' | head -1); note "Memory with the music screen over the home screen: ${MUSICMEM} KB"
adb shell input keyevent 4; sleep 1
# The full map. It is not open to other apps, so it is started as root.
adb shell am start -W -n $PKG/.MapActivity >/dev/null; sleep 4; shot 06b-map
M=$(ui); expect "the map opens with its credit" "OpenStreetMap contributors" "$M"
if grep -q "Map not available" <<< "$M"; then fail "the map file can be read"; else pass "the map file can be read"; fi
tap "Search places"; expect "no typing while moving" "Typing is off while moving" "$(ui)"
tap "Petrol"; sleep 2; expect "petrol stations near the car are listed" "Petrol near you" "$(ui)"; shot 06c-petrol
adb shell input keyevent 4; sleep 1; adb shell dumpsys gfxinfo $PKG reset >/dev/null
for i in 1 2 3 4 5 6; do adb shell input swipe 900 300 400 500 400; done; for i in 1 2 3; do tap "–"; done; sleep 2
note "Map drawing: $(adb shell dumpsys gfxinfo $PKG | grep -E 'Total frames|Janky|percentile' | tr '\n' ' ')"
MAPMEM=$(adb shell dumpsys meminfo $PKG | grep -m1 -E "TOTAL" | grep -oE '[0-9]+' | head -1)
if [ "${MAPMEM:-999999}" -lt 150000 ]; then pass "memory with the map open, ${MAPMEM} KB"; else fail "memory with the map open, ${MAPMEM} KB"; fi
adb shell input keyevent 4; adb shell am start -W -n $PKG/.HomeActivity >/dev/null; sleep 2
sleep 5; note "Trip: $(prefs | grep trip | tr '\n' ' ')"; expect "the trip is saved" 'trip.m">[1-9]' "$(prefs)"
# The M-2 north of Lahore, where the map says 120. The sign must come, and go to the page that corrects it.
for i in $(seq 0 9); do adb emu geo fix 74.20689 $(awk "BEGIN{printf \"%.5f\", 31.6365 + $i * 0.00018}") 200 8 20 >/dev/null; sleep 1; done; shot 06f-limit
expect "the road's limit is shown" 'Road limit 120' "$(ui)"
for i in 1 2 3; do adb emu geo fix 74.20689 31.63812 200 8 0 >/dev/null; sleep 1; done; part "Speed" 50 28; expect "a tap on the sign opens the road's page" 'M2 Motorway' "$(ui)"; shot 06g-roads
tap "110"; expect "a road's limit can be corrected" 'limit.own">120.*110.M2 Motorway' "$(prefs)"; adb shell input keyevent 4; sleep 1; expect "and the sign shows it" 'Road limit 110' "$(ui)"
for i in 1 2; do fix 20; done
# This emulator repeats the last position for ever, so GPS itself is switched off to make the speed old.
# Android 9 switches GPS through this list; writing location_mode alone changes nothing there.
adb shell settings put secure location_providers_allowed -gps; sleep 7
S=$(ui); expect "old speed is not shown" 'Speed not known' "$S"; expect "and the reason is given" "Location is switched off" "$S"
note "With GPS off: $(grep -oE 'content-desc="[^"]*"' <<< "$S" | grep -v '""' | head -4 | tr '\n' ' ') providers: $(adb shell settings get secure location_providers_allowed)"
adb shell am start -W -n $PKG/.MapActivity >/dev/null; sleep 2; tap "Search places"; sleep 1
adb shell input text "gulbarg"; sleep 3; expect "search works without internet and forgives spelling" 'text="Gulberg"' "$(ui)"; shot 06d-search
# The name in a result is smaller than the row around it, so tap() would skip it as half-scrolled.
B=$(ui | grep -oE 'text="Gulberg"[^>]*bounds="[^"]*"' | head -1 | grep -oE '[0-9]+' | tail -4 | xargs)
read -r x1 y1 x2 y2 <<< "$B"; adb shell input tap $(((x1 + x2) / 2)) $(((y1 + y2) / 2)); sleep 2; expect "a chosen place offers directions" 'text="Go"' "$(ui)"; shot 06e-chosen
tap "Go"; sleep 2; expect "directions wait for GPS in the widget" 'Directions to Gulberg' "$(ui)"
adb shell settings put secure location_providers_allowed +gps; for i in 1 2 3 4 5 6; do fix 20; done
S=$(ui); expect "the next turn is in the widget" ' to Gulberg' "$S"; expect "with what to do" '(In|Now).*(Turn|Bear|Keep|Take|Make|Roundabout|arrived)' "$S"; shot 06h-guiding
expect "the place is kept for after a power cut" 'guide.goal">[0-9]+.[0-9]+' "$(prefs)"
WAYMEM=$(adb shell dumpsys meminfo $PKG | grep -m1 -E "TOTAL" | grep -oE '[0-9]+' | head -1)
if [ "${WAYMEM:-999999}" -lt 150000 ]; then pass "memory with directions on, ${WAYMEM} KB"; else fail "memory with directions on, ${WAYMEM} KB"; fi
note "Directions: $(adb shell run-as $PKG cat /data/data/$PKG/files/journal.txt 2>/dev/null | grep -i directions | tail -4 | tr '\n' ' ')"
adb shell am start -W -n $PKG/.MapActivity >/dev/null; sleep 2; shot 06i-guiding-map; tap "End"; tap "Tap again to end"; sleep 1
if prefs | grep -q 'guide.goal'; then fail "End ends the directions"; else pass "End ends the directions"; fi
adb shell settings put secure location_providers_allowed -gps; sleep 1
adb shell input keyevent 4; sleep 1; adb shell am start -W -n $PKG/.HomeActivity >/dev/null
adb shell settings put secure location_providers_allowed +gps
if prefs | grep -qE "74\.35|31\.5"; then fail "position was saved"; else pass "position is never saved"; fi

# Drives, fuel and service, typed as the owner would.
type_in() { # the nth empty or filled box, then the text
  local b n
  for n in 1 2 3 4 5 6; do b=$(ui | grep -oE 'class="android.widget.EditText"[^>]*bounds="[^"]*"' | sed -n "$1p" | grep -oE '[0-9]+' | tail -4 | xargs); [ -n "$b" ] && break; echo "BOX $1 NOT SHOWN (try $n)" >&2; sleep 1; done
  if [ -z "$b" ]; then fail "box $1 not found"; return 1; fi
  read -r x1 y1 x2 y2 <<< "$b"; adb shell input tap $(((x1 + x2) / 2)) $(((y1 + y2) / 2)); sleep 1; adb shell input text "$2"; sleep 1
  # Back closes the keyboard, as the owner would. Without a keyboard it would leave the page.
  if adb shell dumpsys input_method | grep -q "mInputShown=true"; then adb shell input keyevent 4; KEYBOARD=seen; sleep 1; fi
}
KEYBOARD=none
# Small texts inside a card that can be tapped as a whole.
press() {
  local b; b=$(ui | grep -oE "text=\"$1\"[^>]*bounds=\"[^\"]*\"" | head -1 | grep -oE '[0-9]+' | tail -4 | xargs)
  if [ -z "$b" ]; then fail "text not found: $1"; return 1; fi
  read -r x1 y1 x2 y2 <<< "$b"; adb shell input tap $(((x1 + x2) / 2)) $(((y1 + y2) / 2)); sleep 1
}
for i in 1 2 3 4; do fix 0; done; part "Speed" 50 91; for i in 1 2 3; do fix 20; done; shot 12-drive; expect "the trip on the dial opens the drives" "Average speed" "$(ui)"
tap "Start a new drive"; tap "Tap again to confirm"; sleep 1
expect "the finished drive is filed" "^[0-9]+,[0-9]+,[1-9].*,end" "$(adb shell run-as $PKG cat /data/data/$PKG/files/drives.csv)"
tap "History"; shot 13-history; expect "and listed" "Finished drives" "$(ui)"
# The emulator still repeats its last position at 72 km/h, so Raah must refuse typing until GPS is off.
tap "Fuel"; tap "Add a fill"; expect "nothing can be typed while moving" "when the car is standing still" "$(ui)"
adb shell settings put secure location_providers_allowed -gps; sleep 7
type_in 1 35; type_in 2 250; type_in 3 10000; shot 14-fill
note "Keyboard: $KEYBOARD. Save button: $(ui | grep -oE 'text="Save"[^>]*bounds="[^"]*"' | grep -oE 'bounds.*')"; tap "Save"
expect "a fill can be typed and saved" ",35.00,250.00,10000,full,end" "$(adb shell run-as $PKG cat /data/data/$PKG/files/fuel.csv)"
note "After Save: $(ui | grep -oE 'text="[^"]+"' | sed -n 6,20p | tr '\n' ' ')"
adb shell pm grant $PKG android.permission.WRITE_EXTERNAL_STORAGE; tap "Export as CSV"; sleep 1
expect "the fuel log can be exported" "35.00,250.00,8750,10000,yes" "$(adb shell cat /sdcard/Download/Raah/raah-fuel.csv)"
# The next fill starts with the last price. Typing must replace it, not add to it.
tap "Add a fill"; type_in 1 30; type_in 2 260; type_in 3 10400; tap "Save"
expect "a new price replaces the remembered one" ",30.00,260.00,10400,full,end" "$(adb shell run-as $PKG cat /data/data/$PKG/files/fuel.csv)"
tap "Service"; press "Tap to set a reminder"; tap "5,000"; shot 15-service
expect "a service reminder can be set" 'service.oil.every">5000' "$(prefs)"
adb shell settings put secure location_providers_allowed +gps
adb shell am start -n $PKG/.HomeActivity >/dev/null; sleep 2

adb shell cmd package set-home-activity $PKG/.HomeAlias >/dev/null 2>&1
if home_now | grep -q "$PKG"; then fail "Raah became home without being asked"; else pass "installing Raah does not change the home screen"; fi
raah; tap "Home screen"; tap "Make Raah the home screen"; sleep 2; shot 07-choose-home
adb shell cmd package set-home-activity $PKG/.HomeAlias >/dev/null; adb shell input keyevent 3; sleep 2
if home_now | grep -q "$PKG"; then pass "Raah can be the home screen"; else fail "home is $(home_now)"; fi

key_off_on; wait_front "waking plays the welcome" WelcomeActivity 12; sleep 2; shot 08-welcome; sleep 3; shot 08b-dua
sleep 5; expect "the car log notes the welcome and its sound" "Welcome sound played" "$(journal)"
wait_front "the welcome closes by itself" 'Home(Activity|Alias)' 14
# Many units close apps while they sleep. The welcome must still come.
adb shell input keyevent 223; sleep 3; adb shell "kill -9 \$(pidof $PKG)"; sleep 2; adb shell input keyevent 224; adb shell wm dismiss-keyguard
wait_front "the welcome plays even if the unit closed Raah in its sleep" WelcomeActivity 24; sleep 12
adb shell am start -a android.settings.SETTINGS >/dev/null; sleep 3
key_off_on; wait_front "the welcome also plays over another app" WelcomeActivity 12
sleep 9; wait_front "then that app is back" com.android.settings 14
adb shell input keyevent 3; sleep 2
# Reverse gear during the welcome: another app, in the camera's place, covers it. The sound must still play to its end.
key_off_on; wait_front "the welcome comes once more" WelcomeActivity 12; adb shell am start -a android.settings.SETTINGS >/dev/null; sleep 8
expect "the welcome sound goes on behind the camera" "Welcome sound played .*another app in front" "$(journal | tail -4)"
wait_front "and the camera stays in front" com.android.settings 4
adb shell input keyevent 3; sleep 2
tap "All apps"; sleep 1; shot 09-apps; expect "the original home is in All apps" "Original home|Launcher|Quickstep" "$(ui)"
adb shell input keyevent 3; sleep 2

# Open an app after the welcome: Settings plays the part of Open Headunit.
raah; tap "Your apps"
B=$(ui | grep -oE 'text="(Choose an app|[^"]*\(change\))"[^>]*bounds="[^"]*"' | tail -1 | grep -oE '[0-9]+' | tail -4 | xargs)
read -r x1 y1 x2 y2 <<< "$B"; adb shell input tap $(((x1 + x2) / 2)) $(((y1 + y2) / 2)); sleep 2
tap "Settings"; tap "Welcome"; tap "Settings"
expect "an app can be chosen to open by itself" 'autostart">headunit' "$(prefs)"
adb shell input keyevent 3; sleep 2; key_off_on; sleep 8; wait_front "the chosen app opens after the welcome" com.android.settings 20
adb shell input keyevent 3; sleep 2; raah; tap "Welcome"; tap "Stay on Raah"

# The search for the unit's own volume control, which starts only while the car stands, with the volume changed from outside while it listens.
tap "Car log"; adb shell pm grant $PKG android.permission.WRITE_EXTERNAL_STORAGE; adb shell rm -f /sdcard/Download/Raah/raah-volume.txt; for i in 1 2 3 4; do fix 0; done; FROM=$(date +%s); tap "Start looking"
# The screen is not read here: uiautomator waits for a screen that stands still, and the seconds on it count down.
for i in $(seq 1 60); do sleep 2; SET=$(adb shell media volume --stream 3 --set $((3 + i % 2 * 3)) 2>&1 | tail -1); [ "$i" = 15 ] && shot 11-volume-search; adb shell ls /sdcard/Download/Raah/raah-volume.txt >/dev/null 2>&1 && break; done; sleep 2; shot 12-volume-found
note "Volume search: done after $(($(date +%s) - FROM)) s, last change: $SET"
adb exec-out cat /sdcard/Download/Raah/raah-volume.txt > "$OUT/raah-volume.txt"
expect "the volume search notices the change" "moved at .*Android volume" "$(cat "$OUT/raah-volume.txt")"
note "Volume search: $(wc -l < "$OUT/raah-volume.txt") lines: $(grep '^\* ' "$OUT/raah-volume.txt" | head -12 | cut -c1-160 | tr '\n' '~')"

note "Car log: $(journal | tail -22 | sed -E 's/^.{16}//' | tr '\n' '~')"
MEM=$(adb shell dumpsys meminfo $PKG | grep -m1 -E "TOTAL" | grep -oE '[0-9]+' | head -1)
note "Memory in use ${MEM} KB (limit 150000)"
if [ "${MEM:-999999}" -lt 150000 ]; then pass "memory under 150 MB"; else fail "memory under 150 MB"; fi

echo "Restarting the emulator"
adb logcat -d > "$OUT/logcat-1.txt"
# Each step says that it is done, because this once stood still for ten minutes.
timeout 60 adb shell sync || echo "sync did not finish"
timeout 60 adb reboot || echo "reboot did not answer"; sleep 10
export -f wait_boot; timeout 240 bash -c wait_boot || { fail "the unit starts again"; timeout 20 adb devices; timeout 20 adb logcat -d | tail -60; }
echo "Started again"; sleep 15
timeout 30 adb root >/dev/null 2>&1; sleep 2; timeout 60 adb wait-for-device || echo "adb did not come back"
timeout 60 adb logcat -d > "$OUT/logcat-2.txt"
expect "the welcome plays after a full start" "WelcomeActivity" "$(cat "$OUT/logcat-2.txt")"
wait_front "Raah is the home screen after a full start" 'Home(Activity|Alias)' 10; shot 10-after-restart
expect "the settings survive a restart" 'accent">zafran' "$(prefs)"

sleep 8; adb logcat -c; adb shell am crash $PKG; sleep 5
same_home "after a crash the original home is back"; shot 11-after-crash
adb shell am start -W -n $PKG/.HomeActivity >/dev/null; sleep 3
raah; tap "Home screen"; expect "the crash is explained" "stepped aside" "$(ui)"
tap "Make Raah the home screen"; sleep 2; adb shell cmd package set-home-activity $PKG/.HomeAlias >/dev/null; sleep 9
for i in 1 2 3; do adb shell am force-stop $PKG; sleep 1; adb shell am start -n $PKG/.HomeActivity >/dev/null; sleep 3; done
same_home "after three failed starts the original home is back"
raah; tap "Home screen"; tap "Make Raah the home screen"; sleep 2; adb shell cmd package set-home-activity $PKG/.HomeAlias >/dev/null
adb shell am start -n $PKG/.HomeActivity >/dev/null; sleep 3
raah; tap "Home screen"; tap "Put the original home screen back"; sleep 2
same_home "the put-back button restores the original home"
adb uninstall $PKG >/dev/null; sleep 4
same_home "uninstalling leaves the original home screen"

adb logcat -d > "$OUT/logcat-3.txt"; cat "$OUT"/logcat-?.txt > "$OUT/logcat.txt"; rm -f "$OUT"/logcat-?.txt
# Our deliberate crash is labelled by Android as "shell-induced". Any other crash of this app is a failure.
if unexpected_crashes "$OUT/logcat.txt" > "$OUT/crash.txt"; then
  fail "the app crashed"; note "$(head -20 "$OUT/crash.txt" | tr '\n' '~')"
else pass "no unexpected crashes"; fi
# Two screens as text in the log, because not every reader can download the results file.
for f in 05b-home 08-welcome; do echo "IMAGE-BEGIN $f"; base64 -w 4000 "$OUT/$f.png"; echo "IMAGE-END"; done
while read -r m; do fail "$m"; done < "$MISSING"
echo "::notice title=Raah on Android 9::${SUMMARY}Failures: $FAILS"
exit $((FAILS > 0))
