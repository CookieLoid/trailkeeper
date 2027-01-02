"""Makes the calm map style of this app from the original Elevate theme.
Usage: python tools/build_style.py <original Elevate.zip>  (openandromaps.org, Elevate 5.7)

Elevate gives marked routes another colour, width and choice of routes at almost every zoom level, and draws them thickest when you zoom out.
Here a marked route has one colour everywhere. It gets thinner as you zoom out, and small routes make way for long ones.
"""
from transport import SHAPES, stop
import pathlib, re, sys, zipfile
import xml.etree.ElementTree as ET

ROUTE = '176B2C'                                   # the only colour for marked routes, also used in Legend(). Not blue-green, as that reads as a river
LONG, REGION, ALL = 'iwn|nwn', 'iwn|nwn|rwn', 'iwn|nwn|rwn|lwn|own'
# zoom level: (which routes, width on screen, strength). Nothing below 10.
LINES = {10: (LONG, 1.0, 'A0'), 11: (LONG, 1.2, 'B0'), 12: (LONG, 1.6, 'B0'), 13: (REGION, 1.9, 'B0'), 14: (ALL, 2.3, 'A0'), 15: (ALL, 3.0, '80'), 16: (ALL, 4.0, '70'), 17: (ALL, 5.0, '60')}

def block(x, start):
    """The whole <rule> that opens at [start]."""
    depth = 0
    for m in re.finditer(r'<rule\b[^>]*?(/?)>|</rule>', x[start:]):
        depth += -1 if m.group(0) == '</rule>' else 0 if m.group(1) else 1
        if depth == 0: return start + m.end()
    raise ValueError('unclosed rule')
def cut(x, opening, new=''):
    assert x.count(opening) == 1, (opening, x.count(opening)); a = x.index(opening)
    return x[:a] + new + x[block(x, a):]

def routes(old):
    out = ['<rule cat="h_routes" e="any" k="*" v="*">']
    for z, (nets, dp, alpha) in LINES.items():
        last = '' if z == max(LINES) else f' zoom-max="{z}"'
        # The map engine makes lines 1.5 times wider at each level after 12.
        out.append(f'<rule e="way" k="hknetwork" v="{nets}" zoom-min="{z}"{last}><line stroke="#{alpha}{ROUTE}" stroke-width="{dp / 1.5 ** max(0, z - 12):.3f}" stroke-linecap="round" stroke-linejoin="round" /></rule>')
    name = '<pathText priority="{p}" k="ref_hike" dy="0" font-style="bold" font-size="{s}" fill="#FFFFFF" stroke="#' + ROUTE + '" stroke-width="2.5" repeat-start="{a}" repeat-gap="{g}" />'
    for nets, z, last, a in ((LONG, 12, 13, dict(p=30, s=8, a=60, g=400)), (ALL, 14, None, dict(p=25, s=9, a=50, g=400))):
        out.append(f'<rule e="way" k="hknetwork" v="{nets}" zoom-min="{z}"' + (f' zoom-max="{last}"' if last else '') + '>' + name.format(**a) + '</rule>')
    # The numbered junctions of walking networks, only where there is room for them.
    a = old.index('k="hike_node"'); a = old.rindex('<rule', 0, a); node = old[a:block(old, a)]
    near = node.index('zoom-min="15"'); near = node.rindex('<rule', 0, near)
    out.append(re.match(r'<rule[^>]*>', node).group(0) + node[near:block(node, near)].replace('zoom-min="15"', 'zoom-min="14"').replace('#009900', '#' + ROUTE) + '</rule>')
    return '\n'.join(out + ['</rule>'])

def pt(name, data):
    i = name.split('/s_')[-1][:-4]
    if not name.startswith('ele-res/') or i not in SHAPES: return data
    return stop(i, next(c for c in re.findall(r'(?:fill|stroke)="(#\w{6})"', data.decode('utf8')) if c.lower() != '#ffffff')).encode('utf8')

