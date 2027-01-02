"""Adds the landmark map style to app/src/main/assets/style.zip: Landmarks.xml and the symbols in lm-res/.
Usage: python tools/build_landmarks.py <original Elevate.zip>   (run after build_style.py)

The rules are our own. The look follows classic military and survey maps: ink for everything you can recognise in the field, strong relief,
and the same colours at every zoom level. Closer in there is more, but nothing changes colour.
Most symbols are Elevate drawings in one ink colour, so the style as a whole is CC BY-NC-SA 4.0.
"""
from transport import SHAPES, stop
import pathlib, re, sys, zipfile
import xml.etree.ElementTree as ET

INK, LAND, WATER, BANK, LEAF, NEEDLE = '#161616', '#F3F2EF', '#9DBAD6', '#5F87B0', '#C6D3A3', '#A9C8BE'
MOTOR, MAIN, SIDE, EDGE = '#E5394B', '#A3203B', '#8A1C35', '#3B0A16'
POWER, PIPE, NATURE, HEIGHT, MARKED = '#E0501E', '#93399B', '#7B4FB0', '#B4763A', '#1E8F3E'
LAST = 20

out = []
def attrs(a): return ''.join(f' {k.replace("_", "-")}="{v}"' for k, v in a.items() if v is not None)
def rule(k='*', v='*', lo=None, hi=None, *inside, e='any', closed=None, cat=None):
    return f'<rule{attrs(dict(cat=cat, e=e, k=k, v=v, closed=closed, zoom_min=lo, zoom_max=hi))}>' + ''.join(inside) + '</rule>'
def way(k, v, lo=None, hi=None, *inside, **a): return rule(k, v, lo, hi, *inside, e='way', **a)
def line(c, w, dash=None, **a): return f'<line{attrs(dict(stroke=c, stroke_width=f"{w:.3f}", stroke_dasharray=dash, stroke_linecap=a.pop("cap", "butt"), stroke_linejoin="round", **a))} />'
def area(fill=None, **a): return f'<area{attrs(dict(fill=fill, **a))} />'
def at(z, dp): return dp / 1.5 ** max(0, z - 12)              # the engine widens lines by half at each level after 12
def steps(widths, draw):
    """One rule for each zoom level, so a width is exactly what we ask for."""
    z = sorted(widths); return ''.join(rule('*', '*', a, (b - 1) if b else None, draw(a, widths[a])) for a, b in zip(z, z[1:] + [None]))
def lines(c, widths, extra=0.0, dash=None, **a): return steps(widths, lambda z, w: line(c, at(z, w + extra), dash, **a))
def halo(fill, k='name', size=10, style='bold', **a): return f'<caption{attrs(dict(k=k, font_style=style, font_size=size, fill=fill, stroke=a.pop("edge", "#E8FFFFFF"), stroke_width=a.pop("rim", 2.5), **a))} />'
def along(fill, k='name', size=9, style='bold', **a): return f'<pathText{attrs(dict(k=k, font_style=style, font_size=size, fill=fill, stroke=a.pop("edge", "#E8FFFFFF"), stroke_width=a.pop("rim", 2.5), repeat_gap=a.pop("gap", 300), repeat_start=a.pop("start", 60), **a))} />'
def icon(i, h=18, **a): return f'<symbol{attrs(dict(id="lm_" + i, src=f"file:lm-res/s_{i}.svg", symbol_height=h, **a))} />'
def marker(i, lo, named=None, h=19, pr=None, colour=INK, hi=None):
    return rule('*', '*', lo, hi, icon(i, h, priority=pr), rule('*', '*', named or max(lo, 15), None, halo(colour, symbol_id='lm_' + i, position='right', priority=pr and pr - 1)))

