"""Builds home/src/main/assets/pakistan.map from the files made by fetch.py. See docs/MAP.md.

Usage: python3 build.py <folder with the .parquet files> <output file>
"""
import collections, json, math, multiprocessing as mp, os, re, struct, sys, time, unicodedata, zlib
import numpy as np, pyarrow as pa, pyarrow.compute as pc, pyarrow.parquet as pq, shapely
from scipy.spatial import cKDTree
from shapely.ops import substring

SRC, OUT = sys.argv[1], sys.argv[2]
WORLD = 1 << 30                       # the whole world is 2^30 units wide (Web Mercator), about 3 cm each in Pakistan
EXTENT = 4096                         # steps across one tile
MOTORWAY, TRUNK, PRIMARY, SECONDARY, TERTIARY, MINOR, STREET, SERVICE, RAIL = range(1, 10)
LINK = 32
WATER, RIVER, CANAL, PARK = 20, 21, 22, 23
CITY, TOWN, VILLAGE, SUBURB, FUEL, HOSPITAL = 10, 11, 12, 13, 14, 15
ROADS = {'motorway': MOTORWAY, 'trunk': TRUNK, 'primary': PRIMARY, 'secondary': SECONDARY, 'tertiary': TERTIARY,
         'unclassified': MINOR, 'residential': STREET, 'living_street': STREET, 'service': SERVICE}
# zoom of the tiles, most detailed road kept, simplification in tile steps
LEVELS = [(6, PRIMARY, 3), (9, TERTIARY, 2), (13, SERVICE, 2)]
t0 = time.time()
def log(*a): print(round(time.time() - t0), 's', *a, flush=True)
def load(n, cols): return pq.read_table(f'{SRC}/{n}.parquet', columns=cols)

def ascii_name(s):
    if not s: return None
    s = s.replace('’', "'").replace('‘', "'").replace('–', '-').replace('—', '-').replace('ı', 'i').replace('ʻ', "'")
    s = unicodedata.normalize('NFKD', s)
    s = ''.join(ch for ch in s if not unicodedata.combining(ch))
    if any(ord(ch) > 126 and ch.isalpha() for ch in s): return None
    s = re.sub(r'\s+', ' ', ''.join(ch for ch in s if 32 <= ord(ch) < 127)).strip(' -,.')
    return s if sum(ch.isalpha() for ch in s) >= 2 and len(s) <= 60 else None

def english(n):
    """English only: the English name, or the main name if it is in Latin letters."""
    if not n: return None
    return ascii_name(dict(n['common'] or []).get('en')) or ascii_name(n['primary'])

def merc(c):
    s = np.sin(np.radians(c[:, 1]))
    return np.column_stack([(c[:, 0] + 180) / 360 * WORLD, (0.5 - np.log((1 + s) / (1 - s)) / (4 * math.pi)) * WORLD])
def geoms(col): return shapely.transform(shapely.from_wkb(col.to_numpy(zero_copy_only=False)), merc)

def varint(out, v):
    while v > 127: out.append(v & 127 | 128); v >>= 7
    out.append(v)
def zig(out, v): varint(out, v << 1 if v >= 0 else (-v << 1) - 1)

def encode(features, x0, y0, step):
    """features: (kind, name, ref, geometry, limit) with plain points, lines or polygons, in world units."""
    texts, body = {}, bytearray()
    def text(s): return 0 if not s else texts.setdefault(s, len(texts) + 1)
    def line(out, c, least):
        q = np.rint((c - (x0, y0)) / step).astype(int)
        if len(q) > 1: q = q[np.r_[True, np.any(np.diff(q, axis=0) != 0, axis=1)]]
        if len(q) < least: return False
        varint(out, len(q)); px = py = 0
        for x, y in q.tolist(): zig(out, x - px); zig(out, y - py); px, py = x, y
        return True
    n = 0
    for kind, name, ref, g, limit in features:
        one = bytearray([kind]); varint(one, text(name)); varint(one, text(ref))
        if MOTORWAY <= kind & 31 <= SERVICE: one.append(limit)
        if g.geom_type == 'Polygon':
            rings = []
            for r in [g.exterior, *g.interiors]:
                o = bytearray()
                if line(o, shapely.get_coordinates(r), 4): rings.append(o)
                elif r is g.exterior: break
            if not rings: continue
            varint(one, len(rings)); [one.extend(o) for o in rings]
        elif not line(one, shapely.get_coordinates(g), 1 if g.geom_type == 'Point' else 2): continue
        body += one; n += 1
    if not n: return None
    head = bytearray(); varint(head, len(texts))
    for s in texts: b = s.encode(); varint(head, len(b)); head += b
    varint(head, n)
    z = zlib.compressobj(9, zlib.DEFLATED, -15)
    return z.compress(bytes(head + body)) + z.flush()

