"""Builds app/src/main/assets/landmarks.pack: the most important landmarks of the world, for on top of the online map and for search.

Usage: python build_marks.py <folder with the CSV files> <landmarks.pack>
Overpass CSV files (OpenStreetMap, ODbL), nwr with out center, columns lat|lon|extra:
  water     amenity=drinking_water, and man_made=water_tap|water_well with drinking_water=yes, without private ones
  spring natural=spring   viewpoint tourism=viewpoint   access highway=emergency_access_point   phone emergency=phone
  castle historic=castle  cave natural=cave_entrance    waterfall waterway=waterfall            church_* amenity=place_of_worship, with religion
File: "TKM1", number of squares, for each square of one degree its number (short, row * 360 + column) and place in the file (int), and the end.
A square has for each kind of Mark.kt the count and then the places. Each is two times 14 bits, mixed bit by bit (x first) so neighbours get
numbers close to each other, and only the difference with the one before is kept. That takes less than three bytes for each place.
"""
import collections, glob, pathlib, struct, sys
KINDS = ['access', 'phone', 'water', 'castle', 'viewpoint', 'waterfall', 'cave', 'spring', 'church', 'mosque', 'synagogue', 'worship']
RELIGION = {'christian': 'church', 'muslim': 'mosque', 'jewish': 'synagogue'}
def spread(v): return sum((v >> i & 1) << (2 * i) for i in range(14))
S = [spread(i) for i in range(1 << 14)]
def number(n):
    out = bytearray()
    while n > 127: out.append(n & 127 | 128); n >>= 7
    out.append(n); return out
def main(src, out):
    cells = collections.defaultdict(lambda: [set() for _ in KINDS]); count = collections.Counter(); near = set()
    for f in sorted(glob.glob(src + '/*.csv')):
        base = pathlib.Path(f).stem
        for l in open(f, encoding='utf8'):
            p = l.rstrip('\n').split('|')
            try: lat, lon = float(p[0]), float(p[1])
            except (ValueError, IndexError): continue
            k = RELIGION.get(p[2].strip().lower(), 'worship') if base.startswith('church') else base
            # The same place drawn twice, as a point and as a building.
            key = k, round(lat * 4000), round(lon * 3000)
            if key in near or not -85 < lat < 85: continue
            near.add(key); r, c = int(lat + 90), int(lon + 180) % 360
            cells[r * 360 + c][KINDS.index(k)].add(S[int((lon + 180) % 1 * 16384)] | S[int((lat + 90) % 1 * 16384)] << 1); count[k] += 1
    body, index = bytearray(), []; at = 8 + 6 * len(cells) + 4
    for i in sorted(cells):
        index.append((i, at + len(body)))
        for s in cells[i]:
            body += number(len(s)); last = 0
            for v in sorted(s): body += number(v - last); last = v
    with open(out, 'wb') as o:
        o.write(struct.pack('>4si', b'TKM1', len(index)))
        for i, a in index: o.write(struct.pack('>Hi', i, a))
        o.write(struct.pack('>i', at + len(body))); o.write(body)
    print(sum(count.values()), dict(count), 'squares', len(index), 'bytes', at + len(body))
if __name__ == '__main__': main(*sys.argv[1:])