# ---------------------------------------------------------------- ground
WOOD = 'forest|wood'
out += [
 way('natural', 'sea', None, None, area(WATER)),
 way('natural', 'nosea', None, None, area(LAND), line(LAND, 1)),
 way('landuse', 'residential|village_green|retail|commercial', 9, None, area('#E4DEDA'), closed='yes'),
 way('landuse', 'industrial|railway|construction|brownfield', 10, None, area('#E1DCE6'), closed='yes'),
 way('landuse|natural', 'meadow|grass|grassland|farmland|farmyard|greenfield|recreation_ground', 10, None, area('#F1F2E6'), closed='yes'),
 way('landuse', 'orchard|vineyard|plant_nursery|allotments', 11, None, area('#DCE4C6'), rule('*', '*', 15, None, area(src='file:ele-res/p_orchard.svg', symbol_height=32)), closed='yes'),
 way('natural', 'scrub|heath|fell', 10, None, area('#D9DFC2'), closed='yes'),
 way('natural', 'sand|beach', 11, None, area('#EFE6C8'), closed='yes'),
 way('natural', 'rock|scree|shingle', 11, None, area('#DEDBD6'), rule('*', '*', 13, None, area(src='file:ele-res/p_scree.svg', symbol_height=32)), closed='yes'),
 way('leisure', 'park|garden|golf_course|common', 12, None, area('#DDE8C8'), closed='yes'),
 way('landuse|natural', WOOD, 8, None, rule('leaf_type|wood', 'needleleaved|coniferous', None, None, area(NEEDLE), line(NEEDLE, 0.2)), rule('leaf_type|wood', '~|broadleaved|deciduous|mixed|leafless', None, None, area(LEAF), line(LEAF, 0.2)), closed='yes'),
 way('natural', 'glacier', 8, None, area('#EAF4FB'), line('#7FA9CC', 0.5, '4,3'), closed='yes'),
 way('natural', 'wetland', 11, None, area(src='file:ele-res/p_marsh.svg', symbol_height=32), closed='yes'),
 way('landuse|amenity', 'cemetery|grave_yard', 13, None, area('#E6E9DC'), rule('*', '*', 15, None, area(src='file:ele-res/p_cemetery.svg', symbol_height=32)), line(INK, 0.15), closed='yes'),
 way('landuse', 'quarry|landfill', 11, None, area('#DAD2C8'), line('#6B5A45', 0.35, '5,3'), closed='yes'),
 way('aeroway', 'aerodrome', 11, None, area('#E4E4E4'), closed='yes'),
 way('landuse', 'military', 9, None, area('#22B0237A'), line('#B0237A', 0.6, '8,4'), closed='yes'),
 '<hillshading zoom-min="9" zoom-max="18" magnitude="135" />',
]
# ---------------------------------------------------------------- heights
out += [
 rule('contour_ext', '*', None, None,
  way('contour_ext', 'elevation_major', 11, None, lines(HEIGHT, {11: .5, 12: .8, 13: 1.0, 14: 1.3, 16: 1.5})),
  way('contour_ext', 'elevation_medium', 13, None, lines('#CCB4763A', {13: .5, 14: .8, 15: .9, 16: 1.0})),
  way('contour_ext', 'elevation_minor', 15, None, lines('#99B4763A', {15: .6, 16: .7})),
  way('contour_ext', 'elevation_major', 13, None, along(HEIGHT, 'ele', 8, rim=2, gap=500, start=120)),
  way('contour_ext', 'elevation_medium', 15, None, along(HEIGHT, 'ele', 8, rim=2, gap=600, start=200))),
 way('natural', 'cliff|earth_bank', 13, None, f'<lineSymbol src="file:lm-res/s_cliff.svg" align-center="false" repeat="true" repeat-start="0" repeat-gap="7" symbol-height="5" />'),
 way('man_made', 'embankment|dyke', 14, None, lines('#8C7A5E', {14: 1.0, 16: 1.6}, dash='2,2')),
 way('natural', 'ridge|arete', 13, None, lines('#8C7A5E', {13: 1.0, 15: 1.6}, dash='6,3,1,3')),
]
# ---------------------------------------------------------------- water
out += [
 way('waterway', 'stream|ditch|drain', 12, None, rule('intermittent', '~', None, None, lines('#3F78B5', {12: .7, 13: 1.0, 14: 1.3, 15: 1.7, 16: 2.2})), rule('intermittent', 'wwi_yes', None, None, lines('#3F78B5', {13: .8, 14: 1.1, 15: 1.4, 16: 1.8}, dash='6,3')), closed='no'),
 way('waterway', 'river|canal', 8, None, lines(BANK, {8: 1.0, 10: 1.5, 11: 2.0, 12: 2.6, 13: 3.4, 14: 4.4, 15: 5.6, 16: 7.5}), lines(WATER, {12: 1.6, 13: 2.2, 14: 3.0, 15: 4.0, 16: 5.5}), closed='no'),
 way('natural|waterway|landuse', 'water|riverbank|dock|basin|reservoir', 8, None, area(WATER), lines(BANK, {10: .5, 13: .9, 15: 1.2}), closed='yes'),
 way('leisure', 'swimming_pool', 16, None, area(WATER), line(BANK, .1), closed='yes'),
 way('waterway', 'river|stream', 14, None, '<lineSymbol src="file:lm-res/s_flow.svg" align-center="true" repeat="true" rotate="true" repeat-start="40" repeat-gap="170" symbol-height="7" />', closed='no'),
 way('waterway', 'dam|weir|lock_gate', 13, None, lines(INK, {13: 1.6, 15: 2.4, 17: 3.5})),
 way('man_made', 'pier|breakwater|groyne', 13, None, lines('#6E6E6E', {13: 1.2, 15: 2.2})),
]
# ---------------------------------------------------------------- borders and protected land
out += [
 way('boundary|leisure', 'national_park|protected_area|nature_reserve', 10, None, lines('#40' + NATURE[1:], {10: 1.6, 13: 3.0, 15: 4.5}), lines(NATURE, {10: .5, 13: .8, 15: 1.1}, dash='7,4')),
 way('admin_level', '4', 7, None, lines('#338C7FC0', {7: 2.0, 11: 4.0, 14: 6.0}), lines('#453C7A', {7: .7, 11: 1.1, 14: 1.6}, dash='9,3,2,3')),
 way('admin_level', '2', 4, None, lines('#558C7FC0', {4: 2.4, 9: 4.5, 12: 7.0, 14: 9.0}), lines('#2A2456', {4: 1.0, 9: 1.7, 12: 2.4, 14: 3.0}, dash='12,4,2,4')),
]
# ---------------------------------------------------------------- buildings
out += [
 way('building', '*', 14, None, area('#5A5A5A'), rule('building', 'farm_auxiliary|greenhouse|roof', None, None, area('#8B8B8B')), rule('building', 'church|hospital|train_station|government|university|museum|hotel|sports', None, None, area('#2B2B2B')), closed='yes', cat='lm-buildings'),
 way('man_made', 'reservoir_covered|water_works|wastewater_plant', 14, None, area('#B8C4CF'), line(INK, .1), closed='yes'),
 way('barrier', 'fence|wall|retaining_wall|city_wall', 16, None, line('#6B6B6B', .18)),
 way('barrier', 'hedge', 15, None, lines('#6E8B4A', {15: .9, 16: 1.3}, dash='1.5,1.5')),
 way('man_made', 'cutline', 14, None, lines('#E9ECD6', {14: 2.0, 16: 4.0})),
 way('natural', 'tree_row', 14, None, lines('#6E8B4A', {14: 1.3, 16: 2.2}, dash='0.1,4', cap='round')),
]
# ---------------------------------------------------------------- roads. First every edge, then every fill, so crossings look clean
PATHS = 'path|footway|steps|bridleway|ladder|via_ferrata|pedestrian|cycleway'
MINOR = 'unclassified|residential|living_street|road|busway'
w_motor = {7: 1.3, 9: 1.7, 10: 2.2, 11: 2.8, 12: 3.4, 13: 4.2, 14: 5.0, 15: 6.2, 16: 8.0, 17: 11}
w_main = {8: .9, 10: 1.5, 11: 2.0, 12: 2.5, 13: 3.1, 14: 3.8, 15: 4.8, 16: 6.4, 17: 9}
w_side = {10: .9, 11: 1.4, 12: 1.9, 13: 2.5, 14: 3.1, 15: 4.0, 16: 5.4, 17: 8}
w_third = {12: 1.2, 13: 1.7, 14: 2.2, 15: 3.0, 16: 4.4, 17: 7}
w_minor = {13: .8, 14: 1.3, 15: 2.2, 16: 3.6, 17: 6}
w_small = {14: .7, 15: 1.0, 16: 1.8, 17: 3}
w_link = {z: w * .62 for z, w in w_motor.items() if z >= 11}
band = {11: 2.6, 12: 3.4, 13: 4.6, 14: 6.0, 15: 7.5, 16: 9.5, 17: 13}
def marked(nets, lo): return way('hknetwork', nets, lo, None, lines('#73' + MARKED[1:], {z: w for z, w in band.items() if z >= lo}, cap='round'))
out += [
 rule('*', '*', None, None, marked('iwn|nwn', 11), marked('rwn', 13), marked('lwn|own', 14), cat='h_routes'),
 way('bridge', 'yes|movable', 13, None, way('highway|railway', '*', None, None, rule('highway', 'motorway|trunk|primary|secondary', None, None, lines(INK, w_motor | {13: 6.0, 14: 7.2, 15: 9.0, 16: 11.5, 17: 15})), rule('highway', f'tertiary|{MINOR}|service|track|{PATHS}', 14, None, lines(INK, {14: 4.4, 15: 5.6, 16: 7.5, 17: 11})), rule('highway', f'tertiary|{MINOR}|service|track|{PATHS}', 14, None, lines('#FFFFFF', {14: 3.0, 15: 4.0, 16: 5.8, 17: 9})))),
 way('highway', 'service', 14, None, lines(INK, w_small, .6)),
 way('highway', MINOR, 13, None, lines(INK, w_minor, .9)),
 way('highway', 'tertiary|tertiary_link', 12, None, lines(INK, w_third, 1.0)),
 way('highway', 'secondary|secondary_link', 10, None, lines(EDGE, w_side, 1.0)),
 way('highway', 'primary|trunk|primary_link|trunk_link', 8, None, lines(EDGE, w_main, 1.1)),
 way('highway', 'motorway_link', 11, None, lines('#7A1020', w_link, 1.1)),
 way('highway', 'motorway', 7, None, lines('#7A1020', w_motor, 1.3)),
 way('highway', 'service', 16, None, lines('#FFFFFF', {z: w for z, w in w_small.items() if z >= 16}, -.2)),
 way('highway', MINOR, 15, None, lines('#FFFFFF', {z: w for z, w in w_minor.items() if z >= 15}, -.2)),
 way('highway', 'tertiary|tertiary_link', 14, None, lines('#FFFFFF', {z: w for z, w in w_third.items() if z >= 14}, -.4)),
 way('highway', 'secondary|secondary_link', 10, None, lines(SIDE, w_side)),
 way('highway', 'primary|trunk|primary_link|trunk_link', 8, None, lines(MAIN, w_main)),
 way('highway', 'motorway_link', 11, None, lines(MOTOR, w_link)),
 way('highway', 'motorway', 7, None, lines(MOTOR, w_motor)),
]
# Tracks and paths: ink dashes, and the colour of the hiking scale where the difficulty is known.
w_track = {13: 1.0, 14: 1.4, 15: 1.8, 16: 2.2, 17: 2.8}
w_path = {14: 1.1, 15: 1.6, 16: 2.0, 17: 2.6}
def dashed(c, w, dash): return lines('#D9FFFFFF', w, 1.2) + lines(c, w, dash=dash)
out += [
 way('highway', 'track', 13, None, dashed(INK, w_track, '9,3')),
 way('highway', PATHS, 14, None,
  rule('footway', '~', None, None, rule('sac_scale', '~', None, None, rule('highway', 'path|footway|bridleway|cycleway|pedestrian', None, None, dashed(INK, w_path, '4,2.5')))),
  rule('footway', 'sidewalk', 16, None, line('#8A8A8A', .15)),
  rule('sac_scale', 'T1', None, None, dashed('#D9690D', w_path, '4,2.5')), rule('sac_scale', 'T2', None, None, dashed('#1F49D6', w_path, '4,2.5')), rule('sac_scale', 'T3', None, None, dashed('#D2142F', w_path, '4,2.5')),
  rule('sac_scale', 'T4|T5|T6', None, None, dashed('#C2007A', w_path, '1.5,2')),
  rule('highway', 'steps|ladder', 15, None, dashed(INK, {15: 2.6, 16: 3.4, 17: 4.5}, '1,1')),
  rule('highway', 'via_ferrata', None, None, dashed('#C2007A', w_path, '1.5,2'))),
 way('via_ferrata_flag', 'set', 13, None, dashed('#C2007A', w_path, '1.5,2')),
]
# ---------------------------------------------------------------- rails, lifts, runways
out += [
 way('railway', 'rail|narrow_gauge|light_rail|funicular|preserved', 10, None, rule('tunnel', '~', None, None, rule('service', '~', None, None, lines(INK, {10: .7, 12: 1.1, 13: 1.4, 15: 1.8, 16: 2.2}), lines(INK, {12: 3.6, 13: 4.6, 15: 6.0, 16: 7.5}, dash='1,7'))), rule('tunnel', 'yes', 12, None, lines('#888888', {12: 1.0, 15: 1.6}, dash='5,4'))),
 way('railway', 'tram|miniature', 14, None, lines('#555555', {14: .8, 16: 1.2})),
 way('railway', 'abandoned|disused', 14, None, lines('#777777', {14: .9, 16: 1.3}, dash='2,4')),
 way('aerialway', 'cable_car|gondola|chair_lift|drag_lift|rope_tow|magic_carpet|goods|zip_line', 12, None, lines(INK, {12: .8, 14: 1.1, 16: 1.4}), lines(INK, {12: 3.5, 14: 4.5, 16: 5.5}, dash='1,16'), rule('aerialway', 'cable_car|gondola', 15, None, '<lineSymbol src="file:lm-res/s_cable_car.svg" align-center="true" repeat="true" rotate="false" repeat-start="60" repeat-gap="250" symbol-height="15" />'), rule('aerialway', 'chair_lift', 15, None, '<lineSymbol src="file:lm-res/s_chair_lift.svg" align-center="true" repeat="true" rotate="false" repeat-start="60" repeat-gap="250" symbol-height="15" />')),
 way('aeroway', 'runway', 11, None, lines('#7C7C7C', {11: 2.5, 12: 4, 13: 6, 14: 9, 15: 14, 16: 22}), lines('#FFFFFF', {13: .7, 15: 1.2}, dash='8,6')),
 way('aeroway', 'taxiway', 13, None, lines('#A5A5A5', {13: 1.4, 15: 3, 16: 5})),
 way('route', 'ferry', 9, None, lines('#3F78B5', {9: .8, 13: 1.2}, dash='6,4')),
]
# ---------------------------------------------------------------- power lines and pipelines, which you see from far away
out += [rule('*', '*', None, None,
  way('power', 'line', 11, None, rule('location', '~|overhead|overground', None, None, lines('#FFFFFF', {11: 1.3, 12: 1.7, 13: 2.2, 15: 2.8}), lines(POWER, {11: .8, 12: 1.0, 13: 1.2, 15: 1.5}), *(rule('*', '*', z, z, f'<lineSymbol src="file:lm-res/s_pylon.svg" align-center="true" repeat="true" rotate="false" repeat-start="40" repeat-gap="{gap}" symbol-height="21" />') for z, gap in ((13, 260), (14, 520))))),
  way('power', 'minor_line', 14, None, rule('location', '~|overhead|overground', None, None, lines(POWER, {14: .8, 16: 1.1}, dash='7,4'))),
  way('man_made', 'pipeline', 12, None, rule('location', '~|overground|overhead', None, None, lines('#FFFFFF', {12: 1.5, 14: 2.2}), lines(PIPE, {12: 1.0, 14: 1.5}, dash='9,3,2,3')), rule('location', 'underground', 13, None, lines('#9993399B', {13: 1.0, 15: 1.4}, dash='9,3,2,3'))),
  way('generator:source', 'solar', 14, None, area('#8C3E4F73'), line('#2C3A58', .1), closed='yes'),
  way('power', 'station|plant', 13, None, area('#33E0501E'), line(POWER, .2), rule('*', '*', 15, None, halo(POWER, size=9)), closed='yes'), cat='lm-power')]
