"""Shows from a list of threads (debuggerd -b) what the screen's thread does, and which threads wait for a lock, an answer or the storage."""
import re, sys
text = open(sys.argv[1], errors="replace").read()
threads = re.findall(r'^"[^\n]*sysTid=(?:[^\n]+\n)+', text, re.M)
if not threads: print("nothing to read:", text[:150].replace("\n", " "))
shown = 0
for i, t in enumerate(threads):
    frames = [re.sub(r"#(\d+) pc [0-9a-f]+ +", r"#\1 ", f).strip() for f in re.findall(r"^ +#.*", t, re.M)]
    top = " ".join(frames[:4])
    # Resting threads wait for messages, for work or for a call, without a lock.
    lock = "art::Monitor" in t or "ConditionVariable::WaitHoldingLocks" in top and "Object.wait" not in t
    file = re.search(r"(?:open|write|fsync|fdatasync|rename|unlink|mkdir|pwrite|ftruncate|fallocate|chmod|utimen)\w*[+ )]", top)
    call = "transact" in t and "joinThreadPool" not in top
    if i and not (lock or file or call): continue
    print(t.split("\n")[0][:90])
    for f in [x for x in frames if "art_quick" not in x and "interpreter" not in x.lower()][:22]: print("  " + f[:200])
    shown += 1
    if shown == 14: break
