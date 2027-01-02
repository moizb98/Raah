// Turns the roads written by ways.py into home/src/main/assets/roads.map. See docs/MAP.md.
// Usage: ways <roads.bin> <names.txt> <output>
// 1. Large junctions are taken apart, so that each turn has its own cost. 2. Roundabouts are found by their shape.
// 3. A contraction hierarchy is made, which lets a slow unit find a route of any length in a moment. 4. All is packed.
#include <bits/stdc++.h>
using namespace std;
typedef vector<unsigned char> Bytes; typedef long long ll; typedef unsigned u32;
static void varint(Bytes& o, u32 v) { while (v > 127) { o.push_back(v & 127 | 128); v >>= 7; } o.push_back(v); }
static void zig(Bytes& o, int v) { varint(o, (u32)v << 1 ^ (u32)(v >> 31)); }
struct Road { int a, b, flags, name, ref, limit, time, points; };
struct Arc { int to, w, id, mid; };              // id: road * 2 + backwards, -1 a turn, -2 a shortcut over mid
enum { TURN = -1, SHORT = -2, LINK = 16, FORWARD = 32, BACKWARD = 64, RING = 256 };
static int n, m; static vector<int> xy, geo, from; static vector<Road> road;
static vector<vector<Arc>> out, in;

/** Compass direction of a road's first 25 metres, seen from one end outwards. */
static double leaving(int e, bool atEnd) {
    int s = atEnd ? from[e + 1] - 1 : from[e], stop = atEnd ? from[e] - 1 : from[e + 1], d = atEnd ? -1 : 1;
    double x0 = geo[2 * s], y0 = geo[2 * s + 1], x = x0, y = y0, left = 900;
    for (int i = s + d; i != stop; i += d) {
        double dx = geo[2 * i] - x, dy = geo[2 * i + 1] - y, l = hypot(dx, dy);
        if (l >= left) { x += dx * left / l; y += dy * left / l; break; }
        left -= l; x = geo[2 * i]; y = geo[2 * i + 1];
    }
    return atan2(x - x0, -(y - y0)) * 180 / M_PI;
}
static double turned(double a, double b) { double t = fmod(b - a + 540, 360); return (t < 0 ? t + 360 : t) - 180; }

static void add(vector<Arc>& l, Arc e) {
    for (auto& x : l) if (x.to == e.to) {
        if (e.w >= x.w && e.id == SHORT) return;
        if (x.id == SHORT && e.id == SHORT) { x = e; return; }
    }
    l.push_back(e);
}
static vector<int> dist_, touched;
struct Item { int d, v; bool operator<(const Item& o) const { return d > o.d; } };
static int contract(int v, bool real, int limit) {
    int added = 0, longest = 0; for (auto& o : out[v]) longest = max(longest, o.w);
    vector<array<int, 3>> make;
    for (auto& i : in[v]) {
        int u = i.to; bool any = false; for (auto& o : out[v]) any |= o.to != u;
        if (!any) continue;
        priority_queue<Item> q; dist_[u] = 0; touched.push_back(u); q.push({0, u}); int most = i.w + longest, settled = 0;
        while (!q.empty()) {
            auto [d, x] = q.top(); q.pop();
            if (d > dist_[x]) continue;
            if (d > most || ++settled > limit) break;
            for (auto& e : out[x]) { if (e.to == v) continue; int k = d + e.w; if (k <= most && k < dist_[e.to]) { if (dist_[e.to] == INT_MAX) touched.push_back(e.to); dist_[e.to] = k; q.push({k, e.to}); } }
        }
        for (auto& o : out[v]) if (o.to != u && dist_[o.to] > i.w + o.w) { added++; if (real) make.push_back({u, o.to, i.w + o.w}); }
        for (int t : touched) dist_[t] = INT_MAX;
        touched.clear();
    }
    for (auto& [a, b, w] : make) { add(out[a], {b, w, SHORT, v}); add(in[b], {a, w, SHORT, v}); }
    return added;
}
static ll hilbert(u32 x, u32 y) { ll d = 0; for (int s = 1 << 15; s; s >>= 1) { int a = (x & s) > 0, b = (y & s) > 0; d += (ll)s * s * ((3 * a) ^ b); if (!b) { if (a) { x = 65535 - x; y = 65535 - y; } swap(x, y); } } return d; }