# ---------------------------------------------------------------- names
out += [
 rule('highway', 'motorway|trunk|primary', 10, None, along('#FFFFFF', 'ref', 9, edge=INK, rim=3.5, gap=420, start=90, priority=20), e='way'),
 rule('highway', 'secondary', 13, None, along('#FFFFFF', 'ref', 8, edge=INK, rim=3, gap=420, start=90, priority=15), e='way'),
 rule('highway', f'primary|secondary|tertiary|{MINOR}', 16, None, along(INK, size=9, priority=5), e='way'),
 rule('highway', f'track|{PATHS}', 16, None, along(INK, size=8, style='bold_italic'), e='way'),
 rule('hknetwork', 'iwn|nwn', 12, 13, along('#FFFFFF', 'ref_hike', 8, edge=MARKED, rim=3, gap=400, priority=30), e='way', cat='h_routes'),
 rule('hknetwork', '*', 14, None, along('#FFFFFF', 'ref_hike', 9, edge=MARKED, rim=3, gap=400, priority=25), e='way', cat='h_routes'),
 way('waterway', 'river|canal', 12, None, along('#234E7C', size=10, style='bold_italic', gap=500)),
 way('waterway', 'stream', 15, None, along('#234E7C', size=9, style='bold_italic', gap=500)),
 rule('natural|landuse|waterway', 'water|reservoir|basin', 13, None, halo('#234E7C', style='bold_italic', priority=12)),
 rule('boundary|leisure', 'national_park|protected_area|nature_reserve', 12, None, halo(NATURE, size=10, style='bold_italic', priority=2)),
 rule('natural', 'valley|canyon|mountain_range|mountain_area|glacier|ridge|gorge', 12, None, halo('#6B4A22', size=10, style='italic', priority=4)),
 rule('landuse|natural', WOOD, 14, None, halo('#3E5A2A', size=9, style='italic')),
 rule('place', 'country', 4, 8, halo('#3A3466', size=16, priority=60, display='always')),
 rule('place', 'city', 7, None, steps({7: 13, 10: 15, 12: 18, 15: 20}, lambda z, s: halo('#000000', size=s, rim=4, priority=55))),
 rule('place', 'town', 9, None, steps({9: 11, 11: 13, 13: 15, 15: 17}, lambda z, s: halo('#000000', size=s, rim=3.5, priority=50))),
 rule('place', 'village|suburb', 11, None, steps({11: 9, 12: 10, 13: 12, 15: 14}, lambda z, s: halo('#000000', size=s, rim=3, priority=45))),
 rule('place', 'hamlet|quarter|neighbourhood|island|islet', 13, None, steps({13: 10, 15: 11}, lambda z, s: halo('#222222', size=s, rim=3, priority=40, style='normal'))),
 rule('place', 'isolated_dwelling|farm|locality', 14, None, halo('#333333', size=9, style='italic', priority=8)),
 rule('highway', 'motorway_junction', 12, None, halo(INK, 'addr:housenumber', 10, rim=3, priority=22), e='node'),
]
# ---------------------------------------------------------------- landmarks: what you recognise when you look up from the map
def spot(k, v, i, lo, *more, named=None, h=19, pr=30, cat=None, colour=INK): return rule(k, v, lo, None, *(more or [marker(i, lo, named, h, pr, colour)]), cat=cat)
def peak(lo, dist): return rule('peak_dist', dist, lo, None, icon('peak', 12, priority=38), rule('*', '*', max(lo, 12), None, halo('#4A3312', symbol_id='lm_peak', position='above', size=10, priority=37), halo('#4A3312', 'ele', 9, symbol_id='lm_peak', position='below', priority=36)))
ART = 'historic|amenity'
out += [
 rule('natural', 'peak', None, None, peak(9, 'pd_1'), peak(10, 'pd_2'), peak(11, 'pd_3'), peak(12, 'pd_4'), peak(13, 'pd_5|~'), e='node'),
 rule('natural', 'volcano', 9, None, icon('volcano', 14, priority=39), halo('#4A3312', symbol_id='lm_volcano', position='above', priority=38), halo('#4A3312', 'ele', 9, symbol_id='lm_volcano', position='below', priority=37), e='node'),
 rule('man_made', 'survey_point', 14, None, icon('survey', 11, priority=9), halo('#4A3312', 'ele', 9, symbol_id='lm_survey', position='right', priority=9), e='node'),
 rule('natural|mountain_pass', 'saddle|yes', 13, None, icon('saddle', 11, priority=34), halo('#4A3312', symbol_id='lm_saddle', position='above', size=9, priority=33), halo('#4A3312', 'ele', 9, symbol_id='lm_saddle', position='below', priority=33), e='node'),
 spot('tower', 'communication', 'mast', 12, named=15, h=24, pr=33), spot('tower', 'observation|watchtower', 'tower_observation', 13, h=19, pr=34),
 spot('man_made', 'water_tower', 'water_tower', 13, h=19, pr=33), spot('man_made', 'lighthouse', 'lighthouse', 11, h=20, pr=35), spot('man_made|tower', 'windmill', 'windmill', 13, pr=32), spot('man_made', 'watermill', 'watermill', 14, pr=30), spot('man_made', 'windpump', 'windpump', 14), spot('man_made', 'observatory', 'observatory', 14),
 rule('power', 'generator', 13, None, rule('generator:source', 'wind', None, None, icon('power_wind', 20, priority=31)), rule('generator:source', 'hydro|tidal', 14, None, marker('power_water', 14, 15, pr=28)), rule('generator:source', 'nuclear|coal|gas', None, None, marker('power_plant', 13, 13, 20, 34)), cat='lm-power'),
 rule('amenity|building', 'place_of_worship|church', 13, None, rule('religion', 'christian|~', None, None, marker('church', 13, 15, 16, 31)), rule('religion', 'muslim', None, None, marker('mosque', 13, 15, 16, 31)), rule('religion', 'jewish', None, None, marker('synagogue', 13, 15, 16, 31)), rule('religion', 'buddhist|hindu|shinto', None, None, marker('place_of_worship', 13, 15, 16, 31))),
 spot('historic|building', 'castle', 'castle', 12, named=13, h=19, pr=35), spot('historic|building', 'ruins', 'ruins', 13, named=14, h=17, pr=32), spot('historic', 'archaeological_site', 'archaeological', 14), spot('historic', 'monument', 'monument', 14, h=18), spot('historic', 'memorial', 'memorial', 15, named=16, h=15, pr=20),
 spot('historic|man_made', 'wayside_cross|cross', 'cross', 15, named=16, h=14, pr=18), spot('historic', 'wayside_shrine', 'wayside_shrine', 15, named=16, h=15, pr=18), spot('historic', 'boundary_stone', 'boundary_stone', 16, h=13, pr=10), spot('historic|natural', 'hist_stone|nat_stone', 'stone', 15, h=13, pr=14),
 spot('military', 'bunker|bunker_disused', 'bunker', 14, named=15, h=15, pr=24, colour='#8E1C63'), spot('man_made', 'adit|adit_disused', 'adit', 14, pr=22), spot('man_made', 'petroleum_well', 'petroleum_well', 14), spot('man_made', 'cairn', 'cairn', 15, h=13, pr=16),
 spot('natural', 'cave_entrance', 'cave_entrance', 13, named=14, pr=29), spot('waterway|natural', 'waterfall', 'waterfall', 13, named=14, pr=31), spot('natural', 'sinkhole', 'sinkhole', 14, h=12, pr=12), spot('natural', 'geyser|hot_spring', 'hot_spring', 13),
 rule('natural', 'tree', 15, None, '<circle radius="2.4" scale-radius="false" fill="#5E7F3C" stroke="#FFFFFF" stroke-width="0.6" />', e='node'),
 spot('tourism', 'viewpoint', 'viewpoint', 14, named=15, pr=27), spot('amenity', 'hunting_stand', 'hunting_stand', 16, h=14, pr=8),
 spot('amenity|building', 'school|kindergarten', 'school', 14, named=15, h=15, pr=23), spot('amenity', 'university|college', 'university', 13, named=14, pr=24), spot('amenity', 'townhall', 'townhall', 14, named=15, h=15, pr=23),
 spot('amenity', 'fire_station', 'firebrigade', 14, named=15, pr=25, colour='#B3121F'), spot('amenity', 'police', 'police', 14, named=15, pr=25), spot('amenity', 'hospital', 'hospital', 12, named=13, h=17, pr=34, colour='#B3121F'),
 spot('leisure', 'stadium', 'stadium', 13, pr=22), spot('tourism', 'zoo', 'zoo', 13, pr=22),
 spot('waterway', 'rapids', 'rapids', 14, pr=20), spot('barrier', 'border_control', 'border_control', 13, pr=24), spot('leisure', 'slipway', 'slipway', 16, h=14, pr=8), spot('sport', 'golf', 'golf', 15, h=14, pr=9), spot('man_made', 'wastewater_plant', 'wastewater_plant', 15, h=14, pr=9),
 spot('aeroway', 'aerodrome|airport', 'airport', 10, named=12, h=20, pr=36), spot('aeroway', 'helipad', 'helipad', 14, h=15, pr=21),
 rule('railway', 'station|halt', 12, None, rule('station', '~', None, None, marker('pt_rail', 12, 13, 18, 32)), rule('station', 'subway', 14, None, marker('pt_subway', 14, 15, 16, 20))),
 rule('highway|ford', 'ford|fd_yes', 15, None, icon('ford', 13, priority=17), e='node'), spot('railway', 'level_crossing', 'railway-crossing', 15, h=12, pr=10),
 # water, shelter and help always show
 rule('amenity|waterway|man_made', 'drinking_water|water_point|water_well', 14, None, rule('drinking_water', 'yes|~', None, None, marker('drinking_water', 14, 16, 16, 29, '#0F5FB5'))),
 rule('natural', 'spring', 14, None, icon('spring', 12, priority=28), rule('*', '*', 15, None, halo('#0F5FB5', symbol_id='lm_spring', position='right', size=9, priority=27)), e='node'),
 rule('amenity', 'shelter', 14, None, rule('shelter_type', '~|weather_shelter|lean_to|rock_shelter|basic_hut|picnic_shelter', None, None, marker('shelter', 14, 15, 15, 29))),
 spot('tourism', 'alpine_hut', 'alpine_hut', 12, named=13, h=19, pr=36), spot('tourism', 'wilderness_hut', 'wilderness_hut', 12, named=13, h=18, pr=35), spot('tourism', 'camp_site', 'camp_site', 13, named=14, h=17, pr=31), spot('tourism', 'caravan_site', 'caravan_site', 14, named=15, pr=24), spot('tourism', 'hostel|hotel', 'hotel', 15, named=15, h=14, pr=20),
 spot('amenity', 'toilets', 'toilets', 15, named=18, h=14, pr=15), spot('tourism|leisure', 'picnic_site|picnic_table|firepit', 'picnic_site', 15, named=17, h=14, pr=14), spot('amenity', 'bench', 'bench', 17, named=19, h=11, pr=3),
 rule('information', 'guidepost', 15, None, icon('guidepost', 15, priority=19), e='node'), spot('information', 'board|office', 'info_board', 16, named=17, h=13, pr=9),
 rule('ladder|rungs|safety_rope', 'ld_yes|rn_yes|sr_yes', 15, None, icon('ladder', 13, priority=18)),
 rule('barrier', 'gate|lift_gate|stile|kissing_gate|cattle_grid', 17, None, icon('gate', 10, priority=2), e='node'),
]
# ---------------------------------------------------------------- the switches people know from the other style
def switch(layer, cat, *r): return rule('*', '*', None, None, *r, cat=cat)
out += [
 switch('', 'emergency', spot('highway', 'emergency_access_point', 'emergency_access_point', 13, icon('emergency_access_point', 16, priority=35), rule('*', '*', 14, None, halo('#B3121F', 'ref', 9, symbol_id='lm_emergency_access_point', position='right', priority=34))), spot('emergency', 'phone', 'emergency_phone', 14, colour='#B3121F'), spot('amenity', 'pharmacy', 'pharmacy', 15, named=17, h=14, pr=18, colour='#B3121F'), spot('amenity', 'doctors', 'doctors', 15, named=17, h=14, pr=17, colour='#B3121F'), spot('emergency', 'defibrillator', 'defibrillator', 16, named=18, h=14, pr=16, colour='#B3121F')),
 switch('', 'pubtrans', spot('highway', 'bus_stop', 'pt_bus', 15, icon('pt_bus', 15, priority=6), rule('*', '*', 17, None, halo('#444444', size=9, symbol_id='lm_pt_bus', position='right', priority=5))), spot('amenity', 'bus_station', 'pt_bus_station', 14, pr=18), spot('amenity', 'ferry_terminal', 'pt_ferry', 13, pr=24), spot('aerialway', 'station', 'aerialway_station', 14, pr=25), spot('railway', 'tram_stop', 'pt_tram', 16, h=15, pr=5), spot('railway', 'subway_entrance', 'pt_subway_entrance', 16, h=15, pr=5)),
 switch('', 'restaurants', spot('amenity', 'restaurant|biergarten|fast_food', 'restaurant', 15, named=16, h=14, pr=13), spot('amenity', 'cafe|pub|bar|ice_cream', 'cafe', 16, h=14, pr=12)),
 switch('', 'shops', spot('shop', 'supermarket|convenience|mall', 'supermarket', 14, named=15, h=15, pr=19), spot('shop', 'bakery|butcher|shop_farm', 'bakery', 15, named=16, h=14, pr=15), spot('amenity', 'fuel', 'fuel', 14, named=16, h=15, pr=19), spot('amenity', 'atm|bank', 'atm', 16, h=13, pr=8), spot('amenity', 'post_office', 'postoffice', 15, named=16, h=14, pr=14), spot('shop', 'sports', 'sports_shop', 16, h=14, pr=12)),
 switch('', 'tourism', spot('tourism|building', 'museum', 'museum', 15, pr=19), spot('tourism', 'attraction', 'attraction', 15, h=14, pr=14), spot('tourism', 'artwork', 'artwork', 17, h=12, pr=4), spot('amenity', 'fountain', 'fountain', 16, named=18, h=13, pr=6), spot('amenity', 'theatre|cinema|library', 'theatre', 16, h=14, pr=9)),
 switch('', 'car', spot('amenity', 'parking|parking_entrance', 'parking', 15, icon('parking', 13, priority=11))),
 switch('', 'sports', spot('sport|climbing', 'climbing|cl_yes', 'climbing', 15, pr=16), spot('leisure|sport', 'water_park|beach_resort|swimming|swimming_area', 'swimming', 15, h=14, pr=12), way('leisure', 'pitch|sports_centre|ls_track', 14, None, area('#D2DEC0'), line('#7A8A66', .12), closed='yes'), spot('leisure', 'playground', 'playground', 16, h=12, pr=4), spot('sport', 'free_flying', 'free_flying', 15, pr=12)),
 rule('osmc', 'osmc_yes', 16, None, icon('guidepost', 11, priority=1), e='node', cat='waymarks'),
 rule('hike_node', '*', 14, None, f'<circle radius="9" scale-radius="false" fill="#FFFFFF" stroke="{MARKED}" stroke-width="1.6" />', halo(MARKED, 'addr:housenumber', 9, display='always', priority=26, edge='#FFFFFF'), e='node', cat='h_routes'),
]
# The same switches as the calm style, so the app can treat both alike.
LAYERS = {'elv-h_routes': 'h_routes', 'elv-h_s_routes': 'h_s_routes', 'elv-waymarks': 'waymarks', 'elv-emergency-h': 'emergency', 'elv-pubtrans-h': 'pubtrans', 'elv-restaurants-h': 'restaurants', 'elv-shops-h': 'shops', 'elv-tourism-h': 'tourism', 'elv-car-h': 'car', 'elv-sports-h': 'sports', 'lm-power': 'lm-power', 'lm-buildings': 'lm-buildings'}
menu = '<stylemenu id="landmarks" defaultvalue="elv-hiking" defaultlang="en">' + ''.join(f'<layer id="{k}" enabled="true"><name lang="en" value="{k}"/><cat id="{v}"/></layer>' for k, v in LAYERS.items()) + '<layer id="elv-hiking" visible="true"><name lang="en" value="Landmarks"/>' + ''.join(f'<overlay id="{k}"/>' for k in LAYERS) + '</layer></stylemenu>'
xml = f'<?xml version="1.0" encoding="UTF-8"?>\n<rendertheme xmlns="http://mapsforge.org/renderTheme" version="5" map-background="{LAND}" map-background-outside="{LAND}">{menu}' + '\n'.join(out) + '</rendertheme>'
ET.fromstring(xml)

