"""Shows from a list of threads (debuggerd -j) what the screen's thread does, and which threads wait for a lock or the storage."""
import re, sys
text = open(sys.argv[1], errors="replace").read()
threads = re.findall(r'^"[^\n]*\n(?:[^\n]+\n)*', text, re.M)
if not threads: print("nothing to read:", text[:150].replace("\n", " "))
shown = 0
for t in threads:
    frames = re.findall(r"^  (?:at |- waiting|- locked|native: ).*", t, re.M)
    first = t.startswith('"main"')
    idle = re.search(r"nativePollOnce|Object\.wait|Unsafe\.park|Thread\.sleep|IPCThreadState::joinThreadPool", t)
    busy = " Blocked" in t.split("\n")[0] or re.search(r"\bD\b|fsync|libcore\.io|FileOutputStream|SQLite|Binder(?:Proxy)?\.transact", t)
    if not first and (not busy or (idle and not re.search("fsync|SQLite|transactNative", t))): continue
    print(t.split("\n")[0][:90])
    for f in [x for x in frames if "native:" not in x][:14]: print(f)
    shown += 1
    if shown == 12: break
