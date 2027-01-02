"""Writes app/src/main/assets/symbols.json: what each symbol of the map style means, and which places get it.
Usage: python tools/build_symbols.py   (run it again after tools/build_style.py)

The conditions come from the style itself, so a tap always finds what the map draws. The names and meanings are ours.
"""
import json, pathlib, re, xml.etree.ElementTree as ET, zipfile

# group, then: symbol file (without s_) | name | meaning. "a=b" shows a with the entry of b.
TEXT = {
'Water and shelter': '''
drinking_water|Drinking water|A tap, pump or point with drinking water. It can be dry or closed in winter.
water_well|Water well|A well that is not marked as drinkable. Treat the water first.
fountain|Fountain|Not marked as drinking water.
alpine_hut|Mountain hut|Usually staffed in season, with beds and meals. Book ahead.
alpine_hut_winter|Mountain hut with winter room|Has a simple room that stays open when the hut is closed. Ask the hut how to get in.
alpine_hut_private|Private mountain hut|Only for members or with permission.
wilderness_hut|Wilderness hut|A simple hut without staff.
wilderness_hut_private|Private wilderness hut|Only with permission.
shelter_basic_hut|Basic hut|Four walls and a roof, without staff.
shelter|Shelter|A roof against rain. Not always closed on all sides.
shelter_rock|Rock shelter|An overhanging rock that keeps you dry.
shelter_picnic|Picnic shelter|A roof with a table.
camp_site|Campsite|An official place for your tent. Check if it is open in this season.
caravan_site|Camper site|For campers and caravans, often without places for tents.
hostel|Hostel|Simple beds, often in shared rooms.
hotel|Hotel|
chalet|Holiday house|
apartment|Holiday apartment|
toilets|Toilet|
toilets_fee|Paid toilet|
toilets_customers|Toilet for customers|''',
'Safety and rescue': '''
emergency_access_point|Rescue point|A sign with a number that rescuers know. Read that number out when you call.
emergency_phone|Emergency phone|Connects you to help directly.
defibrillator|Defibrillator (AED)|For someone who does not respond and does not breathe normally. Call for help first. The device tells you what to do.
hospital|Hospital|Not every hospital has an emergency department.
doctors|Doctor|
pharmacy|Pharmacy|
police|Police|
firebrigade|Fire station|
helipad|Helicopter landing place|
telephone|Public telephone|''',
'On the trail': '''
guidepost|Signpost|Arrows with places, and often walking times.
info_board|Information board|A map or explanation about the area.
info_office|Tourist office|Ask here about closed trails and local rules.
info_terminal|Information screen|
cairn|Cairn|A pile of stones that marks the way. Leave the stones as they are.
via_ferrata|Via ferrata|A climbing route along a steel cable. Needs a harness, a via ferrata set and a helmet.
safety_rope|Rope or cable|Something to hold on to on an exposed part.
ladder|Ladder|A fixed ladder on the trail. Hard with a dog or a heavy bag.
rungs|Metal steps|Iron steps fixed in the rock.
ford|Ford|The trail goes through water. After rain it can be deep or impossible to cross.
ford_small=ford
bridge_movable|Movable bridge|Can be open for boats.
stile|Stile|Steps over a fence.
kissing_gate|Kissing gate|A small gate for one person at a time.
gate|Gate|Leave it as you found it, open or closed.
lift_gate|Barrier|Stops cars. You can usually walk around it.
bollard|Bollard|Stops cars.
block|Block|Stops cars.
log|Log across the path|
turnstile|Turnstile|
cycle_barrier|Bicycle barrier|Makes cyclists slow down.
cattle_grid|Cattle grid|Bars over a pit that cattle do not cross. There is often a gate beside it for you and your dog.
bench|Bench|
lounger|Lounger|
picnic_site|Picnic place|
railway-crossing|Railway crossing|For cars and walkers.
railway-crossing-small|Railway crossing on foot|
traffic_signal|Traffic lights|
elevator|Lift|
border_control|Border control|
checkpoint|Checkpoint|
toll_booth|Toll booth|''',
'Mountains and nature': '''
peak|Summit|
peak_small=peak
peak_cross|Summit with a cross|
saddle_0|Pass or saddle|The lowest point between two summits, where you cross a ridge.
saddle_45=saddle_0
saddle_90=saddle_0
saddle_135=saddle_0
ridge|Ridge|The line along the top of a mountain. Exposed to wind and lightning.
cliff|Cliff|A steep drop. The teeth point down.
volcano|Volcano|
volcano_small=volcano
survey|Measured height|A point with an exact height. The number beside it is in metres.
saddle=saddle_0
viewpoint|Viewpoint|
sinkhole|Sinkhole|A pit in the ground. Keep away from the edge.
flow|Direction of a river|The arrow points downstream. Handy to check which river you found.
waterfall|Waterfall|
rapids|Rapids|
cave_entrance|Cave|Do not go in without a guide or experience.
hot_spring|Hot spring|Can be hot enough to burn you.
geyser|Geyser|
stone|Large rock|''',
'Food and supplies': '''
supermarket|Supermarket|
convenience|Small shop|
bakery|Bakery|
butcher|Butcher|
farm_shop|Farm shop|
organic|Organic shop|
beverages|Drinks shop|
marketplace|Market|
mall|Shopping centre|
restaurant|Restaurant|
cafe|Café|
pub|Pub|
bar|Bar|
biergarten|Beer garden|
fastfood|Snack bar|
ice_cream|Ice cream|
atm|Cash machine|Useful before huts that only take cash.
bank|Bank|
sports_shop|Sports shop|May sell gear and gas.
doityourself|Hardware shop|
chemist|Drugstore|
postoffice|Post office|
postbox|Postbox|
laundry|Laundry|
books|Bookshop|
travel_agency|Travel agency|
bicycle_shop|Bicycle shop|Or a machine that sells inner tubes.
bicycle_rental|Bicycle rental|
recycling|Recycling|''',
'Getting there and back': '''
pt_rail|Train station|
pt_rail_entrance|Station entrance|
pt_bus|Bus stop|In the mountains some lines only run in season.
pt_bus_station|Bus station|
pt_tram|Tram stop|
pt_subway|Metro station|
pt_subway_entrance|Metro entrance|
pt_ferry|Ferry|
aerialway_station|Lift station|The bottom, middle or top of a cable car or chairlift.
cable_car|Cable car|Check the last ride down before you count on it.
gondola|Gondola lift|Check the last ride down before you count on it.
chair_lift|Chairlift|Check the last ride down before you count on it.
drag_lift|Ski lift|Pulls skiers up. Not for walkers.
goods_lift|Goods lift|Carries supplies, not people.
rail_funicular|Funicular|A railway up a steep slope.
airport|Airport|
parking|Parking|
parking_fee|Paid parking|
parking_private|Private parking|Only with permission.
parking_entrance|Car park entrance|
parking_fee_entrance|Paid car park entrance|
parking_private_entrance|Private car park entrance|Only with permission.
fuel|Petrol station|
car_shop|Car dealer|''',
'Sights': '''
castle|Castle|
ruins|Ruins|
archaeological|Archaeological site|
monument|Monument|
museum|Museum|
attraction|Attraction|
zoo|Zoo or animal park|
tower_observation|Lookout tower|A tower you can usually climb for the view.
lighthouse|Lighthouse|
windmill|Windmill|
watermill|Watermill|
windpump|Wind pump|
church|Church or chapel|
place_of_worship|Place of worship|
synagogue|Synagogue|
mosque|Mosque|
buddhist|Buddhist temple|
hindu|Hindu temple|
shinto|Shinto shrine|
wayside_cross|Wayside cross|
wayside_shrine|Wayside shrine|
cross|Cross|
memorial|Memorial|
memorial_war|War memorial|
memorial_statue|Statue|
memorial_stone|Memorial stone|
memorial_plaque|Memorial plaque|
memorial_stolperstein|Stumbling stone|A brass stone for a victim of the Nazis, in front of their last home.
stone_historic|Historic stone|
boundary_stone|Boundary stone|
artwork|Artwork|
adit_disused|Old mine entrance|Can collapse or have bad air. Stay out.
bunker_disused|Old bunker|
cinema|Cinema|
theatre|Theatre|
library|Library|
public_bookcase|Public bookcase|Take a book, leave a book.''',
'Sport and play': '''
climbing|Climbing|
climbing_adventure|Climbing park|
swimming|Swimming|
water_park|Water park|
beach_resort|Beach|
public_bath|Public bath|
cliff_diving|Cliff diving|
free_flying|Paragliding or hang gliding|A place to take off or land. Keep the field clear.
slipway|Boat ramp|
playground|Playground|
playground_private|Private playground|
sports_centre|Sports centre|
stadium|Stadium|
soccer|Football|
tennis|Tennis|
golf|Golf|Watch out for balls and stay on the path.
miniature_golf|Minigolf|
skateboard|Skate park|
roller_skating|Roller skating|
shooting|Shooting range|Stay on the path and follow the signs.''',
'Buildings and other': '''
hunting_stand|Hunting stand|A raised seat for hunters. Do not climb it. Be easy to see in the hunting season.
farmyard|Farm|
townhall|Town hall|
school|School|
kindergarten|Nursery school|
university|University|
embassy|Embassy|
mast|Radio or phone mast|Tall, so you can often use it to find out where you are.
tower_communication=mast
water_tower|Water tower|Stands out from far away.
pylon|Power line|An orange line with pylons. It crosses the land in a straight line, so it is good to check where you are.
power_plant|Power plant|Tall chimneys or cooling towers.
observatory|Observatory|
power_wind|Wind turbine|In winter, ice can fall from the blades.
power_water|Hydropower plant|Water below it can rise suddenly.
power_gas|Gas power plant|
power_coal|Coal power plant|
power_nuclear|Nuclear power plant|
water_works|Water works|
wastewater_plant|Sewage plant|
weir|Weir|A small dam in a river. The water below it is dangerous.
adit|Mine entrance|Stay out.
bunker|Bunker|
petroleum_well|Oil well|''',
}
# Small versions for further away, and symbols drawn without a picture file.
SAME = {'hospital_lz': 'hospital', 'alpine_hut_lz': 'alpine_hut', 'pt_rail_lz': 'pt_rail', 'camp_site_lz': 'camp_site'}
SKIP = {'city', 'city_2', 'city_4', 'oneway', 'oneway_rev'}
EXTRA = [('On the trail', 'sign', 'Trail sign', 'The mark of a hiking route. You find the same one painted on trees, stones or posts. Follow it to stay on that route.', 15, 'elv-waymarks', 'n', [['osmc', 'osmc_yes']], 'wmfg_red_bar'),
         ('On the trail', 'junction', 'Numbered junction', 'Part of a walking network. Go from number to number and make your own route.', 14, 'elv-h_routes', 'n', [['hike_node', '*']], ''),
         ('Water and shelter', 'spring', 'Spring', 'Water from the ground. It can be dry, and treat it before you drink it.', 14, '', 'a', [['natural', 'spring']], 's_spring')]

