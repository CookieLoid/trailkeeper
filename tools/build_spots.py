"""Builds app/src/main/assets/spots.bin from Overpass CSV files (tab separated, OpenStreetMap, ODbL).

Usage: python build_spots.py <folder with camps.tsv wild.tsv lean.tsv alpine.tsv named.tsv> <spots.bin>
Queries (nwr, out center):
  camps   [tourism=camp_site|camp_pitch][backcountry=yes] and [camp_type=wildcamp]
  named   [tourism=camp_site|camp_pitch] with a name containing bivakzone, bivouac, paalkamp and similar
  wild    [tourism=wilderness_hut]      lean  [amenity=shelter][shelter_type=lean_to|basic_hut]
  alpine  [tourism=alpine_hut]
Columns: ::type ::id ::lat ::lon tourism shelter_type backcountry camp_type name access fee reservation capacity openfire drinking_water amenity website
"""
import csv, struct, sys
src, out = sys.argv[1:]
BIVOUAC, SHELTER, HUT = 0, 1, 2
seen, places, spots = set(), set(), []
def yes_no(v, bit, yes=('yes',), no=('no',)): return bit if v in yes else bit << 1 if v in no else 0
for name, kind in (('camps', BIVOUAC), ('named', BIVOUAC), ('alpine', HUT), ('wild', SHELTER), ('lean', SHELTER)):
    for r in csv.DictReader(open(f'{src}/{name}.tsv', encoding='utf8'), delimiter='\t', quoting=csv.QUOTE_NONE):
        key = r['@type'], r['@id']
        if key in seen or not r['@lat'] or r['access'] in ('private', 'no'): continue
        if name == 'named' and (r['backcountry'] == 'no' or r['name'].lower().startswith('bivak ')): continue
        seen.add(key)
        lat, lon = round(float(r['@lat']) * 1e5), round(float(r['@lon']) * 1e5)
        place = kind, round(lat / 50), round(lon / 70)  # the same spot mapped twice, within about 50 m
        if place in places: continue
        places.add(place)
        f = yes_no(r['fee'], 1) | yes_no(r['openfire'], 4) | yes_no(r['drinking_water'], 16)
        if r['reservation'] in ('required', 'only', 'members_only'): f |= 64
        if r['access'] in ('permit', 'customers'): f |= 128
        spots.append((lon, lat, kind, f, r['name'].strip()[:80].encode('utf8')))
spots.sort(key=lambda s: s[:3])
n = len(spots); off = [0]
for s in spots: off.append(off[-1] + len(s[4]))
with open(out, 'wb') as o:
    o.write(struct.pack('>4si', b'TKS1', n))
    o.write(struct.pack(f'>{n}i', *(s[0] for s in spots))); o.write(struct.pack(f'>{n}i', *(s[1] for s in spots)))
    o.write(struct.pack(f'>{n + 1}i', *off)); o.write(bytes(s[2] for s in spots)); o.write(bytes(s[3] for s in spots)); o.write(b''.join(s[4] for s in spots))
print(n, 'spots', [sum(s[2] == k for s in spots) for k in (0, 1, 2)])
be = [s for s in spots if 2.5e5 < s[0] < 6.4e5 and 49.5e5 < s[1] < 51.5e5 and s[2] == 0]; print('Belgium box bivouacs', len(be))
