#!/usr/bin/env bash
# Makes the simulated unit as bad as the one in the car: a storage and a system that do not answer for a while, and a busy processor.
# Shows whether Raah freezes, whether Android closes it, and whether Android then forgets that Raah is the home app.
# The version of 2 January (dc94a61) is closed in it while the storage stands still, and loses its place as home app.
# Usage: slow.sh <apk> <name>. Needs one running emulator, /tmp/song.apk, and /tmp/freeze (made from scripts/freeze.c).
set -uo pipefail
OUT=slow-results; mkdir -p "$OUT"; APK=$1; NAME=$2; PKG=app.raah.home; BAD=0; DATA=/data/data/$PKG
say() { echo "[$NAME] $1"; }
adb root >/dev/null 2>&1; sleep 2; adb wait-for-device
adb shell wm density 160; adb shell settings put secure location_mode 3
# Many car units never show Android's "isn't responding" window. Android then closes the app without a word.
adb shell settings put global hide_error_dialogs 1
fresh() { # Raah as on its first day.
  adb uninstall $PKG >/dev/null 2>&1; adb install -r "$APK" >/dev/null || exit 1
  for p in ACCESS_FINE_LOCATION READ_EXTERNAL_STORAGE; do adb shell pm grant $PKG android.permission.$p; done
  adb shell cmd notification allow_listener $PKG/$PKG.MediaAccessService
  OWNER=$(adb shell stat -c %u $DATA)
}
fresh
adb install -r /tmp/song.apk >/dev/null
ready() { adb push /tmp/freeze /dev/freeze >/dev/null; adb shell chmod 755 /dev/freeze; adb shell am start-foreground-service app.raah.probe/.TestSongService >/dev/null; }
again() { # A new start of the unit.
  timeout 20 adb reboot; sleep 5; timeout 120 adb wait-for-device
  for i in $(seq 1 60); do [ "$(timeout 5 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 2; done
  timeout 10 adb root >/dev/null 2>&1; sleep 2; timeout 30 adb wait-for-device; adb shell input keyevent 82; sleep 5; ready
}
ready

home() { adb shell cmd package resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN | tail -1; }
begin() { # begin <lite> <middle widget>: a fresh Raah as the home app
  adb shell am force-stop $PKG; sleep 1
  adb shell "mkdir -p $DATA/shared_prefs; rm -f $DATA/files/journal.txt $DATA/files/on-screen; echo '<map><string name=\"setup.done\">1</string><string name=\"welcome\">0</string><string name=\"lite\">$1</string><string name=\"cockpit.middle\">$2</string></map>' > $DATA/shared_prefs/raah.xml; chown -R $OWNER:$OWNER $DATA/shared_prefs; restorecon -R $DATA"
  adb shell pm enable $PKG/$PKG.HomeAlias >/dev/null; adb shell cmd package set-home-activity $PKG/.HomeAlias >/dev/null
  adb logcat -c; adb logcat -b events -c
  adb shell input keyevent 3; sleep 20; PID=$(adb shell pidof $PKG)
  say "$3: running as $PID, home is $(home)"
}
report() {
  sleep 6; P=$(adb shell pidof $PKG)
  [ -f "$OUT/$NAME-$1-$PKG.txt" ] && say "threads noted: $(grep -c 'sysTid=' "$OUT/$NAME-$1-$PKG.txt") of Raah, $(grep -c 'sysTid=' "$OUT/$NAME-$1-system_server.txt") of the system"
  if [ "$P" = "$PID" ]; then say "RESULT $1: Raah kept running"; else say "RESULT $1: Raah was CLOSED ($PID to ${P:-none})"; BAD=1
    for w in $PKG system_server; do [ -f "$OUT/$NAME-$1-$w.txt" ] && { cat "$OUT/$NAME-$1-$w-still.txt"; python3 scripts/stuck.py "$OUT/$NAME-$1-$w.txt"; } | cut -c1-230 | sed "s/^/[$NAME] while it stood still, $w: /"; done
  fi
  H=$(home); say "RESULT $1: home is now $H"; grep -q "$PKG" <<< "$H" || BAD=1
  say "RESULT $1: on screen $(adb shell dumpsys activity activities | grep -m1 mResumedActivity | grep -oE '[a-z.]+/[A-Za-z.]+')"
  adb exec-out screencap -p > "$OUT/$NAME-$1.png"
  adb logcat -b events -d | grep -E "am_crash|am_anr|am_kill|am_proc_died" | grep -i raah | cut -c1-230 | sed "s/^/[$NAME] event: /" | head -6
  adb logcat -d | grep -E "ANR in|Reason:|Input dispatching timed out|Clearing package preferred|Skipped [0-9]+ frames|Raah does not answer" | cut -c1-900 | sed "s/^/[$NAME] log: /" | head -8
  # Where Raah's screen was waiting when Android gave up on it, and where the unit's system was.
  for t in $(adb shell ls -t /data/anr 2>/dev/null | head -1); do adb shell cat "/data/anr/$t" > "$OUT/$NAME-$1-anr.txt"; grep -A28 '^"main" prio' "$OUT/$NAME-$1-anr.txt" | grep -E '^"main"|  at |waiting' | head -60 | cut -c1-150 | sed "s/^/[$NAME] anr: /"; done; adb shell "rm -f /data/anr/*"
  adb shell cat $DATA/files/journal.txt 2>/dev/null | tail -8 | sed "s/^/[$NAME] car log: /"
}
taps() { for i in $(seq 1 "$1"); do timeout 8 adb shell input tap 640 200 >/dev/null 2>&1 & sleep 2; done; }

# What Raah and the unit's system wait for while the storage stands still. Android's own note comes only after it, when nobody waits any more.
stacks() {
  sleep 14
  for w in $PKG system_server; do P=$(adb shell pidof $w | cut -d' ' -f1); F="$OUT/$NAME-$1-$w"
    # The threads that stand still in the kernel, with the place, and then what every thread was doing.
    timeout 8 adb shell "for t in /proc/$P/task/*; do grep -q '^State:.D' \$t/status && echo \"\${t##*/} \$(cat \$t/comm) \$(cat \$t/wchan) \$(head -4 \$t/stack | tr '\n' ' ')\"; done" > "$F-still.txt" 2>&1
    timeout 10 adb shell debuggerd -b "$P" > "$F.txt" 2>&1
  done
}

# Several times, because it depends on the moment. Raah was only ever closed in the first freeze after it was installed, so each time it is new.
for n in 1 2 3 4; do [ $n = 3 ] && again; [ $n = 1 ] || fresh; begin 1 song "storage $n"; adb shell "/dev/freeze /data 28; echo storage stood still: \$?" & F=$!; stacks "storage-$n" & K=$!; taps 13; wait $F $K; report "storage-$n"; done

begin 1 song system
S=$(adb shell pidof system_server); adb shell "kill -STOP $S; sleep 12; kill -CONT $S"; report system

# A drive of 40 seconds along Canal Road with the wide map, other apps keeping every core busy.
adb shell settings put global hide_error_dialogs 0
for LITE in 1 0; do
  begin $LITE wide "map, lite $LITE"
  drive() { for i in $(seq "$1" "$2"); do adb emu geo fix "$(awk "BEGIN{print 74.30 + $i * 0.00018}")" "$(awk "BEGIN{print 31.50 + 0.0012 * sin($i / 6)}")" 200 8 34 >/dev/null; sleep 1; done; }
  drive 1 12; adb exec-out screencap -p > "$OUT/$NAME-map-$LITE.png"
  ticks() { adb shell cat "/proc/$(adb shell pidof $PKG)/stat" | awk '{ print $14 + $15 }'; }
  adb shell dumpsys gfxinfo $PKG reset >/dev/null
  A=$(ticks); T=$(date +%s%3N); drive 13 42; B=$(ticks); U=$(date +%s%3N)
  say "RESULT map, lite $LITE: $(((B - A) * 1000 / (U - T)))% of one core while driving"
  say "RESULT map, lite $LITE: $(adb shell dumpsys gfxinfo $PKG | grep -E 'Total frames|Janky|50th|99th' | tr '\n' ' ')"
  say "RESULT map, lite $LITE: $(adb shell dumpsys meminfo $PKG | grep -E 'TOTAL|Graphics:|Native Heap:' | head -3 | tr -s ' ' | tr '\n' ';')"
  adb shell am profile start --sampling 500 $PKG /data/local/tmp/$NAME$LITE.trace; drive 43 52; adb shell am profile stop $PKG; sleep 2
  adb pull /data/local/tmp/$NAME$LITE.trace "$OUT/" >/dev/null; for t in main map; do python3 scripts/profile.py "$OUT/$NAME$LITE.trace" $t | head -40 | sed "s/^/[$NAME] PROFILE lite $LITE /"; done
  CORES=$(adb shell nproc); adb shell "for i in \$(seq 1 $((CORES * 2))); do timeout 25 sh -c 'while :; do :; done' & done; wait" & L=$!
  adb logcat -c; drive 53 72; wait $L
  say "busy unit: $(adb logcat -d | grep -cE 'Skipped [0-9]+ frames') notes of skipped frames"
  report "map-busy-$LITE"
done
exit $BAD