src = pathlib.Path(sys.argv[1]); out = pathlib.Path(__file__).parent.parent / 'app/src/main/assets/style.zip'
with zipfile.ZipFile(src) as z:
    x = z.read('Elevate.xml').decode('utf8'); a = x.index('<rule cat="h_routes"'); x = x[:a] + routes(x[a:block(x, a)]) + x[block(x, a):]
    x = cut(x, '<rule cat="waymarks" e="way" k="*" v="*">')            # a second set of route colours, from the painted signs
    signs = x.index('<rule cat="waymarks" e="node" k="osmc" v="osmc_yes">'); end = block(x, signs)
    x = x[:signs] + cut(x[signs:end], '<rule e="node" k="*" v="*" zoom-max="14" zoom-min="12">').replace('zoom-min="13"', 'zoom-min="15"') + x[end:]
    x = cut(x, '<rule e="way" k="boundary" v="map_inner" zoom-max="13">')  # a frame around each downloaded map, which cuts through the land where two maps meet
    # The ground keeps its colour too. Elevate turns conifer forest blue at level 14. Fields are only in the map data from level 13, so they stay faint.
    x = cut(x, '<rule e="way" k="natural|landuse" v="forest|wood" closed="yes">', '<rule e="way" k="natural|landuse" v="forest|wood" closed="yes" zoom-min="8"><area fill="#A5CBA5" /><line stroke="#A5CBA5" stroke-width="0.2" /></rule>')
    for field in ('E6FFDB', 'F5FFDB'): assert x.count('#BB' + field) == 1; x = x.replace('#BB' + field, '#60' + field)
    # Loud colours make the trails hard to find. Roads, water and forest step back, and are the same as on the overview.
    for old, new in {'FF4D00': 'E9A07C', 'FF7700': 'EDB48C', 'FF9500': 'F0C595', 'F2CC00': 'F1DDA0', 'FFDF33': 'F4E3AE', 'F7DE4B': 'F5E9C4', 'FFEC8B': 'F7EDCF', 'FFFF88': 'FFF6DE', 'B3DDFF': 'C9E2F2', 'A5CBA5': 'C3DBC0'}.items():
        assert old in x, old; x = x.replace(old, new)
    # Every pharmacy, doctor and defibrillator of a city hides the map from further away. Hospitals, emergency phones and rescue points stay.
    a = x.index('<rule cat="emergency" e="any" k="*" v="*" zoom-min="9">'); end = block(x, a); town = x[a:end]
    for v in ('pharmacy', 'doctors', 'clinic', 'defibrillator'): town = re.sub(rf'(v="[^"]*{v}[^"]*" zoom-min=")1[45]"', r'\g<1>16"', town)
    x = x[:a] + town + x[end:]
    # Stops and stations are plain dots in Elevate. The drawings from transport.py need a little more room.
    for tag in set(re.findall(r'<symbol[^>]*/s_pt_[^>]*>', x)): x = x.replace(tag, re.sub(r'symbol-height="(8|12)"', lambda m: f'symbol-height="{14 if m[1] == "8" else 17}"', tag))
    ET.fromstring(x.encode('utf8'))
    note = ('This map style is Elevate 5.7 by Tobias Kuehn (openandromaps.org), changed for Trailkeeper: marked hiking routes and painted signs are drawn differently, and stops and stations have their own pictures.\n'
            'Licence of this changed version: Creative Commons Attribution-NonCommercial-ShareAlike 4.0 only. The commercial licence in read_me_elevate.txt is for the original.\n')
    with zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED, compresslevel=9) as o:
        for i in z.infolist():
            if i.is_dir() or i.filename == 'Elements.xml': continue
            n = zipfile.ZipInfo(i.filename, (2026, 12, 30, 0, 0, 0)); n.compress_type = zipfile.ZIP_DEFLATED
            o.writestr(n, x.encode('utf8') if i.filename == 'Elevate.xml' else pt(i.filename, z.read(i.filename)))
        n = zipfile.ZipInfo('CHANGES.txt', (2026, 12, 30, 0, 0, 0)); o.writestr(n, note)
print(out, out.stat().st_size)
