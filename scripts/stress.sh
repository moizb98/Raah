#!/usr/bin/env bash
# Opens and closes other apps many times with Raah as the home screen and music playing, and looks for crashes and delays.
# Usage: stress.sh <apk> <name> <lite: 1 or 0>. Needs one running emulator.
set -uo pipefail
OUT=stress-results; mkdir -p "$OUT"; APK=$1; NAME=$2; LITE=${3:-1}; PKG=app.raah.home; BAD=0
say() { echo "[$NAME] $1"; }
adb root >/dev/null 2>&1; sleep 2; adb wait-for-device
adb shell wm density 160; adb shell settings put secure location_mode 3
adb uninstall $PKG >/dev/null 2>&1; adb install -r "$APK" || exit 1
say "abi $(adb shell getprop ro.product.cpu.abi), heap limit $(adb shell getprop dalvik.vm.heapgrowthlimit), cores $(adb shell nproc)"
for p in ACCESS_FINE_LOCATION READ_EXTERNAL_STORAGE; do adb shell pm grant $PKG android.permission.$p; done
adb shell cmd notification allow_listener $PKG/$PKG.MediaAccessService
OWNER=$(adb shell stat -c %u /data/data/$PKG)
adb shell "mkdir -p /data/data/$PKG/shared_prefs; echo '<map><string name=\"setup.done\">1</string><string name=\"lite\">$LITE</string></map>' > /data/data/$PKG/shared_prefs/raah.xml; chown -R $OWNER:$OWNER /data/data/$PKG/shared_prefs; restorecon -R /data/data/$PKG"
adb shell pm enable $PKG/$PKG.HomeAlias; adb shell cmd package set-home-activity $PKG/.HomeAlias
# A long quiet tone as the song, played by the emulator's own music app.
python3 -c "
import wave,math,struct
w=wave.open('/tmp/song.wav','w');w.setparams((1,2,8000,0,'NONE','x'))
w.writeframes(b''.join(struct.pack('<h',int(900*math.sin(i/9))) for i in range(8000*900)));w.close()"
adb push /tmp/song.wav /sdcard/Music/song.wav >/dev/null
for p in READ_EXTERNAL_STORAGE WRITE_EXTERNAL_STORAGE; do adb shell pm grant com.android.music android.permission.$p 2>&1 | head -2; done
adb shell am start -W -a android.intent.action.VIEW -d file:///sdcard/Music/song.wav -t audio/x-wav >/dev/null 2>&1; sleep 5
say "player: $(adb shell dumpsys media_session | grep -E 'state=PlaybackState|description=' | head -3 | tr '\n' ' ')"
adb logcat -c; adb logcat -b events -c
adb shell input keyevent 3; sleep 14
say "first home pid $(adb shell pidof $PKG)"
adb exec-out screencap -p > "$OUT/$NAME-home.png"
adb shell dumpsys gfxinfo $PKG reset >/dev/null; sleep 6
say "drawing: $(adb shell dumpsys gfxinfo $PKG | grep -E 'Total frames|Janky|percentile' | tr '\n' ' ')"
say "processor: $(adb shell top -b -n 2 -d 3 -q -o %CPU,ARGS | grep -E "$PKG|surfaceflinger|system_server" | tail -4 | tr '\n' ';')"
say "memory: $(adb shell dumpsys meminfo $PKG | grep -E 'TOTAL|Graphics:|Native Heap:|Java Heap:' | tr -s ' ' | tr '\n' ';')"
PID=$(adb shell pidof $PKG); OPEN=""; BACK=""
for i in $(seq 1 "${ROUNDS:-40}"); do
  T=$(adb shell am start -W -n com.android.settings/.Settings 2>/dev/null | grep -oE 'TotalTime: [0-9]+' | grep -oE '[0-9]+'); OPEN="$OPEN ${T:-x}"
  # Sometimes a short stay, sometimes a longer one, and sometimes the unit asks for memory back.
  if [ $((i % 5)) = 0 ]; then adb shell am send-trim-memory $PKG COMPLETE >/dev/null 2>&1; fi
  sleep $((i % 3))
  A=$(date +%s%3N); adb shell input keyevent 3
  for n in $(seq 1 40); do F=$(adb shell dumpsys activity activities | grep mResumedActivity); grep -q "$PKG" <<< "$F" && break; if grep -q Resolver <<< "$F"; then say "round $i: Android asks for the home app"; BAD=$((BAD + 1)); adb shell cmd package set-home-activity $PKG/.HomeAlias; adb shell input keyevent 4; adb shell input keyevent 3; fi; done
  BACK="$BACK $(($(date +%s%3N) - A))"
  sleep $((i % 4))
  P=$(adb shell pidof $PKG); if [ "$P" != "$PID" ]; then say "round $i: Raah was closed and started again ($PID to $P)"; BAD=$((BAD + 1)); PID=$P; fi
done
say "opening Settings, ms:$OPEN"; say "back to Raah, ms:$BACK"
say "memory after: $(adb shell dumpsys meminfo $PKG | grep -E 'TOTAL|Graphics:|Native Heap:|Java Heap:|Activities:' | tr -s ' ' | tr '\n' ';')"
# The kind of closing that gives an app no chance to say anything, as a fault in a graphics driver does.
adb shell input keyevent 3; sleep 3; adb shell cmd package resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN | tail -1 | sed "s/^/[$NAME] home before the forced closing: /"
adb shell kill -SEGV "$(adb shell pidof $PKG)"; sleep 8
adb exec-out screencap -p > "$OUT/$NAME-closed.png"
adb shell cmd package resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN | tail -1 | sed "s/^/[$NAME] home after the forced closing: /"
adb shell am start -W -n $PKG/.HomeActivity >/dev/null 2>&1; sleep 3
say "events:"; adb logcat -b events -d | grep -E "am_crash|am_anr|am_kill|am_proc_died" | grep -i raah | head -20
say "log:"; adb logcat -d | grep -E "FATAL|Fatal signal|Abort message|Clearing package preferred|ANR in|OpenGLRenderer|Skipped [0-9]+ frames|OutOfMemory|has died|#[0-9]+ pc" | head -60
say "car log: $(adb shell cat /data/data/$PKG/files/journal.txt 2>/dev/null | tail -15)"
say "problems: $BAD"