int main(int, char** arg) {
    FILE* f = fopen(arg[1], "rb"); int head[4]; if (!f || fread(head, 4, 4, f) != 4) return 1;
    n = head[0]; m = head[1]; xy.resize(2 * n); road.resize(m); geo.resize(2 * head[2]); vector<array<int, 2>> ban(head[3]);
    size_t got = fread(xy.data(), 8, n, f) + fread(road.data(), sizeof(Road), m, f) + fread(geo.data(), 8, head[2], f) + fread(ban.data(), 8, head[3], f); fclose(f);
    if (got != (size_t)n + m + head[2] + head[3]) return 1;
    from.assign(m + 1, 0); for (int i = 0; i < m; i++) from[i + 1] = from[i] + road[i].points;
    vector<vector<int>> arms(n); for (int e = 0; e < m; e++) { arms[road[e].a].push_back(2 * e); arms[road[e].b].push_back(2 * e + 1); }   // + 1: the road ends here
    vector<double> away(2 * m); for (int e = 0; e < m; e++) for (int k : {0, 1}) away[2 * e + k] = leaving(e, k);
    auto cls = [&](int e) { return road[e].flags & 15; };
    auto oneway = [&](int e) { int w = road[e].flags & 96; return w == FORWARD || w == BACKWARD; };
    auto enters = [&](int arm) { return (road[arm >> 1].flags & (arm & 1 ? FORWARD : BACKWARD)) != 0; };
    auto leaves = [&](int arm) { return (road[arm >> 1].flags & (arm & 1 ? BACKWARD : FORWARD)) != 0; };

    // Roundabouts: small round rings of one-way road, driven clockwise. On them, the way that stays is the one most to the right.
    int rings = 0;
    for (int e0 = 0; e0 < m; e0++) {
        if (!oneway(e0) || (road[e0].flags & RING) || cls(e0) == 1) continue;
        vector<int> way; int arm = 2 * e0 + ((road[e0].flags & BACKWARD) ? 1 : 0); double turn = 0, length = 0; bool closed = false;
        vector<pair<double, double>> shape;
        for (int step = 0; step < 24; step++) {
            int e = arm >> 1, a = from[e], b = from[e + 1]; way.push_back(e);
            for (int i = 0; i < b - a; i++) { int k = arm & 1 ? b - 1 - i : a + i; if (!shape.empty()) length += hypot(geo[2 * k] - shape.back().first, geo[2 * k + 1] - shape.back().second); shape.push_back({geo[2 * k], geo[2 * k + 1]}); }
            if (length > 16000) break;
            int end = arm ^ 1, v = end & 1 ? road[e].b : road[e].a, best = -1; double most = -60, back = away[end] + 180;
            for (int x : arms[v]) if (x != end && leaves(x) && oneway(x >> 1)) { double t = turned(back, away[x]); if (t > most && t < 110) { most = t; best = x; } }
            if (best < 0) break;
            turn += most;
            if (best >> 1 == e0) { closed = true; break; }
            if (find(way.begin(), way.end(), best >> 1) != way.end()) break;
            arm = best;
        }
        if (!closed || length < 1200) continue;
        double area = 0; for (size_t i = 0; i < shape.size(); i++) { auto& p = shape[i]; auto& q = shape[(i + 1) % shape.size()]; area += p.first * q.second - q.first * p.second; }
        area /= 2;                               // y grows to the south, so clockwise is positive
        if (area > 0 && area / (length * length) > 0.0665) { rings++; for (int e : way) road[e].flags |= RING; }
    }

    // Junctions of larger roads get one point for each way in and each way out, joined by the turns.
    set<array<int, 2>> banned(ban.begin(), ban.end()); set<int> ruled; for (auto& b : ban) ruled.insert(b[0] & 1 ? road[b[0] >> 1].a : road[b[0] >> 1].b);
    vector<int> px(xy); int N = n; vector<int> inAt(2 * m), outAt(2 * m); int apart = 0; vector<array<int, 3>> turns;
    for (int v = 0; v < n; v++) {
        int large = 0; for (int x : arms[v]) large += cls(x >> 1) <= 4;
        bool split = (arms[v].size() > 2 && large > 1) || ruled.count(v);
        for (int x : arms[v]) { inAt[x] = outAt[x] = v; if (split) { if (enters(x)) { inAt[x] = N++; px.push_back(xy[2 * v]); px.push_back(xy[2 * v + 1]); } if (leaves(x)) { outAt[x] = N++; px.push_back(xy[2 * v]); px.push_back(xy[2 * v + 1]); } } }
        if (!split) continue;
        apart++;
        for (int x : arms[v]) if (enters(x)) for (int y : arms[v]) if (leaves(y) && x != y) {
            // A road that arrives at its end is driven forwards, and one that leaves from its start too.
            if (banned.count({(x >> 1) * 2 + !(x & 1), (y >> 1) * 2 + (y & 1)})) continue;
            double t = turned(away[x] + 180, away[y]), a = fabs(t); int cost = 0;
            if (a > 150) cost = 300; else if (a > 30) { cost = t > 0 ? 100 : 40; if (a > 115) cost += 50; if ((road[x >> 1].flags | road[y >> 1].flags) & (LINK | RING)) cost /= 3; }
            turns.push_back({inAt[x], outAt[y], max(1, cost)});
        }
    }
    out.resize(N); in.resize(N);
    for (int e = 0; e < m; e++) {
        int a = 2 * e, b = 2 * e + 1, w = road[e].time;
        if (road[e].flags & FORWARD) { out[outAt[a]].push_back({inAt[b], w, a, -1}); in[inAt[b]].push_back({outAt[a], w, a, -1}); }
        if (road[e].flags & BACKWARD) { out[outAt[b]].push_back({inAt[a], w, b, -1}); in[inAt[a]].push_back({outAt[b], w, b, -1}); }
    }
    for (auto& [a, b, w] : turns) { out[a].push_back({b, w, TURN, -1}); in[b].push_back({a, w, TURN, -1}); }
    fprintf(stderr, "%d roundabouts, %d junctions taken apart, %d points\n", rings, apart, N);
    if (arg[3][0] == '-') return 0;
    if (getenv("ARCS")) { f = fopen(getenv("ARCS"), "wb"); fwrite(&N, 4, 1, f); for (int v = 0; v < N; v++) for (auto& e : out[v]) { int k[4] = {v, e.to, e.w, e.id}; fwrite(k, 4, 4, f); } fclose(f); }

    // The hierarchy.
    vector<int> rank(N, -1), depth(N, 0); dist_.assign(N, INT_MAX); auto t0 = time(0);
    auto weight = [&](int v) { int s = contract(v, false, 60), d = out[v].size() + in[v].size(); return 4 * s - 2 * d + depth[v] * 2 + (d ? 4 * s / d : 0); };
    priority_queue<Item> q; for (int v = 0; v < N; v++) q.push({weight(v), v});
    vector<vector<Arc>> up(N), down(N); int r = 0;
    while (!q.empty()) {
        auto [p, v] = q.top(); q.pop(); if (rank[v] >= 0) continue;
        int now = weight(v); if (!q.empty() && now > q.top().d) { q.push({now, v}); continue; }
        contract(v, true, r > N - 20000 ? 2000 : 300); rank[v] = r++; up[v] = out[v]; down[v] = in[v];
        auto forget = [&](vector<Arc>& l) { l.erase(remove_if(l.begin(), l.end(), [&](Arc& e) { return e.to == v; }), l.end()); };
        for (auto& o : up[v]) { forget(in[o.to]); depth[o.to] = max(depth[o.to], depth[v] + 1); }
        for (auto& o : down[v]) { forget(out[o.to]); depth[o.to] = max(depth[o.to], depth[v] + 1); }
        vector<Arc>().swap(out[v]); vector<Arc>().swap(in[v]);
    }
    fprintf(stderr, "hierarchy made in %lds\n", (long)(time(0) - t0));

    // Points that lie close together are stored close together, the most important ones apart from the rest.
    vector<int> order(N), place(N); iota(order.begin(), order.end(), 0); vector<ll> key(N);
    for (int v = 0; v < N; v++) key[v] = hilbert((u32)px[2 * v] >> 14, (u32)px[2 * v + 1] >> 14) | (ll)(rank[v] < N - 65536) << 50;
    stable_sort(order.begin(), order.end(), [&](int a, int b) { return key[a] < key[b]; }); for (int i = 0; i < N; i++) place[order[i]] = i;
    const int BLOCK = 16; Bytes graph, roads, near; vector<u32> graphAt, graphRoad, roadsAt; vector<int> number(m, -1), second(m, -1), list; ll arcs = 0;
    for (int i = 0; i < N; i++) {
        int v = order[i]; if (i % BLOCK == 0) { graphAt.push_back(graph.size()); graphRoad.push_back(list.size()); }
        struct One { int to, w, dir, id, mid; }; vector<One> l;
        for (auto& e : up[v]) l.push_back({e.to, e.w, 1, e.id, e.mid});
        for (auto& e : down[v]) {
            bool joined = false;
            for (auto& x : l) if (x.dir == 1 && x.to == e.to && x.w == e.w && (x.id >= 0 ? e.id == (x.id ^ 1) : x.id == e.id && x.mid == e.mid)) { x.dir = 3; joined = true; break; }
            if (!joined) l.push_back({e.to, e.w, 2, e.id, e.mid});
        }
        sort(l.begin(), l.end(), [&](const One& a, const One& b) { return place[a.to] < place[b.to]; });
        varint(graph, l.size()); int last = i;
        for (auto& x : l) {
            arcs++; zig(graph, place[x.to] - last); last = place[x.to];
            // 0 a turn, 1 a shortcut, 2 and 3 a road seen for the first time (3: this point is its end), 4 and 5 a road seen before
            int kind = x.id == TURN ? 0 : x.id == SHORT ? 1 : 2, e = x.id >> 1;
            if (x.id >= 0) { bool atEnd = (x.dir & 1) ? x.id & 1 : !(x.id & 1); kind = (number[e] < 0 ? 2 : 4) + atEnd; }
            varint(graph, (u32)x.w << 5 | kind << 2 | x.dir);
            if (kind == 1) zig(graph, place[x.mid] - i);
            if (kind >= 4) { zig(graph, number[e] - (int)list.size()); second[e] = i; }
            if (kind == 2 || kind == 3) { number[e] = list.size(); list.push_back(e); }
        }
    }
    graphAt.push_back(graph.size()); graphRoad.push_back(list.size());
    // What a road is, in 17 bits: class 4, link, both ways 2, private, ring, name, number, limit, second point, arms at the
    // start 2, at the end 2. Few combinations are common, so a road holds only the place of its own in a list.
    auto what = [&](int e) { Road& o = road[e]; return (o.flags & 511) | (o.name > 0) << 9 | (o.ref > 0) << 10 | (o.limit > 0) << 11 | (second[e] >= 0) << 12 | min<int>(3, arms[o.a].size()) << 13 | min<int>(3, arms[o.b].size()) << 15; };
    map<int, int> often; for (int e : list) often[what(e)]++;
    vector<pair<int, int>> byUse; for (auto& [w, k] : often) byUse.push_back({-k, w}); sort(byUse.begin(), byUse.end());
    vector<u32> kinds; map<int, int> kindAt; for (auto& [k, w] : byUse) { kindAt[w] = kinds.size(); kinds.push_back(w); }
    int lx = 0, ly = 0;
    for (int i = 0; i < (int)list.size(); i++) {
        int e = list[i]; Road& o = road[e]; if (i % BLOCK == 0) { roadsAt.push_back(roads.size()); lx = ly = 0; }
        varint(roads, kindAt[what(e)]);
        if (o.name) varint(roads, o.name); if (o.ref) varint(roads, o.ref); if (o.limit) roads.push_back(o.limit);
        if (second[e] >= 0) { int first = upper_bound(graphRoad.begin(), graphRoad.end(), (u32)i) - graphRoad.begin() - 1; zig(roads, second[e] - first * BLOCK); }
        varint(roads, o.points - 2); int x0 = lx, y0 = ly;
        for (int p = from[e]; p < from[e + 1]; p++) { int x = (geo[2 * p] + 16) >> 5, y = (geo[2 * p + 1] + 16) >> 5; zig(roads, x - x0); zig(roads, y - y0); if (p == from[e]) { lx = x; ly = y; } x0 = x; y0 = y; }
    }
    roadsAt.push_back(roads.size());

    // Squares of about 450 metres, each with the roads that touch it.
    map<u32, vector<int>> cells;
    for (int i = 0; i < (int)list.size(); i++) {
        int e = list[i]; set<u32> s; auto put = [&](double x, double y) { s.insert((u32)((ll)y >> 14) << 16 | (u32)((ll)x >> 14)); };
        for (int p = from[e]; p < from[e + 1]; p++) { double x = geo[2 * p], y = geo[2 * p + 1]; put(x, y); if (p > from[e]) { double a = geo[2 * p - 2], b = geo[2 * p - 1]; int k = max(fabs(x - a), fabs(y - b)) / 4096; for (int z = 1; z <= k; z++) put(a + (x - a) * z / (k + 1), b + (y - b) * z / (k + 1)); } }
        for (u32 c : s) cells[c].push_back(i);
    }
    vector<u32> cellKey, cellAt; for (auto& [c, l] : cells) { if (cellKey.size() % 8 == 0) cellAt.push_back(near.size()); cellKey.push_back(c); varint(near, l.size()); int p = 0; for (int i : l) { varint(near, i - p); p = i; } }
    vector<u32> nameAt; string names; { ifstream t(arg[2]); string s; while (getline(t, s)) { nameAt.push_back(names.size()); names += s; } nameAt.push_back(names.size()); }

    if (getenv("ROADS")) { f = fopen(getenv("ROADS"), "wb"); fwrite(list.data(), sizeof(list[0]), list.size(), f); fclose(f); }
    f = fopen(arg[3], "wb"); vector<int> h(32, 0); memcpy(h.data(), "RAAHWAY1", 8); int at = 128, k = 2; h[k++] = N; h[k++] = list.size(); h[k++] = cellKey.size(); h[k++] = nameAt.size() - 1;
    vector<pair<const void*, size_t>> all = {{graphAt.data(), graphAt.size() * 4}, {graphRoad.data(), graphRoad.size() * 4}, {roadsAt.data(), roadsAt.size() * 4}, {cellKey.data(), cellKey.size() * 4}, {cellAt.data(), cellAt.size() * 4}, {nameAt.data(), nameAt.size() * 4}, {kinds.data(), kinds.size() * 4}, {graph.data(), graph.size()}, {roads.data(), roads.size()}, {near.data(), near.size()}, {names.data(), names.size()}};
    for (auto& [p, s] : all) { h[k++] = at; at += (s + 3) / 4 * 4; fprintf(stderr, "%.1f ", s / 1e6); } h[k++] = at;
    fwrite(h.data(), 4, 32, f); for (auto& [p, s] : all) { fwrite(p, 1, s, f); fwrite("\0\0\0", 1, (4 - s % 4) % 4, f); } fclose(f);
    fprintf(stderr, "MB\n%lld arcs, %zu of %d roads, file %.1f MB\n", arcs, list.size(), m, at / 1e6);
}