# Drawn by the app itself from tall.bin, so no rule of the style leads to them.
TALL = [('Buildings and other', i, n, a, 11, 'lm-tall', 'n', [['app', i]], 's_' + i) for i, n, a in (
    ('tower', 'Tower', 'Old or new, and often visible from far away.'), ('chimney', 'Chimney', 'The number below it is its height.'), ('cooling_tower', 'Cooling tower', 'Wide, often with a white plume you can see from far away.'))]
EXTRA += TALL

root = pathlib.Path(__file__).parent.parent; z = zipfile.ZipFile(root / 'app/src/main/assets/style.zip'); ns = '{http://mapsforge.org/renderTheme}'
info, order = {}, []
for group, lines in TEXT.items():
    for l in lines.strip().split('\n'):
        if '=' in l and '|' not in l: a, b = l.split('='); SAME[a] = b; continue
        i, name, about = l.split('|'); assert i not in info, i; info[i] = dict(id=i, icon=f's_{i}.svg', name=name, about=about, group=group); order.append(i)
for group, i, name, about, low, layer, kind, when, icon in EXTRA: info[i] = dict(id=i, icon=icon + '.svg' if icon else '', name=name, about=about, group=group); order.append(i)

# Layers the app has a switch for, see MapLayer in Prefs.kt. Others that are off never show, so explaining them would only confuse.
APP = {'elv-h_routes', 'elv-h_s_routes', 'elv-waymarks', 'elv-emergency-h', 'elv-road_surfaces-h', 'elv-pubtrans-h', 'elv-restaurants-h', 'elv-shops-h', 'elv-tourism-h', 'elv-car-h', 'elv-sports-h', 'lm-power', 'lm-buildings', 'lm-tall'}
def read(name, file, extra):
    """Every rule of a style that ends in a symbol, with its conditions."""
    x = ET.fromstring(z.read(file)); layers = {l.get('id'): l for l in x.iter(ns + 'layer')}; style = layers['elv-hiking']; cats = {c.get('id'): '' for c in style.findall(ns + 'cat')}; switch = {}
    for o in style.findall(ns + 'overlay'):
        l = layers[o.get('id')]; switch[o.get('id')] = l.get('enabled') == 'true'
        for c in l.findall(ns + 'cat'): cats.setdefault(c.get('id'), o.get('id'))
    rules, keys = [], {}
    def walk(e, low, layer, conds, kind):
        low = max(low, int(e.get('zoom-min') or 0)); c = e.get('cat')
        if c:
            if c not in cats: return
            layer = cats[c] or layer
        if e.tag == ns + 'rule':
            if e.get('k') != '*' or e.get('v') != '*': conds = conds + [[e.get('k'), e.get('v')]]
            if e.get('e') != 'any': kind = e.get('e')[0]
        if e.tag in (ns + 'symbol', ns + 'lineSymbol') and '/s_' in (e.get('src') or ''):
            i = e.get('src').split('/s_')[-1][:-4]; line = e.tag == ns + 'lineSymbol'
            if i not in SKIP:
                i = SAME.get(i, i); assert i in info, f'no meaning for {i}'; key = json.dumps([i, layer, conds, line])
                if key not in keys: keys[key] = len(rules); rules.append(dict(style=name, id=i, zoom=low, layer=layer, kind='l' if line else (kind if kind in 'nw' else 'a'), when=conds, far=e.get('src').endswith('_lz.svg')))
                else: rules[keys[key]]['zoom'] = min(rules[keys[key]]['zoom'], low)
        for k in e: walk(k, low, layer, conds, kind)
    walk(x, 0, '', [], 'a')
    for group, i, _, _, low, layer, kind, when, _ in EXTRA:
        if i in extra: rules.append(dict(style=name, id=i, zoom=low, layer=layer, kind=kind, when=when))
    rules = [r for r in rules if not r['layer'] or r['layer'] in APP or switch[r['layer']]]
    # The small ones for further away do not tell the kinds of hut apart, so the exact ones are tried first.
    return [{k: v for k, v in r.items() if k != 'far'} for r in sorted(rules, key=lambda r: r.get('far', False))]