def parts(g, want):
    for p in shapely.get_parts(g):
        if p.geom_type == want and not p.is_empty: yield p
        elif p.geom_type.startswith('Multi') or p.geom_type == 'GeometryCollection': yield from parts(p, want)

def make_tile(job):
    level, tx, ty, ids = job
    z, _, simple = LEVELS[level]
    size = WORLD >> z; step = size / EXTENT; x0, y0 = tx * size, ty * size; pad = size * 0.01
    box = (x0 - pad, y0 - pad, x0 + size + pad, y0 + size + pad)
    groups, feats = collections.defaultdict(list), []
    ids = np.array(ids)
    for i, g in zip(ids.tolist(), shapely.clip_by_rect(G[ids], *box)):
        if g.is_empty: continue
        k = K[i]
        if k & 31 in (WATER, PARK):
            g = shapely.make_valid(shapely.simplify(g, step * simple))
            feats += [(k, None, None, p, 0) for p in parts(g, 'Polygon') if p.area > (step * 12) ** 2]
        elif CITY <= k <= HOSPITAL: feats.append((k, N[i], R[i], g, 0))
        else: groups[k, N[i], R[i], L[i] if level == 2 else 0].extend(parts(g, 'LineString'))
    for (k, n, r, l), ls in groups.items():
        if not ls: continue
        m = shapely.line_merge(shapely.multilinestrings(ls)) if len(ls) > 1 else ls[0]
        m = shapely.simplify(m, step * simple)
        small = step * (10 if level < 2 else 0)
        feats += [(k, n, r, p, l) for p in parts(m, 'LineString') if p.length > small]
    # Water and parks first, then small roads before large ones, so that they are drawn in this order.
    feats.sort(key=lambda f: (0 if f[0] in (PARK,) else 1 if f[0] in (WATER, RIVER, CANAL) else 20 - (f[0] & 31), f[1] or '', f[2] or ''))
    return level, ty << z | tx, encode(feats, x0, y0, step)

# ------------------------------------------------------------------------------------------------ read the sources
land = [shapely.from_wkb(r['geometry']) for r in load('division_area', ['geometry', 'country', 'subtype', 'class']).to_pylist()
        if (r['country'], r['subtype'], r['class']) == ('PK', 'country', 'land')][0]
land = shapely.simplify(land, 0.0005); near = shapely.buffer(shapely.simplify(land, 0.02), 0.3)
shapely.prepare(land); shapely.prepare(near)
def middle(t): b = t['bbox'].combine_chunks(); f = lambda k: pc.struct_field(b, k).to_numpy(); return (f('xmin') + f('xmax')) / 2, (f('ymin') + f('ymax')) / 2
def inside(t): return t.filter(pa.array(shapely.contains_xy(land, *middle(t))))

G, K, N, R, L, TOP = [], [], [], [], [], []   # geometry, kind, name, road number, speed limit, the first level that shows it
def add(g, k, n=None, r=None, top=2, limit=0): G.append(g); K.append(k); N.append(n); R.append(r); L.append(limit); TOP.append(top)

def limits(rules):
    """The speed limit along a road, as (from, to, km/h) with 0 where it is not known. Only what the data says for every
    car in both directions. Odd values, such as 2, 56 or 200, are slips or other units and count as not known."""
    if not rules: return [(0, 1, 0)]
    spans = [(*(r['between'] or (0, 1)), r) for r in rules]
    cuts = sorted({0, 1, *(x for a, b, _ in spans for x in (a, b) if 0 < x < 1)}); out = []
    for a, b in zip(cuts, cuts[1:]):
        m = (a + b) / 2; here = set()
        for x, y, r in spans:
            when, top = r['when'] or {}, r['max_speed']
            if not x <= m <= y or not top or any(when.get(k) for k in ('vehicle', 'using', 'mode', 'recognized')): continue
            good = top['unit'] == 'km/h' and 20 <= top['value'] <= 120 and top['value'] % 5 == 0 and not when.get('heading') and not when.get('during')
            here.add(top['value'] if good else 0)
        v = here.pop() if len(here) == 1 else 0
        if out and out[-1][2] == v: out[-1] = (out[-1][0], b, v)
        else: out.append((a, b, v))
    return out