# ---------------------------------------------------------------- symbols
def own(body, box='0 0 24 24'):
    """Our drawings: the shape in white and thicker behind the shape in ink, so it stands out on anything."""
    return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{box}" width="48" height="48"><g fill="none" stroke="#ffffff" stroke-width="5" stroke-linejoin="round" stroke-linecap="round">{body}</g><g fill="none" stroke="{INK}" stroke-width="1.7" stroke-linejoin="round" stroke-linecap="round">{body}</g></svg>'
OWN = {
 'mast': own('<path d="M8 22 L10.5 4 L13.5 4 L16 22 M9 15 L15.2 15 M9.8 9.5 L14.3 9.5 M8.4 20 L15.2 15 M15.6 20 L9 15 M9 15 L14.3 9.5 M15 15 L9.8 9.5 M12 4 L12 1.5"/>'),
 'water_tower': own('<path d="M6 4 H18 V11 L15 13.5 H9 L6 11 Z M9.5 13.5 L8 22 M14.5 13.5 L16 22 M12 13.5 V22 M8.6 18 H15.4"/>').replace('<g fill="none" stroke="#161616"', '<path d="M6 4 H18 V11 L15 13.5 H9 L6 11 Z" fill="#161616"/><g fill="none" stroke="#161616"'),
 'pylon': own('<path d="M8 22 L11 9 L11.4 2.5 H12.6 L13 9 L16 22 M9 17.5 L14.2 13.5 M15 17.5 L9.8 13.5 M4 6 H20 M5.5 10.5 H18.5 M4 6 V8 M20 6 V8 M5.5 10.5 V12.5 M18.5 10.5 V12.5"/>').replace(INK, POWER),
 'tower': own('<path d="M8 22 V9 H16 V22 Z M6.5 9 V4 H9 V6 H10.8 V4 H13.2 V6 H15 V4 H17.5 V9 Z"/>').replace(f'<g fill="none" stroke="{INK}"', f'<g fill="{INK}" stroke="{INK}"'),
 'chimney': own('<path d="M9 22 L10.3 8 H13.7 L15 22 Z M12 5 C12 2.5 15 4 15.5 1.8"/>').replace(f'<g fill="none" stroke="{INK}"', f'<path d="M9 22 L10.3 8 H13.7 L15 22 Z" fill="{INK}"/><g fill="none" stroke="{INK}"'),
 'cooling_tower': own('<path d="M5 21 C9 15 9 11 7.5 7 H16.5 C15 11 15 15 19 21 Z M9 4 C10 2 12 5 15 2.5"/>'),
 'flow': '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" width="48" height="48"><path d="M3 12 H17 M11 5 L19 12 L11 19" fill="none" stroke="#FFFFFF" stroke-width="7" stroke-linecap="round" stroke-linejoin="round"/><path d="M3 12 H17 M11 5 L19 12 L11 19" fill="none" stroke="#24588F" stroke-width="3" stroke-linecap="round" stroke-linejoin="round"/></svg>',
 'survey': own('<path d="M12 5 V19 M5 12 H19"/>'),
 'saddle': own('<path d="M5 3 C12 9 12 15 5 21 M19 3 C12 9 12 15 19 21"/>'),
 'spring': '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" width="48" height="48"><circle cx="9" cy="12" r="5" fill="#FFFFFF" stroke="#0F5FB5" stroke-width="3"/><path d="M14 12 C17 8 19 16 22 12" fill="none" stroke="#0F5FB5" stroke-width="2.6" stroke-linecap="round"/></svg>',
 'sinkhole': own('<circle cx="12" cy="12" r="8"/><path d="M12 4 V7 M12 17 V20 M4 12 H7 M17 12 H20"/>'),
 'observatory': own('<path d="M4 20 H20 V12 A8 8 0 0 0 4 12 Z M12 4 L15 12"/>'),
 'power_plant': own('<path d="M4 21 V12 L9 15 V12 L14 15 V4 H18 V21 Z"/>').replace(f'<g fill="none" stroke="{INK}"', f'<g fill="{INK}" stroke="{INK}"'),
 'peak': f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" width="48" height="48"><path d="M12 4 L21 20 H3 Z" fill="#5A3A12" stroke="#FFFFFF" stroke-width="2.5" stroke-linejoin="round"/></svg>',
 'stone': own('<path d="M5 19 L7 10 L13 6 L18 11 L19 19 Z"/>').replace(f'<g fill="none" stroke="{INK}"', f'<g fill="{INK}" stroke="{INK}"'),
 'bunker': own('<path d="M3 19 V13 L7 8 H17 L21 13 V19 Z"/>').replace(INK, '#8E1C63').replace('<g fill="none" stroke="#8E1C63"', '<g fill="#8E1C63" stroke="#8E1C63"'),
}
RED = {'hospital', 'firebrigade', 'emergency_access_point', 'emergency_phone', 'pharmacy', 'doctors', 'defibrillator'}; BLUE = {'drinking_water'}
def ink(svg, colour):
    """An Elevate drawing in one colour. White stays white."""
    def one(m): c = m.group(2).lower(); return m.group(1) + (m.group(2) if c in ('#ffffff', '#fff', 'white', 'none') else colour)
    return re.sub(r'((?:fill|stroke|stop-color)(?:="|:))(#[0-9a-fA-F]{3,8}|white|none|black)', one, svg)