rules = read('CALM', 'Elevate.xml', {'sign', 'junction', 'spring', 'tower', 'chimney', 'cooling_tower'}) + read('LANDMARKS', 'Landmarks.xml', {'junction', 'spring', 'tower', 'chimney', 'cooling_tower'}); seen = {r['id'] for r in rules}
print('never shown:', [i for i in info if i not in seen])
files = {n.split('/')[-1] for n in z.namelist()}; assert all(not v['icon'] or v['icon'] in files for v in info.values())

def mark(text):
    """Puts comments around everything that belongs to a symbol, so StyleFilter.kt can leave it out. A name goes with its symbol."""
    text = re.sub(r'<!--(?:\{[\w-]+|\})-->', '', text); out, at, rules, last = [], 0, [], {}; whole = None
    def put(i, a, b): nonlocal at; out.append(text[at:a] + '<!--{' + i + '-->' + text[a:b] + '<!--}-->'); at = b
    attr = lambda t, k: (re.search(r'[\s]' + k + r'="([^"]*)"', t) or [0, ''])[1]
    for m in re.finditer(r'<!--.*?-->|<(/?)(rule|symbol|lineSymbol|caption)\b[^>]*>', text, re.S):
        t, end, tag = m[0], m[1], m[2]
        if not tag: continue
        if tag == 'rule':
            if end:
                rules.pop()
                if whole and len(rules) == whole[2]: put(whole[0], whole[1], m.end()); whole = None
            else:
                k, v = attr(t, 'k'), attr(t, 'v'); i = 'junction' if k == 'hike_node' else 'spring' if (k, v) == ('natural', 'spring') else 'pylon' if (k, v) == ('power', 'line') else None
                if i and not whole: whole = i, m.start(), len(rules)
                assert not t.endswith('/>'); rules.append(None)
            continue
        assert t.endswith('/>'), t
        if tag == 'caption':
            # By the name of the symbol it belongs to, or else the symbol drawn by the same place.
            s = attr(t, 'symbol-id'); i = (last.get(s) or (s[2:] if s[2:] in info else None)) if s else next((r for r in reversed(rules) if r), None)
        else:
            f = attr(t, 'src').split('/')[-1][:-4]; i = f[2:] if f.startswith('s_') else 'sign' if f.startswith('wm') else None; i = SAME.get(i, i); i = i if i in info else None
            rules[-1] = i; last[attr(t, 'id')] = i
        if i and not whole: put(i, m.start(), m.end())
    assert not rules and not whole; return ''.join(out) + text[at:]