f = pq.ParquetFile(f'{SRC}/segment.parquet'); got = []
for b in f.iter_batches(500000, columns=['geometry', 'bbox', 'subtype', 'class', 'subclass', 'names', 'routes', 'speed_limits']): got.append(inside(pa.Table.from_batches([b])))
roads = pa.concat_tables(got).drop_columns(['bbox'])
REF = re.compile(r'^([MNESH])[- ]?(\d{1,3})$')
for g, st, cl, sub, nm, rt, sl in zip(geoms(roads['geometry']), *(roads[c].to_pylist() for c in ('subtype', 'class', 'subclass', 'names', 'routes', 'speed_limits'))):
    if st == 'rail':
        if cl in ('standard_gauge', 'unknown', 'narrow_gauge'): add(g, RAIL, None, None, 1)
        continue
    k = ROADS.get(cl)
    if not k or (k == SERVICE and sub in ('parking_aisle', 'driveway')): continue
    refs = [f'{m[1]}-{m[2]}' for r in rt or [] if (m := REF.match((r['ref'] or '').strip()))]
    link = LINK if sub == 'link' else 0
    along = limits(sl)
    for a, b, limit in along:
        add(g if len(along) == 1 else substring(g, a, b, normalized=True), k | link, english(nm), refs[0] if refs and not link else None,
            0 if k <= PRIMARY and not link else 1 if k <= TERTIARY and not link else 2, limit)
log('roads', len(G), 'pieces, with a limit', sum(1 for l in L if l))

def nearby(t): return t.filter(pa.array(shapely.intersects_xy(near, *middle(t))))
w = nearby(load('water', ['geometry', 'bbox', 'subtype', 'class']).filter(pc.field('subtype') != 'ocean'))
for g in geoms(load('ocean', ['geometry'])['geometry']): add(g, WATER, top=0)
for g, st, cl in zip(geoms(w['geometry']), w['subtype'].to_pylist(), w['class'].to_pylist()):
    if g.geom_type.endswith('Polygon'):
        a = g.area / 1e9 * 1.0        # one unit is about 3.2 cm, so 1e9 square units are about 1 square km
        if cl in ('swimming_pool', 'fountain', 'wastewater') or a < 0.003: continue
        add(g, WATER, top=0 if a > 15 else 1 if a > 0.5 else 2)
    elif st == 'river': add(g, RIVER, top=0)
    elif st == 'canal': add(g, CANAL, top=2 if g.length < 3e5 else 1)
lu = nearby(load('land_use', ['geometry', 'bbox', 'class', 'names']))
lu = lu.filter(pa.array(shapely.contains_xy(land, *middle(lu))))
for g, cl in zip(geoms(lu['geometry']), lu['class'].to_pylist()):
    if cl in ('park', 'golf_course', 'zoo', 'nature_reserve', 'national_park', 'garden') and g.geom_type.endswith('Polygon') and 3e6 < g.area < 1e11: add(g, PARK)
log('water and parks', len(G))

# ------------------------------------------------------------------------------------------------ places to search
S = []                                # x, y, kind, rank (0 best), name, class
div = load('division', ['geometry', 'country', 'subtype', 'class', 'names', 'population']).filter(pc.field('country') == 'PK')
xy = shapely.get_coordinates(geoms(div['geometry']))
NOT_A_TOWN = re.compile(r'\b(tehsil|taluka|district|division|sub-?division|union council|province)\b', re.I)
seen = collections.defaultdict(list)
def fresh(name, x, y, metres):
    """False when the same name is already there within this distance."""
    key = name.lower()
    if any(math.hypot(x - a, y - b) < metres * 31 for a, b in seen[key]): return False
    seen[key].append((x, y)); return True
