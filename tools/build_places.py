"""Builds app/src/main/assets/places.bin, the towns, villages, mountains and passes you can search for without signal.

Usage: python build_places.py <folder with allCountries.zip, cities500.zip and alternateNamesV2.zip from download.geonames.org/export/dump> <places.bin>
GeoNames, CC BY 4.0. Small villages are only kept for the countries in NEAR, or the file would be several times as large.
The places lie in the order of a space-filling curve, so each one is close to the one before it and its position takes few bytes.
"""
import math, struct, sys, zipfile
src, out = sys.argv[1:]
NEAR = set('BE NL LU FR DE AT CH LI IT SM ES PT AD MC SI GB IE IM JE GG NO DK IS FO CZ SK HR ME'.split())
TOWN, PEAK, PASS = 0, 1, 2
KIND = dict(MT=PEAK, PK=PEAK, VLC=PEAK, PASS=PASS)
def rows(name):
    z = zipfile.ZipFile(f'{src}/{name}.zip')
    for l in z.open(f'{name}.txt'): yield l.decode('utf8').rstrip('\n').split('\t')
def latin(s): return all(ord(c) < 0x250 or 0x1E00 <= ord(c) < 0x1F00 or c in "’‘ʻʼ–" for c in s)
big = {f[0] for f in rows('cities500')}; places = {}
for f in rows('allCountries'):
    kind = KIND.get(f[7]) if f[6] == 'T' else TOWN if f[6] == 'P' and f[7] not in ('PPLH', 'PPLQ', 'PPLW', 'PPLX', 'PPLCH', 'STLMT') else None
    if kind is None or not latin(f[1]) or not f[1].strip() or len(f[1].encode('utf8')) > 120: continue
    near = f[8] in NEAR; ele = int(f[15]) if f[15] else 0; people = int(f[14] or 0)
    if kind == TOWN and not (f[0] in big or near): continue
    # Elsewhere a mountain has to be high, or known well enough to have names in other languages.
    if kind != TOWN and not (near or (ele >= 1500 if f[8] != 'US' else ele >= 2500) or len(f[3].split(',')) > 3): continue
    places[f[0]] = dict(lat=round(float(f[4]) * 5000), lon=round(float(f[5]) * 5000), kind=kind, cc=f[8] or '--', name=f[1].strip(), size=min(15, int(math.log2(people))- 5 if people >= 64 else 0) if kind == TOWN else max(0, min(ele, 9000)), other=[])
def fold(s):
    import unicodedata
    return ''.join(c for c in unicodedata.normalize('NFD', s.lower()) if c.isalnum())
for f in rows('alternateNamesV2'):
    p = places.get(f[1])
    if p is None or f[2] not in ('nl', 'fr', 'de', 'en') or (len(f) > 7 and (f[6] == '1' or f[7] == '1')) or not latin(f[3]) or not f[3].strip() or len(f[3].encode('utf8')) > 120: continue
    if p['kind'] == TOWN and p['size'] < 4: continue
    k = fold(f[3])
    if k and k != fold(p['name']) and all(k != fold(o) for o in p['other']) and len(p['other']) < 4: p['other'].append(f[3].strip())
def curve(p):
    x, y, d = p['lon'] + 900000, p['lat'] + 450000, 0
    s = 1 << 20
    while s:
        rx, ry = int(bool(x & s)), int(bool(y & s)); d = d * 4 + ((3 * rx) ^ ry)
        if not ry:
            if rx: x, y = (1 << 21) - 1 - x, (1 << 21) - 1 - y
            x, y = y, x
        s >>= 1
    return d
def number(v):
    o = bytearray()
    while v > 127: o.append(v & 127 | 128); v >>= 7
    o.append(v); return o
def signed(v): return number(v * 2 if v >= 0 else -v * 2 - 1)
def text(s): b = s.encode('utf8'); return bytes([len(b)]) + b
all_ = sorted(places.values(), key=curve); countries = sorted({p['cc'] for p in all_}); o = bytearray(b'TKP1' + struct.pack('>ii', len(all_), len(countries)) + ''.join(countries).encode()); la = lo = 0
for p in all_:
    o += bytes([p['kind'] | len(p['other']) << 2, countries.index(p['cc'])]) + signed(p['lat'] - la) + signed(p['lon'] - lo) + number(p['size']) + text(p['name'])
    for n in p['other']: o += text(n)
    la, lo = p['lat'], p['lon']
open(out, 'wb').write(o)
import zlib
print(len(all_), 'places', [sum(p['kind'] == k for p in all_) for k in (0, 1, 2)], sum(len(p['other']) for p in all_), 'other names', len(o) >> 10, 'kB,', len(zlib.compress(bytes(o), 9)) >> 10, 'kB compressed')
for n in ('Dochamps', 'La Roche-en-Ardenne', 'Zermatt', 'Matterhorn', 'Mont Blanc', 'Liège', 'Genk', 'Grimselpass', 'Triglav'): print(n, [(p['kind'], p['cc'], p['size'], p['other']) for p in all_ if p['name'] == n][:3])
