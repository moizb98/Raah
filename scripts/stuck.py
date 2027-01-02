"""Shows from a list of threads (debuggerd -b) which ones wait for a lock, for another program or for the storage."""
import re, sys
text = open(sys.argv[1], errors="replace").read()
threads = re.findall(r'^"[^\n]*sysTid=(?:[^\n]+\n)+', text, re.M)
if not threads: print("nothing to read:", text[:150].replace("\n", " "))
shown = 0
for t in threads:
    frames = [re.sub(r"#(\d+) pc [0-9a-f]+ +", r"#\1 ", f).strip() for f in re.findall(r"^ +#.*", t, re.M)]
    top = " ".join(frames[:4])
    # Resting threads wait for messages, for work or for a call, without a lock.
    lock = "art::Monitor::Lock" in t or "art::Monitor::Contend" in t
    file = re.search(r"(?:open|write|fsync|fdatasync|rename|unlink|mkdir|pwrite|ftruncate|fallocate|chmod|utimen)\w*[+ )]", top)
    call = re.search(r"IPCThreadState::waitForResponse", top) and "hwbinder" not in top
    if not (lock or file or call): continue
    print(t.split("\n")[0][:90])
    for f in [x for x in frames if "art_quick" not in x and "interpreter" not in x.lower() and "libart.so" not in x][:16]: print("  " + f[:200])
    shown += 1
    if shown == 14: break