rows = [(c, s, english(n), p or 0, *q) for c, s, n, p, q in zip(div['class'].to_pylist(), div['subtype'].to_pylist(), div['names'].to_pylist(), div['population'].to_pylist(), xy.tolist())]
order = {'city': 0, 'town': 1, 'village': 3, 'hamlet': 4}
for cl, st, n, p, x, y in sorted(rows, key=lambda r: (order.get(r[0], 2), -r[3])):
    if not n or NOT_A_TOWN.search(n) or st in ('country', 'region', 'county') or (st == 'locality' and not cl) or not fresh(n, x, y, 3000): continue
    k = {'city': CITY, 'town': TOWN, 'village': VILLAGE, 'hamlet': VILLAGE}.get(cl, SUBURB)
    rank = 0 if p > 900000 else 1 if k == CITY else 2 if k == TOWN else 4 if k == SUBURB else 5
    S.append((x, y, k, rank, n))
    # The second text of a town is its size, 0 to 9, so that the map can name the largest first.
    size = str(max(0, min(9, int(math.log2(p / 20000)) if p > 20000 else 0))) if k in (CITY, TOWN) else None
    if n == 'Islamabad' and k == CITY: size = '9'      # the capital is named before its larger neighbour
    add(shapely.Point(x, y), k, n, size, top=0 if rank == 0 or p > 400000 else 1 if k in (CITY, TOWN) else 2)
log('settlements', len(S))

# our own groups: 14 fuel, 15 hospital, 16 food, 17 hotel, 18 bank, 19 shop, 20 mosque, 21 education, 22 travel, 23 park or sight, 24 office, 25 other, 26 road
GROUP = {}
for k, words in {14: 'gas_station fueling_station', 15: 'hospital pharmacy_and_drug_store outpatient_care_facility surgery health_care primary_care_or_general_clinic',
    16: 'restaurant fast_food_restaurant casual_eatery cafe coffee_shop food_and_drink bar smoothie_juice_bar non_alcoholic_beverage_venue food_truck_stand', 17: 'hotel lodging resort bed_and_breakfast private_lodging',
    18: 'bank_or_credit_union atm', 19: 'shopping_mall shopping fashion_and_apparel_store electronics_store food_and_beverage_store department_store convenience_store warehouse_club_store hardware_home_and_garden_store books_music_and_video_store sporting_goods_store specialty_store',
    20: 'muslim_place_of_worship', 21: 'place_of_learning college_university education high_school elementary_school middle_school library campus_building specialty_school preschool',
    22: 'airport train_station public_transit_facility_or_service air_transport_facility_or_service bridge', 23: 'park historic_site museum mountain lake river national_park monument amusement_park stadium_arena beach movie_theater art_gallery public_plaza playground event_venue geographic_entities gym',
    24: 'government_office police_station courthouse embassy community_and_government military_site christian_place_of_worship hindu_place_of_worship place_of_worship automotive_service vehicle_service auto_dealer vehicle_parts_store'}.items():
    for c in words.split(): GROUP[c] = k
pl = load('place', ['geometry', 'bbox', 'names', 'basic_category', 'confidence', 'operating_status', 'sources'])
pl = inside(pl.filter(pc.field('confidence') > 0.5))
made_by = collections.Counter()
xy = shapely.get_coordinates(geoms(pl['geometry']))
todo = sorted(zip(pl['confidence'].to_pylist(), pl['names'].to_pylist(), pl['basic_category'].to_pylist(), pl['operating_status'].to_pylist(), pl['sources'].to_pylist(), xy.tolist()), key=lambda r: -r[0])
for cf, nm, cat, op, src, (x, y) in todo:
    k = GROUP.get(cat, 25); n = english(nm)
    if not n or op == 'permanently_closed' or (k == 25 and cf < 0.77) or not fresh(n, x, y, 250): continue
    made_by[src[0]['dataset']] += 1
    airport = cat == 'airport' and re.search(r'\bairport$', n, re.I)
    S.append((x, y, k, 1 if airport else (3 if k in (22, 15) and cf > 0.9 else 6) + (0 if cf > 0.9 else 1 if cf > 0.77 else 2), n))
    if k == 14 or (k == 15 and cat == 'hospital' and cf > 0.8): add(shapely.Point(x, y), FUEL if k == 14 else HOSPITAL, n)
# Some airports and stations are listed in the wrong city. A name that begins with another city is not trusted.
big = {s[4].lower(): s for s in S if s[2] == CITY}
def misplaced(s):
    c = big.get(s[4].split(' ')[0].lower())
    return s[2] == 22 and c and math.hypot(s[0] - c[0], s[1] - c[1]) > 60000 * 31
S = [s for s in S if not misplaced(s)]
log('places', len(S), dict(made_by))

# Named main roads: one entry for each road in each town, at the middle of its longest part.
towns = [s for s in S if s[2] in (CITY, TOWN)]; suburbs = [s for s in S if s[2] == SUBURB]
cityT, townT, subT = (cKDTree([(s[0], s[1]) for s in l]) for l in ([s for s in towns if s[2] == CITY], towns, suburbs))
cities = [s for s in towns if s[2] == CITY]
def town(x, y):
    dc, i = cityT.query((x, y)); dt, j = townT.query((x, y))
    return cities[i][4] if dc < 20000 * 31 or dc < dt * 1.3 else towns[j][4]
