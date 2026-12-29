"""Merges researched camping rules into app/src/main/assets/laws.json. Usage: python build_laws.py <checked> <out> <in.json>...
Adds a position for each country's name on the world map, and refuses incomplete entries."""
import json, sys
AT = dict(BE=(50.6,4.6),NL=(52.3,5.6),LU=(49.75,6.1),FR=(46.6,2.5),DE=(51.1,10.3),CH=(46.8,8.2),AT=(47.6,14.1),LI=(47.15,9.55),IT=(43.0,12.5),ES=(40.2,-3.6),PT=(39.6,-8.0),AD=(42.55,1.58),
 GB=(53.0,-1.6),IE=(53.2,-8.0),IS=(65.0,-18.6),NO=(61.5,9.0),SE=(62.8,16.0),FI=(63.5,26.5),DK=(56.0,9.3),FO=(62.0,-6.9),SJ=(78.6,17.0),GL=(72.0,-40.0),
 PL=(52.1,19.4),CZ=(49.8,15.4),SK=(48.7,19.5),HU=(47.2,19.4),SI=(46.1,14.8),HR=(45.5,16.3),BA=(44.2,17.8),RS=(44.2,20.8),ME=(42.8,19.25),AL=(41.1,20.1),MK=(41.6,21.7),XK=(42.6,20.9),
 BG=(42.7,25.3),RO=(45.9,25.0),GR=(39.3,22.3),CY=(35.0,33.2),MT=(35.9,14.4),EE=(58.7,25.6),LV=(56.9,25.0),LT=(55.3,23.9),TR=(39.0,35.0),MD=(47.2,28.6),UA=(49.0,31.5),BY=(53.5,28.0),GE=(42.1,43.6),
 US=(39.5,-98.5),CA=(57.0,-105.0),MX=(23.8,-102.3),CR=(10.0,-84.2),PE=(-9.5,-75.5),BO=(-16.7,-64.7),EC=(-1.4,-78.4),CO=(4.0,-73.0),CL=(-30.0,-71.0),AR=(-35.0,-65.0),BR=(-10.5,-53.0),
 NZ=(-43.6,171.0),AU=(-25.5,134.0),JP=(36.5,138.5),KR=(36.4,127.9),TW=(23.7,121.0),NP=(28.3,84.0),IN=(22.5,79.0),BT=(27.4,90.4),PK=(29.8,69.0),KG=(41.4,74.6),KZ=(48.2,67.0),TJ=(38.6,71.0),
 UZ=(41.8,63.5),MN=(46.9,103.5),TH=(15.6,101.0),MA=(31.9,-6.5),ZA=(-29.5,24.0),NA=(-22.0,17.2),TZ=(-6.3,34.9),KE=(0.4,37.9),RE=(-21.1,55.5))
out, bad = [], []
for f in sys.argv[3:]:
    for c in json.load(open(f, encoding='utf8')):
        p = []
        if c['code'] not in AT: p.append('no position')
        if c['status'] not in ('allowed', 'limited', 'forbidden') or c['confidence'] not in ('high', 'medium', 'low'): p.append('status')
        if not 10 <= len(c['short']) <= 200: p.append('short')
        if not c['sources'] or not all(s['url'].startswith('http') and s['title'] for s in c['sources']): p.append('sources')
        if not c['can'] + c['cannot']: p.append('no rules')
        if p: bad.append((c['code'], p)); continue
        lat, lon = AT[c['code']]
        out.append(dict(code=c['code'], name=c['name'], lat=lat, lon=lon, status=c['status'], short=c['short'], can=c['can'], cannot=c['cannot'], note=c.get('note') or '', sources=[dict(title=s['title'], url=s['url']) for s in c['sources']], confidence=c['confidence']))
if bad: sys.exit(f'Fix these first: {bad}')
missing = set(AT) - {c['code'] for c in out}
json.dump(dict(checked=sys.argv[1], countries=out), open(sys.argv[2], 'w', encoding='utf8', newline='\n'), ensure_ascii=False, indent=1)
print(len(out), 'countries, missing:', sorted(missing))