src = zipfile.ZipFile(sys.argv[1]); target = pathlib.Path(__file__).parent.parent / 'app/src/main/assets/style.zip'
# The app itself draws the last three, see TallPen.kt.
need = sorted(set(re.findall(r'lm-res/s_([^.]+)\.svg', xml)) | {'tower', 'chimney', 'cooling_tower'}); files = {}
for i in need:
    if i in OWN: files[i] = OWN[i]; continue
    if i in SHAPES: files[i] = stop(i, INK); continue
    svg = src.read(f'ele-res/s_{i}.svg').decode('utf8'); files[i] = ink(svg, '#B3121F' if i in RED else '#0F5FB5' if i in BLUE else INK)
with zipfile.ZipFile(target) as z: old = {n: z.read(n) for n in z.namelist() if n != 'Landmarks.xml' and not n.startswith('lm-res/')}
with zipfile.ZipFile(target, 'w') as o:
    for n, d in list(old.items()) + [('Landmarks.xml', xml.encode('utf8'))] + [(f'lm-res/s_{i}.svg', s.encode('utf8')) for i, s in files.items()]:
        e = zipfile.ZipInfo(n, (2027, 1, 2, 0, 0, 0)); e.compress_type = zipfile.ZIP_DEFLATED; o.writestr(e, d)
print('rules', xml.count('<rule'), 'symbols', len(files), 'zip', target.stat().st_size)