path = root / 'app/src/main/assets/style.zip'; data = {n: z.read(n) for n in z.namelist()}; z.close()
for f in ('Elevate.xml', 'Landmarks.xml'): data[f] = mark(data[f].decode('utf8')).encode('utf8'); ET.fromstring(data[f])
with zipfile.ZipFile(path, 'w', zipfile.ZIP_DEFLATED, compresslevel=9) as o:
    for n, b in data.items(): o.writestr(zipfile.ZipInfo(n, (2026, 1, 1, 0, 0, 0)), b, zipfile.ZIP_DEFLATED)
marked = {f: set(re.findall(rb'<!--\{([\w-]+)-->', data[f])) for f in ('Elevate.xml', 'Landmarks.xml')}
for name, f in (('CALM', 'Elevate.xml'), ('LANDMARKS', 'Landmarks.xml')): print(name, 'not marked:', sorted({r['id'] for r in rules if r['style'] == name} - {b.decode() for b in marked[f]}))
print('style.zip', path.stat().st_size)
groups = list(TEXT); order.sort(key=lambda i: groups.index(info[i]['group']))
out = root / 'app/src/main/assets/symbols.json'; out.write_text(json.dumps(dict(groups=groups, symbols=[info[i] for i in order if i in seen], rules=rules), ensure_ascii=False, separators=(',', ':')), encoding='utf8')
print(len(seen), 'symbols', len(rules), 'rules', out.stat().st_size, 'bytes')
