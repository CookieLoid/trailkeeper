"""Makes the calm world overview: app/src/main/assets/overview.bin (lines, lakes, places) and assets/relief/ (soft shading).
Usage: python tools/build_overview.py <folder with the unpacked Natural Earth files>   (needs numpy and Pillow)

Natural Earth (naturalearthdata.com) is in the public domain. Files: ne_10m_admin_0_boundary_lines_land, ne_10m_populated_places_simple,
ne_10m_roads, ne_10m_lakes, ne_10m_rivers_lake_centerlines (version 5) and SR_50M.
"""
import collections, json, math, pathlib, struct, sys
import numpy as np
from PIL import Image
import shp

SRC = pathlib.Path(sys.argv[1]); ASSETS = pathlib.Path(__file__).parent.parent / 'app/src/main/assets'
BORDER, MAIN, ROAD, RIVER, LAKE = range(5)
# detail level: (grid size as a power of two, allowed error in parts of the world's width, how much of min_zoom may show)
LEVELS = [(16, 1 / 6000, 5.0), (19, 1 / 25000, 7.0), (21, 1 / 120000, 99)]

def merc(lon, lat):
    s = math.sin(math.radians(max(-85.05, min(85.05, lat)))); return (lon + 180) / 360, 0.5 - math.log((1 + s) / (1 - s)) / (4 * math.pi)
def load(n): return list(zip(shp.dbf(SRC / n / f'{n}.dbf'), shp.shp(SRC / n / f'{n}.shp')))
def zoom(d):
    try: return float(d.get('min_zoom') or 0)
    except ValueError: return 0.0

def simplify(p, tol):
    """Douglas-Peucker without recursion."""
    keep = [False] * len(p); keep[0] = keep[-1] = True; todo = [(0, len(p) - 1)]
    a = np.array(p)
    while todo:
        i, j = todo.pop()
        if j - i < 2: continue
        d = a[j] - a[i]; n = math.hypot(*d); q = a[i + 1:j] - a[i]
        e = np.abs(q[:, 0] * d[1] - q[:, 1] * d[0]) / n if n > 0 else np.hypot(q[:, 0], q[:, 1])
        k = int(e.argmax())
        if e[k] > tol: k += i + 1; keep[k] = True; todo += [(i, k), (k, j)]
    return [q for q, k in zip(p, keep) if k]

def join(lines):
    """Joins pieces that meet end to end, so there is less to draw."""
    ends = collections.defaultdict(list); key = lambda q: (round(q[0] * 2 ** 21), round(q[1] * 2 ** 21))
    for i, l in enumerate(lines): ends[key(l[0])].append(i); ends[key(l[-1])].append(i)
    used = [False] * len(lines); out = []
    for i, l in enumerate(lines):
        if used[i]: continue
        used[i] = True; l = list(l)
        for _ in range(2):
            while True:
                n = [k for k in ends[key(l[-1])] if not used[k]]
                if len(ends[key(l[-1])]) != 2 or not n: break
                m = lines[n[0]]; used[n[0]] = True; l += m[1:] if key(m[0]) == key(l[-1]) else m[::-1][1:]
            l.reverse()
        out.append(l)
    return out

shapes = collections.defaultdict(list)                    # (kind, min zoom) -> lines
for d, g in load('ne_10m_admin_0_boundary_lines_land'):
    for part in g: shapes[BORDER, 0.0].append([merc(*q) for q in part])
for d, g in load('ne_10m_roads'):
    if d['featurecla'] != 'Road' or zoom(d) > 7.5: continue       # the smallest roads only add clutter
    main = d['expressway'] == '1' or d['type'] in ('Major Highway', 'Beltway')
    for part in g: shapes[MAIN if main else ROAD, max(zoom(d), 6.0 if main else 8.0)].append([merc(*q) for q in part])
for d, g in load('ne_10m_rivers_lake_centerlines'):
    if d['featurecla'] != 'River' or zoom(d) > 8: continue
    for part in g: shapes[RIVER, max(zoom(d), 5.0)].append([merc(*q) for q in part])
lakes = [([merc(*q) for q in part], zoom(d)) for d, g in load('ne_10m_lakes') for part in g]

out = bytearray()
def num(v):
    while v > 127: out.append(v & 127 | 128); v >>= 7
    out.append(v)