best = {}
for g, k, n, r in zip(G, K, N, R):
    if not n or not 1 <= k <= TERTIARY: continue
    c = shapely.get_coordinates(g); m = c[len(c) // 2]; l = g.length
    key = n, town(*m)
    if key not in best or l > best[key][0]: best[key] = l, m, k
for (n, t), (l, m, k) in best.items(): S.append((m[0], m[1], 26, 5 if k <= PRIMARY else 6, n))
log('with roads', len(S))

S.sort(key=lambda s: (s[3], s[4]))
where, ctx = {}, []
for x, y, k, r, n in S:
    t = town(x, y); d, i = subT.query((x, y)); s = suburbs[i][4]
    if k == CITY: w_ = ''
    elif k in (TOWN, VILLAGE): w_ = (f'near {t}' if t != n else '')
    else: w_ = t if d > 1800 * 31 or s == n or s == t or k in (SUBURB, 26) else f'{s}, {t}'
    ctx.append(where.setdefault(w_, len(where)))
log('contexts', len(where))

# ------------------------------------------------------------------------------------------------ tiles
G = np.array(G, dtype=object); B = shapely.bounds(G); TOP = np.array(TOP)
jobs = []
for lv, (z, least, _) in enumerate(LEVELS):
    size = WORLD >> z; pad = size * 0.01; tiles = collections.defaultdict(list)
    ids = np.nonzero(TOP <= lv)[0]
    lo, hi = ((B[ids][:, :2] - pad) // size).astype(int), ((B[ids][:, 2:] + pad) // size).astype(int)
    for i, (ax, ay), (bx, by) in zip(ids.tolist(), lo.tolist(), hi.tolist()):
        # Very large shapes, such as the sea, touch thousands of tiles; only those near Pakistan are kept.
        west, east, north, south = (48, 90, 0.36, 0.46) if lv == 0 else (60, 78, 0.38, 0.44)
        for tx in range(max(ax, int((west / 360 + 0.5) * (1 << z))), min(bx, int((east / 360 + 0.5) * (1 << z))) + 1):
            for ty in range(max(ay, int(north * (1 << z))), min(by, int(south * (1 << z))) + 1): tiles[tx, ty].append(i)
    jobs += [(lv, tx, ty, ids_) for (tx, ty), ids_ in tiles.items()]
log('tiles to make', len(jobs))
with mp.Pool(4) as pool: made = [r for r in pool.imap_unordered(make_tile, jobs, chunksize=32) if r[2]]
log('tiles made', len(made))

blob = bytearray(struct.pack('<8sI', b'RAAHMAP2', len(LEVELS)) + bytes(4 * 3 * len(LEVELS) + 8 + 12))
pos = 12
for lv, (z, _, _) in enumerate(LEVELS):
    rows = sorted((k, d) for l, k, d in made if l == lv); idx = []
    for k, d in rows: idx.append((k, len(blob), len(d))); blob += d
    blob += bytes(-len(blob) % 4)
    struct.pack_into('<III', blob, pos, z, len(rows), len(blob)); pos += 12
    blob += np.array(idx, '<u4').tobytes()
    log('level', z, len(rows), 'tiles', round(sum(len(d) for _, d in rows) / 1e6, 1), 'MB, largest', max(len(d) for _, d in rows))
def block(data):
    global blob, pos
    blob += bytes(-len(blob) % 4); struct.pack_into('<I', blob, pos, len(blob)); pos += 4; blob += data
def strings(l):
    b_ = [s.encode() for s in l]; return np.r_[0, np.cumsum([len(x) for x in b_])].astype('<u4').tobytes() + b''.join(b_)
struct.pack_into('<II', blob, pos, len(S), len(where)); pos += 8
a = np.array([(s[0], s[1]) for s in S]).astype('<i4')
block(a[:, 0].tobytes() + a[:, 1].tobytes() + np.array([s[2] for s in S], 'u1').tobytes() + np.array([s[3] for s in S], 'u1').tobytes())
block(np.array(ctx, '<u2').tobytes() + bytes(len(ctx) % 2 * 2) + strings(list(where)))
block(strings([s[4] for s in S]))
open(OUT, 'wb').write(blob)
log('file', round(len(blob) / 1e6, 1), 'MB')
