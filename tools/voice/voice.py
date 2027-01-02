#!/usr/bin/env python3
"""Records the spoken directions into home/src/main/assets/turns.pcm. The unit probably has no speech app of its own.

Needs the program pico2wave (Debian and Ubuntu: libttspico-utils, and libttspico-data for the voice, Apache 2.0).
File: "RAAHTALK", the number of clips, the byte where each clip starts and where the last ends, then 16-bit sound, one
channel, 16000 a second. The order of the clips is the order in Talk.kt.
"""
import array, struct, subprocess, sys, tempfile, wave

CLIPS = [
    "Turn left.", "Turn right.", "Bear left.", "Bear right.", "Keep left.", "Keep right.", "Make a U-turn.",
    "Take the exit on the left.", "Take the exit on the right.",
    "At the roundabout, take the first exit.", "At the roundabout, take the second exit.", "At the roundabout, take the third exit.",
    "At the roundabout, take the fourth exit.", "At the roundabout, take the fifth exit.", "At the roundabout, take the sixth exit.",
    "You have arrived.",
    "In 200 metres,", "In 500 metres,", "In 1 kilometre,", "In 2 kilometres,",
    "You will arrive.", "New route.", "Directions started.", "This is the nearest road.", "Roundabout.",
]


def record(text, file):
    subprocess.run(["pico2wave", "-l", "en-GB", "-w", file, text], check=True)
    with wave.open(file) as w:
        assert (w.getframerate(), w.getnchannels(), w.getsampwidth()) == (16000, 1, 2)
        s = array.array("h", w.readframes(w.getnframes()))
    loud = [i for i, x in enumerate(s) if abs(x) > 250]
    s = s[max(0, loud[0] - 400):loud[-1] + 1200]
    k = 29000 / max(abs(x) for x in s)
    return array.array("h", (int(x * k) for x in s)).tobytes()


with tempfile.TemporaryDirectory() as d:
    clips = [record(t, d + "/a.wav") for t in CLIPS]
at = [12 + 4 * (len(clips) + 1)]
for c in clips:
    at.append(at[-1] + len(c))
with open(sys.argv[1], "wb") as f:
    f.write(b"RAAHTALK" + struct.pack(f"<{len(at) + 1}I", len(clips), *at) + b"".join(clips))
for t, c in zip(CLIPS, clips):
    print(f"{len(c) / 32000:.2f} s  {t}")
