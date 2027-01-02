"""Prints where an Android method trace (am profile, sampling) spent its time. Usage: profile.py <file.trace> [thread]"""
import collections, struct, sys
data = open(sys.argv[1], "rb").read(); want = sys.argv[2] if len(sys.argv) > 2 else "main"
head, body = data.split(b"*end\n", 1); threads, names, part = {}, {}, ""
for line in head.decode(errors="replace").split("\n"):
    if line.startswith("*"): part = line
    elif part == "*threads" and line: k, v = line.split("\t")[:2]; threads[int(k)] = v
    elif part == "*methods" and line: f = line.split("\t"); names[int(f[0], 16)] = f[1] + "." + f[2]
version, offset = struct.unpack_from("<HH", body, 4); size = struct.unpack_from("<H", body, 16)[0] if version >= 3 else 10
total, stack, last = collections.Counter(), [], 0
for i in range(offset, len(body) - size + 1, size):
    tid, method, cpu = struct.unpack_from("<HII", body, i)
    if threads.get(tid) != want: continue
    if method & 3 == 0: stack.append((method & ~3, cpu))
    elif stack:
        m, t = stack.pop(); last = cpu
        if all(m != x for x, _ in stack): total[m] += cpu - t
print(f"{want}: {last / 1000:.0f} ms of processor time in all")
for m, t in total.most_common(70):
    n = names.get(m, hex(m))
    if "raah" in n or "anvas" in n or "urface" in n or "draw" in n.lower(): print(f"  {t / 1000:8.1f} ms  {n}")
