"""Builds app/src/main/assets/tall.bin: masts, towers and chimneys with their height, from Overpass CSV files (OpenStreetMap, ODbL).

Usage: python build_tall.py <folder with masts.csv towers.csv cooling.csv chimneys.csv> <tall.bin>
Queries (nwr, out center):
  masts     [man_made=mast|communications_tower][height]      towers   [man_made=tower|water_tower|lighthouse][height]
  cooling   [man_made=tower][tower:type=cooling|bell_tower]   chimneys [man_made=chimney]
Columns, without a header line: ::type ::id ::lat ::lon man_made tower:type height communication:mobile_phone building name
File: "TKT1", count, then sorted by longitude: lon, lat (1e-5 degrees, int), height (metres, short, 0 = not known), kind (byte).
"""
import collections, csv, re, struct, sys
MAST, TOWER, LOOKOUT, WATER, LIGHT, COOLING, CHIMNEY = range(7)
COLUMNS = 'type id lat lon man_made tower:type height mobile building name'.split()
def metres(t):
    """OpenStreetMap heights are metres, unless they say feet."""
    t = t.strip().lower().replace(',', '.'); m = re.fullmatch(r"[~>]?\s*(\d+(?:\.\d+)?)\s*(m|metres?|meters?|ft|feet|')?", t)
    if not m: return 0
    v = float(m[1]) * (0.3048 if m[2] in ('ft', 'feet', "'") else 1); return round(v)
# The tallest that exist, with some room. Anything above is a typing error, such as feet without the word.
MOST = {MAST: 660, TOWER: 560, LOOKOUT: 640, WATER: 120, LIGHT: 140, COOLING: 225, CHIMNEY: 425}
def kind(r):
    k, t = r['man_made'], r['tower:type']
    if k == 'chimney': return CHIMNEY
    if k == 'water_tower': return WATER
    if k == 'lighthouse': return LIGHT
    if t == 'cooling': return COOLING
    if t in ('observation', 'watchtower'): return LOOKOUT
    if k in ('mast', 'communications_tower') and t not in ('lighting', 'floodlight', 'flag'): return MAST
    if t in ('communication', 'radio', 'radar', 'monitoring'): return MAST
    if t in ('lighting', 'floodlight', 'flag', 'power', 'hose', 'climbing', 'diving', 'siren') or k == 'mast': return None
    return TOWER
def main(src, out):
    seen, place, rows = set(), set(), []
    for f in ('masts', 'towers', 'cooling', 'chimneys'):
        for r in csv.DictReader(open(f'{src}/{f}.csv', encoding='utf8'), COLUMNS, delimiter='\t', quoting=csv.QUOTE_NONE):
            key = r['type'], r['id']
            if key in seen or not r['lat']: continue
            seen.add(key); k = kind(r); h = metres(r['height'] or '')
            if k is not None and h > MOST[k]: h = 0
            # Without a height only chimneys and cooling towers are worth a symbol. Low things are no landmark.
            if k is None or (h and h < 10) or (not h and k not in (COOLING, CHIMNEY)): continue
            lat, lon = round(float(r['lat']) * 1e5), round(float(r['lon']) * 1e5); p = k, round(lat / 15), round(lon / 20)
            if p in place: continue
            place.add(p); rows.append((lon, lat, h, k))
    rows.sort(); n = len(rows)
    with open(out, 'wb') as o:
        o.write(struct.pack('>4si', b'TKT1', n)); o.write(struct.pack(f'>{n}i', *(r[0] for r in rows))); o.write(struct.pack(f'>{n}i', *(r[1] for r in rows)))
        o.write(struct.pack(f'>{n}h', *(r[2] for r in rows))); o.write(bytes(r[3] for r in rows))
    print(n, 'kinds', collections.Counter(r[3] for r in rows), 'no height', sum(not r[2] for r in rows)); print('tallest', sorted(rows, key=lambda r: -r[2])[:8])
    be = [r for r in rows if 2.5e5 < r[0] < 6.4e5 and 49.5e5 < r[1] < 51.5e5]; print('Belgium box', len(be), collections.Counter(r[3] for r in be))
if __name__ == '__main__': main(*sys.argv[1:])