def signed(v): num(v * 2 if v >= 0 else -v * 2 - 1)
def text(s): b = s.encode('utf8'); num(len(b)); out.extend(b)
out.append(len(LEVELS))
for bits, tol, top in LEVELS:
    feats = []
    for (kind, z), lines in sorted(shapes.items()):
        if z > top: continue
        for l in join(lines):
            l = simplify(l, tol)
            if len(l) > 1 and max(abs(l[0][0] - q[0]) + abs(l[0][1] - q[1]) for q in l) > tol * 2: feats.append((kind, z, l))
    for l, z in lakes:
        l = simplify(l, tol)
        if z <= top and len(l) > 3 and max(q[0] for q in l) - min(q[0] for q in l) > tol * 4: feats.append((LAKE, z, l))
    out.append(bits); num(len(feats)); pts = 0
    for kind, z, l in feats:
        out.append(kind); out.append(round(z * 10)); num(len(l)); x = y = 0; pts += len(l)
        for qx, qy in l: a, b = round(qx * 2 ** bits), round(qy * 2 ** bits); signed(a - x); signed(b - y); x, y = a, b
    print('level', bits, len(feats), 'shapes', pts, 'points')

places = load('ne_10m_populated_places_simple'); laws = {c['code']: c for c in json.loads((ASSETS / 'laws.json').read_text('utf8'))['countries']}
land = collections.defaultdict(list)
for d, _ in places: land[d['adm0name']].append(d)
names = []
for n, l in land.items():
    code = next((d['iso_a2'] for d in l if d['iso_a2'] in laws), None); big = sorted(l, key=lambda d: -int(d['pop_max'] or 0)); pop = sum(int(d['pop_max'] or 0) for d in l)
    if n == 'Antarctica' or not pop: continue
    at = [laws[code]['lat'], laws[code]['lon']] if code and code in laws else [sorted(float(d['latitude']) for d in l)[len(l) // 2], sorted(float(d['longitude']) for d in l)[len(l) // 2]]
    names.append((pop, n, at))
names.sort(reverse=True); num(len(names))
for pop, n, (lat, lon) in names: text(n); x, y = merc(lon, lat); num(round(x * 2 ** 21)); num(round(y * 2 ** 21))
towns = [d for d, _ in places if d['featurecla'] not in ('Scientific station', 'Meteorological Station', 'Historic place')]
towns.sort(key=lambda d: (d['adm0cap'] != '1', -int(d['pop_max'] or 0))); num(len(towns))
for d in towns:
    text(d['name']); x, y = merc(float(d['longitude']), float(d['latitude'])); num(round(x * 2 ** 21)); num(round(y * 2 ** 21)); out.append(round(zoom(d) * 10)); out.append(1 if d['adm0cap'] == '1' else 0)
(ASSETS / 'overview.bin').write_bytes(out); print('overview.bin', len(out))

Image.MAX_IMAGE_PIXELS = None
a = np.asarray(Image.open(SRC / 'SR_50M/SR_50M.tif').convert('L')).astype(np.float32); flat = float(np.bincount(a.astype(int).ravel()).argmax()); print('flat', flat, a.shape)
# Level ground and sea become white, slopes a soft grey. The map is multiplied with it.
soft = np.clip(255 - (flat - a) * 0.75, 150, 255)
total = 0; (ASSETS / 'relief').mkdir(exist_ok=True)
for f in (ASSETS / 'relief').glob('*.webp'): f.unlink()
for name, side in (('a', 2048), ('b', 8192)):
    v = (np.arange(side) + 0.5) / side; lat = np.degrees(np.arctan(np.sinh(np.pi * (1 - 2 * v)))); row = np.clip((90 - lat) / 180 * a.shape[0] - 0.5, 0, a.shape[0] - 1.001)
    small = np.asarray(Image.fromarray(soft).resize((side, a.shape[0]), Image.BOX if side < 4000 else Image.BILINEAR)); r0 = row.astype(int); k = (row - r0)[:, None]
    img = small[r0] * (1 - k) + small[r0 + 1] * k
    for y in range(side // 512):
        for x in range(side // 512):
            t = img[y * 512:y * 512 + 512, x * 512:x * 512 + 512]
            if t.min() > 249: continue                    # open sea and plains
            p = ASSETS / f'relief/{name}_{x}_{y}.webp'; Image.fromarray(t.round().astype(np.uint8)).convert('RGB').save(p, quality=62, method=6); total += p.stat().st_size
print('relief', len(list((ASSETS / 'relief').glob('*.webp'))), 'pictures', total)
