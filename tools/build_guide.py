"""Writes the offline guide and the packing lists to app/src/main/assets/guide.json. Usage: python tools/build_guide.py
Every safety fact here was checked against the sources listed with it. Keep it that way: no source, no fact."""
import json, pathlib

N, R, A = 'NEW', 'REGULAR', 'ALPINE'
ALL = [N, R, A]
DAV = 'https://www.alpenverein.de/artikel/'
S = {
    'notruf': ('German Alpine Club (DAV): calling for help', DAV + 'wie-funktioniert-das-notruf_29889ad0-4363-4b8f-b52e-a5d0fecd7168'),
    'firstaid': ('DAV: first aid in the mountains', DAV + 'erste-hilfe-am-berg_0f4ad5b5-ef8b-460b-883f-ec3f13dcf2ed'),
    'rega': ('Swiss air rescue (Rega): calling a helicopter', 'https://www.rega.ch/en/our-missions/this-is-how-we-help-you/calling-out-a-rescue-helicopter'),
    '112': ('European Commission: 112', 'https://digital-strategy.ec.europa.eu/en/policies/112'),
    '112r': ('European Commission: 2024 report on 112', 'https://digital-strategy.ec.europa.eu/en/library/2024-report-implementation-eu-emergency-number-112'),
    'at': ('Austrian government: mountain accidents', 'https://www.oesterreich.gv.at/de/themen/notfaelle_unfaelle_und_kriminalitaet/katastrophenfaelle/1/Seite.29500327'),
    'sac': ('Swiss Alpine Club: hiking scale, 2023', 'https://www.sac-cas.ch/fileadmin/Ausbildung_und_Sicherheit/Tourenplanung/Alpinmerkbl%C3%A4tter/20230601_SAC-Wanderskala_D.pdf'),
    'storm': ('DAV: storms in the mountains', DAV + 'unwetter-im-gebirge_abf33f74-f927-48ab-975d-d297b38332cd'),
    'nws': ('US National Weather Service: lightning outdoors', 'https://www.weather.gov/safety/lightning-outdoors'),
    'cold': ('NHS: hypothermia', 'https://www.nhs.uk/conditions/hypothermia/'),
    'niosh': ('CDC/NIOSH: cold-related illness', 'https://www.cdc.gov/niosh/docs/wp-solutions/2019-113/pdfs/2019-113.pdf'),
    'heat': ('NHS: heat exhaustion and heatstroke', 'https://www.nhs.uk/conditions/heat-exhaustion-heatstroke/'),
    'uiaa': ('UIAA Medical Commission: altitude illness', 'https://theuiaa.org/documents/mountainmedicine/English_UIAA_MedCom_Rec_No_2_AMS_HAPE_HACE_2012_V3.3.pdf'),
    'cdcalt': ('CDC Yellow Book: high altitude', 'https://www.cdc.gov/yellow-book/hcp/environmental-hazards-risks/high-altitude-travel-and-altitude-illness.html'),
    'eaws': ('European avalanche warning services: danger scale', 'https://www.avalanches.org/standards/avalanche-danger-scale/'),
    'slf': ('SLF: tips on avalanche prevention', 'https://www.slf.ch/en/news/caution-avalanches-tips-on-avalanche-prevention/'),
    'cdcwater': ('CDC: water treatment when hiking', 'https://www.cdc.gov/drinking-water/prevention/water-treatment-hiking-camping-traveling.html'),
    'canyon': ('US National Park Service: Grand Canyon hiking', 'https://www.nps.gov/grca/planyourvisit/hiking-faq.htm'),
    'plan': ('DAV: planning a mountain hike', DAV + 'tourenplanung-so-planst-du-deine-bergwanderung_33b4c02b-bb81-492e-be09-8213b2d00649'),
    'winter': ('DAV: winter hiking', DAV + 'notlagen-winterwandern-vermeiden_a69ac628-8eec-4b27-a78c-6148d8106233'),
    'packing': ('DAV Munich & Oberland: packing a rucksack', 'https://www.alpenverein-muenchen-oberland.de/dav-ausruestungsverleih-in-muenchen/dav-packlisten/rucksack-packen'),
    'lyme': ('NHS: Lyme disease', 'https://www.nhs.uk/conditions/lyme-disease/'),
    'tbe': ('CDC Yellow Book: tick-borne encephalitis', 'https://www.cdc.gov/yellow-book/hcp/travel-associated-infections-diseases/tick-borne-encephalitis.html'),
    'ferrata': ('DAV: via ferrata recommendations', DAV + 'klettersteiggehen-10-dav-empfehlungen_ef5330a6-0bc9-4c41-bdb0-6bc0ee14868a'),
    'ferratag': ('DAV: via ferrata grades', DAV + 'schwierigkeitsgrade-am-klettersteig_56640cbb-4093-4195-9491-ec2eeb49c1b6'),
    'ferratan': ('DAV: the standard for via ferrata sets', DAV + 'neue-norm-fur-klettersteigsets_581397a2-9dad-40c4-aaa6-e9180216a41e'),
    'sacalp': ('Swiss Alpine Club: alpine scale, 2012', 'https://www.baspo.admin.ch/dam/de/sd-web/YhLVmNstbpKs/sac-berg-und-hochtourenskala_DE.pdf'),
    'glacier': ('DAV: glacier and summit tours', DAV + 'hochtouren-10-dav-empfehlungen_1f8ba779-b92f-436b-a717-9490a248a45a'),
    'fs': ('US Forest Service: if you get lost', 'https://www.fs.usda.gov/visit/know-before-you-go/if-you-get-lost'),
    'hike': ('DAV: mountain hiking recommendations', DAV + 'bergwandern-10-dav-empfehlungen_e09a9e41-9785-4aa2-94fb-a2a8f960909b'),
    'lnt': ('US National Park Service: Leave No Trace', 'https://www.nps.gov/articles/leave-no-trace-seven-principles.htm'),
    'cows': ('Austrian ministry: safe among grazing cattle', 'https://www.bmluk.gv.at/dam/jcr:6621df7b-14ce-45cb-95fd-2d00498e5fce/Folder_Sichere%20Almen_DE_2026_BF.pdf'),
    'yellow': ('US National Park Service: wildlife distance', 'https://www.nps.gov/yell/planyourvisit/safety.htm'),
    'ten': ('US National Park Service: ten essentials', 'https://www.nps.gov/articles/10essentials.htm'),
    'sacpack': ('Swiss Alpine Club: hiking equipment list', 'https://www.sac-cas.ch/en/equipment-list-hiking/'),
    'blisters': ('NHS: blisters', 'https://www.nhs.uk/conditions/blisters/'),
    'npshike': ('US National Park Service: hiking safety', 'https://www.nps.gov/articles/hiking-safety.htm'),
    'bears': ('US National Park Service: food storage', 'https://www.nps.gov/articles/bearsafetyfood.htm'),
    'davtent': ('DAV: tents', DAV + 'materialkunde-zelte_db3688e7-4b3a-4e16-80f4-ad0b37b5577f'),
    'davhut': ('DAV: packing for a hut', DAV + 'packliste-fur-die-huttenubernachtung_cd3016db-6a2d-44c0-a5d5-90a750eaa056'),
}
HELP, BEFORE, TRAIL, HIGH = 'If something goes wrong', 'Before you go', 'On the trail', 'Snow, rock and altitude'
# The short version of each page: two to four lines someone can read while standing at the car park.
KEYS = {
 'emergency': ['Turn flight mode off and call 112, or the local number.', 'Read out the position on the SOS page.', 'No signal at all? Give 6 whistles or flashes in a minute, wait a minute, repeat.'],
 'lost': ['Stop. Do not hurry on.', 'Look at the blue route and your own orange line on the map.', 'Not sure, hurt or getting dark? Stay, keep warm and call for help.'],
 'lightning': ['Off summits, ridges, via ferratas and cables now.', 'Best shelter: a building or a closed car, not a tent.', 'Wait 30 minutes after the last thunder.'],
 'cold': ['Out of the wind, wet clothes off, dry ones on.', 'Shivering has stopped, or very drowsy? Call for help at once.', 'No alcohol, no rubbing, no hot bath.'],
 'heat': ['Into the shade, extra clothes off, drink.', 'Wet the skin and fan it.', 'Not better in 30 minutes, or confused? Call for help.'],
 'first': ['Pick an easy T1 trail of two or three hours.', 'Download the map and check the weather at home.', 'Tell someone where you go and when you will be back.'],
 'choose': ['Look at the climb and the T level, not only the distance.', 'Be done well before dark.', 'The slowest person sets the pace.'],
 'grades': ['T1 is for everyone. T2 needs walking boots.', 'From T3 you need a sure foot and no fear of heights.', 'T4 and up is for people with alpine experience.'],
 'pack': ['Heavy things close to your back, at shoulder height.', 'Light things such as your sleeping bag at the bottom.', 'New to this? Stay under 20% of your body weight.'],
 'water': ['Plan half a litre per hour, more in the heat.', 'Eat something salty too.', 'Treat water from streams before you drink it.'],
 'phone': ['Download maps at home and test them in flight mode.', 'Use flight mode and battery saver on the way.', 'Bring a power bank and its cable.'],
 'navigate': ['Blue is your route, orange is where you walked.', 'The phone buzzes when you leave the route.', 'Check the map at every junction too.'],
 'feet': ['Wool or synthetic socks, and a dry spare pair.', 'Cover a sore spot before it becomes a blister.', 'Keep one set of clothes dry for the night.'],
 'nature': ['Take everything home, paper too.', 'Stay on the path and make no fire where it is not allowed.', 'Keep well away from cows with calves.'],
 'ticks': ['Check your skin after every walk.', 'Pull a tick out slowly, close to the skin.', 'A round rash or flu-like signs later? See a doctor.'],
 'sleep': ['Check first where you may sleep. Rules differ by country.', 'Book huts, and many bivouac zones too.', 'Check in time if there is water.'],
 'altitude': ['Above 2,500 m, go up slowly: 300 to 500 m more per night.', 'Headache or feeling sick? Do not go higher.', 'Staggering, confused or breathless at rest? Go down now.'],
 'avalanche': ['Read the avalanche bulletin first.', 'Level 3 is already dangerous.', 'No training? Stay on open, secured routes or take a guide.'],
 'ferrata': ['Harness, via ferrata set and helmet, always.', 'One person between two anchors.', 'Never start when a storm is possible.'],
 'glacier': ['Go roped up, and learn crevasse rescue on a course first.', 'The map does not show crevasses.', 'Never follow a planned line across the ice blindly.'],
}
# What to read first, in this order.
START = {'NEW': ['first', 'choose', 'grades', 'pack', 'feet', 'water', 'navigate'], 'REGULAR': ['sleep', 'pack', 'feet', 'phone', 'water', 'altitude'], 'ALPINE': ['glacier', 'ferrata', 'avalanche', 'altitude', 'grades']}
articles = []
def art(id, group, title, intro, levels, sources, *parts):
    articles.append(dict(id=id, group=group, title=title, intro=intro, levels=levels, urgent=group == HELP, keys=KEYS[id],
        parts=[dict(title=t, points=p) for t, p in parts], sources=[dict(title=S[k][0], url=S[k][1]) for k in sources]))

art('emergency', HELP, 'Call for help', 'What to do, what to say, and how to signal without a phone.', ALL, ['notruf', 'firstaid', 'rega', '112', '112r', 'at'],
 ('Call', ['Turn flight mode off first. The SOS page shows your position and opens the dialler.',
   '112 is free everywhere in the EU, and some other countries such as Switzerland use it too.',
   'Outside Europe, many mobile networks pass 112 on to the local number, but not all. Save the local number before you go.',
   'No bars? Try anyway: a 112 call can use any network in reach, not only your own. With no network at all, move to find signal if that is safe.',
   'Do not count on calling without a SIM or on texting 112. Both depend on the country.']),
 ('Say', ['Where you are: read out the numbers on the SOS page, then describe the place, such as the trail, hut or summit.',
   'Your phone number, in case the call drops.', 'What happened, how many people, and which injuries.',
   'The weather, how far you can see, the wind, and cables or other obstacles nearby.',
   'Let them end the call. Then keep the phone on and the line free.',
   'Some phones send your position by themselves during an emergency call. Do not rely on it.']),
 ('Signal without a phone', ['Give 6 signals in one minute, one every 10 seconds: whistle, shout or flash a light.', 'Wait one minute, then repeat.', 'The answer is 3 signals in a minute.']),
 ('When a helicopter comes', ['Yes, we need help: hold both arms up, so your body makes a Y.', 'No, we do not need help: one arm up and the other down, in one slanted line.',
   'It needs a flat space of about 25 by 25 m without loose things. Kneel, keep looking at the pilot, and only walk up when the rotor has stopped.']))
art('lost', HELP, 'Lost or off the trail', 'Stop first. Most of the danger comes from hurrying on.', ALL, ['fs', 'hike'],
 ('Stop, think, observe, plan', ['Stop and stay calm. Drink, eat and put on a warm layer.', 'Look at the map in this app. The blue line is your route, the dot is you, and the orange line is where you walked.',
   'If you only just left the trail and the way back is clear and safe, go back to the last point you were sure of.', 'If you record, tap your route on the map and choose "Go back the way I came".']),
 ('Stay where you are if', ['you are unsure, hurt or worn out, or it is getting dark. Then call for help, keep warm and be easy to see.']),
 ('Avoid', ['Do not follow a stream downhill to find a way out. It can lead you into very dangerous ground.', 'Do not split up the group.']))
art('lightning', HELP, 'Thunderstorm', 'If you hear thunder, you are in danger. Act at once.', ALL, ['storm', 'nws'],
 ('How far away is it?', ['Count the seconds from flash to thunder and divide by three. That is the distance in kilometres.', 'At 10 seconds it is about 3 km away: take shelter at once.']),
 ('Go', ['Leave summits, ridges, via ferratas and cables immediately.', 'A building or a closed car is best. A tent does not protect you.', 'In a forest, stay among the lower trees and away from single trees and the edge.',
   'Keep away from water, fences and cables.']),
 ('If you cannot get away', ['No place outdoors is safe, but some are worse than others.', 'Put poles, ice axe and crampons well away from you, and spread the group out.', 'In a cave, keep at least 1.5 m from the walls. Avoid hollows under boulders.',
   'As a last resort, crouch with your feet together on a dry pack. Never lie flat.']),
 ('Then', ['Wait 30 minutes after the last thunder before you go on.']))
art('cold', HELP, 'Too cold', 'Wind and wet clothes can cool you dangerously, even above freezing.', ALL, ['cold', 'niosh'],
 ('First signs', ['Shivering, tiredness, clumsy hands, confusion, slurred speech, and cold, pale skin.']),
 ('Life-threatening', ['Shivering stops, breathing and pulse slow down, or the person passes out. Call for help at once.']),
 ('Do', ['Call for help and get out of the wind.', 'Swap wet clothes for dry ones. Insulate the person, also from the ground, and cover the head.', 'If fully awake, give a warm sweet drink and food.', 'Move them gently and keep them lying flat.']),
 ('Do not', ['Do not give alcohol, rub arms or legs, or use a hot bath.', 'Do not put anything hot directly on the skin.']))
art('heat', HELP, 'Too hot', 'Heat exhaustion can turn into heatstroke, which is an emergency.', ALL, ['heat'],
 ('Signs', ['Tired, dizzy, headache, feeling sick, heavy sweating, pale clammy skin, cramps and thirst.']),
 ('Do', ['Go to a cool place and take off extra clothing.', 'Drink water or a sports drink. Wet the skin and fan it.', 'Stay with the person.']),
 ('Call for help if', ['it is not better after 30 minutes.', 'the person is confused, clumsy, breathing fast, very hot, having a seizure or not responding. Keep cooling them while you wait.']))
art('first', BEFORE, 'Your first hike', 'Five steps, and you are ready.', [N], ['hike', 'plan', 'ten'],
 ('1. Pick something short', ['Choose an easy trail, T1, of two or three hours. You can always go further next time.', 'In Routes, plan one yourself or import a GPX file.']),
 ('2. Get the map at home', ['In Prepare, open Offline maps and download your area on Wi-Fi. After that it works without signal.']),
 ('3. Check the weather', ['Get the forecast in Prepare while you have internet. If it warns of storms, choose another day.']),
 ('4. Pack', ['Water, food, a warm layer, a rain jacket, a light, a small first aid kit and a charged phone. The packing list helps you tick them off.', 'Wear shoes with grip that you have walked in before.']),
 ('5. Tell someone', ['Tell someone where you go and when you will be back.', 'On the way, turn around whenever it feels wrong. The trail will still be there.']))
art('choose', BEFORE, 'Choose a route that fits', 'Distance alone says little. Climbing and difficulty matter more.', [N, R], ['plan', 'sac', 'winter'],
 ('How long will it take?', ['An alpine club rule of thumb: 4 km on the flat, 300 m up or 500 m down each take an hour.', 'Work out the time for distance and the time for height. Take the larger one plus half of the smaller one.',
   'This app does that sum for you and adds about a quarter for breaks. Set your own speed in Settings.']),
 ('Daylight', ['Plan to be done well before dark, with extra time in autumn, winter and snow.', 'Choose a time to turn around before you start, and keep to it however close the top is.', 'Always carry a light.']),
 ('The group', ['The slowest person sets the pace and the least experienced one sets the difficulty.']))
art('grades', BEFORE, 'Trail difficulty, T1 to T6', 'The Swiss hiking scale, used on this map. It assumes dry trails without snow.', ALL, ['sac'],
 ('For most walkers', ['T1: a well-made path that is easy to find. No special skills needed.', 'T2: a continuous path, steep in places, where a fall is possible. You need steady feet and basic map reading.',
   'T3: steep, and the path is not always visible. Exposed parts may have ropes or chains, and you may need your hands for balance. Some mountain experience needed.']),
 ('For alpine walkers', ['T4: often no path, rough steep ground and single easy climbing moves. You are used to big drops and find your own way. Turning back can be hard in bad weather.',
   'T5: easy climbing, steep snow and long stretches where you must not fall.', 'T6: mostly no path, longer climbing and very exposed. A rope can rarely protect you.']),
 ('Signs in Switzerland', ['Yellow is mostly T1 and T2, white-red-white mostly T2 and T3, and white-blue-white mostly T4 and T5. Real trails can differ.']),
 ('Good to know', ['Many paths have no grade in the map data. No warning does not mean easy.', 'The harder and rougher the route, the more you need high, stable boots with a stiff sole.']))
art('pack', BEFORE, 'Pack your bag', 'What to take, where it goes and how heavy it may be.', ALL, ['packing', 'ten', 'sacpack'],
 ('Where things go', ['Heavy things such as food, water and stove: close to your back, at about shoulder height. That keeps you steady.', 'Light things such as a sleeping bag or down jacket: at the bottom.',
   'What you need on the way, such as your jacket, water and first aid kit: on top or in the lid.']),
 ('Weight', ['For a day or a hut trip, go as light as you can.', 'For a trek, stay under 20 to 25% of your body weight. If you are new, aim for 20% or less.']),
 ('Always with you', ['Something to find your way, sun protection, warm and rain layers, a light, first aid with a rescue blanket, a knife, a way to make fire, extra food, water and an emergency shelter.']))
art('feet', BEFORE, 'Feet, clothes and a dry night', 'Small things that make a long trek a good one.', ALL, ['blisters', 'npshike', 'niosh', 'davtent'],
 ('No blisters', ['Wear shoes you have walked in before.', 'Thick socks of wool, such as merino, or a synthetic that moves sweat away work best. Change them when they get wet.',
   'Feel something rub? Stop and cover it with a plaster straight away.', 'Do not pop a blister. Cover it with a soft plaster or padded dressing.', 'On a long break, take your shoes off and let your feet dry.']),
 ('Clothes', ['Put on a layer before you get cold and take one off before you sweat.', 'Change out of wet clothes at camp. Keep one dry set only for the night, with a hat if it gets cold.']),
 ('In a tent', ['Water from your breath collects on the inside of a tent. Open the vents and keep your sleeping bag off the walls.', 'Keep your bag, shoes and clothes under cover at night, as dew makes everything outside wet.']))
art('water', BEFORE, 'Water', 'How much to take, and how to make it safe.', ALL, ['canyon', 'cdcwater'],
 ('How much', ['Plan about half a litre per hour, and up to a litre per hour in heat or on hard climbs.', 'Do not force down more than about a litre per hour, and eat something salty too. Too much plain water is dangerous.']),
 ('Making it safe', ['Bring clear water to a rolling boil for 1 minute, or 3 minutes above 2,000 m.', 'A filter of 0.3 micron or smaller removes bacteria and parasites, but not viruses.', 'Chlorine and iodine are weak against parasites. UV light needs clear water.', 'None of these remove chemicals.']),
 ('On the map', ['Downloaded maps show springs and drinking water. They can be dry or wrongly mapped, so do not depend on a single one.']))
art('phone', BEFORE, 'Make your phone last', 'GPS needs no signal. Searching for signal is what drains a phone in the mountains.', ALL, [],
 ('At home', ['Download the map and trail data, then test them in flight mode.', 'Open Prepare and fix everything in red.', 'Charge to 100% and pack a power bank with its cable.']),
 ('On the way', ['Turn on flight mode and battery saver. GPS and recording keep working on nearly all phones, so test yours first.', 'Use the dark map with the moon button, and put the phone away between checks. The screen uses the most power.',
   'On long treks, set GPS to "Long life" in Settings.', 'In the cold, carry the phone close to your body.']),
 ('Remember', ['Turn flight mode off to call for help.', 'A phone can break, get wet or run empty. On serious routes, also carry a paper map and a compass.']))
art('navigate', TRAIL, 'Find your way with this app', 'What you see on the map and what it does by itself.', [N, R], [],
 ('On the map', ['Blue line: the route you follow. Orange line: where you walked. Orange dot: you, with an arrow for the way the phone points.', 'A grey dot is an old position. Wait for a new one under open sky.',
   'Tap a symbol or a trail to see what it is. All symbols are under the map button, in Map symbols.', 'Tap the target button to go back to your position. Hold a finger on any place to plan a route there.']),
 ('While you follow a route', ['The top card shows what is left and when you will arrive, with breaks.', 'The phone buzzes when you leave the route, also with the screen off. That can take a minute or more, so look at the map at each junction too.']),
 ('Recording', ['Start recording when you leave. It is saved as you go, so a crash or an empty battery does not lose your trek.', 'Afterwards you find it under Routes, ready to share or upload.']))
art('nature', TRAIL, 'Nature, animals and cattle', 'Leave the place as you found it.', ALL, ['lnt', 'cows', 'yellow'],
 ('Leave no trace', ['Take all rubbish home, paper too.', 'No toilet? Go at least 60 m from water, camp and trail. Dig a hole 15 to 20 cm deep and cover it.', 'Stay on the path. Make fires only where that is allowed.']),
 ('Wild animals', ['Watch from a distance. Never feed or follow them. Local distance rules come first.']),
 ('Cows', ['Keep well away, stay calm and on the path, and never touch a calf.', 'If they come closer, do not turn your back. Move aside slowly.', 'Keep a dog on a short lead. If an attack looks likely, let the dog go at once.']))
art('ticks', TRAIL, 'Ticks', 'Check your skin after every walk through grass or forest.', ALL, ['lyme', 'tbe'],
 ('Remove it', ['Grip it close to the skin with fine tweezers or a tick tool. Pull up slowly without squeezing, then clean the bite.']),
 ('See a doctor if', ['a round or oval rash appears, usually after 1 to 4 weeks but up to 3 months later.', 'you get flu-like symptoms. Not everyone gets a rash, and it is harder to see on darker skin.']),
 ('Before you travel', ['In parts of Europe and Asia ticks can carry encephalitis. There is a vaccine, so ask a doctor before you hike there.']))
art('sleep', TRAIL, 'Nights out', 'Huts, shelters, bivouac zones and tents.', ALL, ['davhut', 'bears'],
 ('Find a place', ['The map shows bivouac places, shelters and huts in green, blue and brown. Tap one for details or a route.', 'They come from OpenStreetMap. Check that a place still exists, is open and needs no booking.']),
 ('Know the rules', ['Each country, and often each park, has its own camping rules. Open Camping rules for a summary with sources.', 'Local signs and fire bans always come first.']),
 ('In a hut', ['Book ahead. Bring a sleeping bag liner, which German Alpine Club huts require, plus cash, hut shoes and earplugs.']),
 ('Food and water on a trek', ['Plan to pass a village or shop every few days, so you carry less.', 'Look up beforehand what a campsite or bivouac has: water, a toilet, a fireplace. Some have nothing.',
   'Where bears live, lock up or hang food the way the park asks as soon as you arrive. Never keep it in your tent or bag.', 'Elsewhere, close food well, so mice and foxes leave it alone.']))
art('altitude', HIGH, 'Altitude sickness', 'It can hit anyone, however fit. The risk starts when you sleep at about 2,500 m, sometimes lower.', ALL, ['uiaa', 'cdcalt'],
 ('Prevent it', ['Above 2,500 to 3,000 m, sleep no more than 300 to 500 m higher than the night before.', 'Add a second night at the same height every 2 to 4 days, or for every 1,000 m.']),
 ('First signs', ['Headache, no appetite, feeling sick, dizzy or tired.', 'Never go higher with these signs. Rest where you are, and go down if it gets worse or is not better within 24 hours.']),
 ('Emergency: go down now', ['Brain: staggering, confusion, odd behaviour, severe headache or drowsiness.', 'Lungs: out of breath at rest or with little effort, sudden weakness, a cough, bubbling breath, or bloody or foamy spit.', 'Go down at once, never alone, and call for help.']))
art('avalanche', HIGH, 'Snow and avalanches', 'A hiking map says nothing about snow. Read the avalanche bulletin before every winter trip.', ALL, ['eaws', 'slf'],
 ('The danger scale', ['1 low, 2 moderate, 3 considerable, 4 high, 5 very high.', 'Level 3 is not "average". It is forecast on about 30% of days but has about half of the avalanche deaths.']),
 ('Without training', ['Stay on open, secured routes or go with a guide. Take a course before you go further.']),
 ('With training', ['Everyone carries a transceiver, probe and shovel, and has practised with them.', 'You find the European warning services at avalanches.org.']))
art('ferrata', HIGH, 'Via ferrata', 'Climbing along a steel cable. Not a hiking trail.', [R, A], ['ferrata', 'ferratag', 'ferratan'],
 ('Grades', ['A easy, B moderate, C difficult, D very difficult, E extremely difficult, and F beyond that.', 'Some countries use K1 to K6 instead.']),
 ('Gear', ['A harness, a via ferrata set to EN 958:2017 and a climbing helmet. Gloves help.', 'Sets are tested for 40 to 120 kg. Outside that range you need an extra rope and someone who can belay you.']),
 ('Rules', ['Check each other at the start.', 'Only one person between two anchors.', 'Do not start if a storm is possible.', 'This app can route over a via ferrata at the harder levels. It warns you when it knows one is on your route.']))
art('glacier', HIGH, 'Alpine grades and glaciers', '"Easy" here means easy for mountaineers, not for hikers.', [A], ['sacalp', 'glacier'],
 ('Alpine grades', ['F: easy walking ground, simple snow slopes, hardly any crevasses.', 'PD: mostly walking, with short easy climbing, some steeper snow and few crevasses.', 'AD: belaying again and again, longer exposed climbing, steeper slopes and many crevasses.',
   'D: long climbing sections and very steep snow, with efficient rope work.', 'TD: sustained hard climbing on steep ground.', 'ED: big, committing faces with very steep to vertical ice.']),
 ('On a glacier', ['Travel roped up as a team. Learn crevasse rescue on a course first.', 'This map does not show crevasses, and glaciers change every year. Do not follow a planned line across the ice blindly.']))

packs = [
 dict(id='day', title='Every hike', detail='The basics, also for a short walk.', items=['Charged phone with the map downloaded|Test it in flight mode at home.', 'Power bank and cable', 'Water|Fill your bottles before you leave.', 'Food, and something extra', 'Warm layer', 'Rain jacket|Rain trousers too if it may rain for hours.',
   'Sun protection|Hat, sunglasses and sun cream.', 'Headlamp|With full batteries, also for a day trip.', 'First aid kit with rescue blanket|With blister plasters, a tick remover and your own medicines.', 'Spare walking socks|Change when your feet get wet.', 'Whistle|For the emergency signal.', 'Pocket knife', 'Lighter or matches', 'Money and ID', 'Shoes with good grip|Walked in before.', 'Comfortable backpack|About 20 to 30 litres for a day.', 'Camera|Optional. Photos and films with your phone cost battery.',
   'Paper map and compass|On serious routes, in case the phone fails.']),
 dict(id='hut', title='Hut to hut', detail='On top of the basics.', items=['Booking confirmed', 'Sleeping bag liner|Required in German Alpine Club huts.', 'Hut shoes', 'Cash|Many huts have no card reader.', 'Alpine club card', 'Earplugs', 'Toothbrush and small towel', 'Dry clothes for the evening', 'Rubbish bag|Take your waste back down.']),
 dict(id='tent', title='Bivouac or tent', detail='On top of the basics.', items=['Permission or booking for each night|See Camping rules.', 'Big backpack|50 litres or more for a few nights.', 'Tent or tarp', 'Pegs and something to drive them in|A stone often works, a light hammer is easier.', 'Sleeping bag|Warm enough for the coldest night in the forecast.', 'Sleeping mat|It insulates you from the ground.', 'Pillow|Inflatable, or a bag filled with clothes.', 'Dry clothes for the night|With a hat if it gets cold.', 'Stove and fuel', 'Pot, cup, cutlery and a lighter', 'Water treatment|A filter, tablets or fuel to boil.', 'Toothbrush, soap and small towel', 'Swimwear|Optional, for a lake or campsite.', 'Trowel and toilet paper', 'Rubbish bag', 'Food for each day, plus one spare|See Food ideas.']),
 dict(id='food', title='Food ideas', detail='Easy to carry and cook. Tick what you take.', items=['Wraps made at home|For the first day.', 'Bread with a spread or cheese', 'Porridge or muesli', 'Pasta or noodles that cook fast', 'Powdered soup|Light, warm and salty.', 'Tinned or ready meal|Heavy, so eat it first. Take the tin home.', 'Nuts, dried fruit and chocolate|For on the way.', 'Coffee, tea or hot chocolate']),
 dict(id='alpine', title='Alpine and glacier', detail='Only useful if you know how to use it.', items=['Training or a guide|Gear does not replace a course.', 'Helmet', 'Harness', 'Rope|Ask your guide or course which length.', 'Belay device', 'Crampons that fit your boots', 'Ice axe', 'Ice screw', 'Slings and locking carabiners', 'Regular carabiners and quickdraws|If there is climbing on the route.', 'Crevasse rescue kit', 'Via ferrata set, if there is one on the route', 'Stiff mountain boots', 'Gloves', 'Glacier glasses', 'Emergency shelter for the group']),
 dict(id='snow', title='Winter and snow', detail='On top of the basics.', items=['Avalanche bulletin read today', 'Transceiver, probe and shovel|For everyone, and practised.', 'Warm gloves and a spare pair', 'Hat and neck warmer', 'Extra insulating layer', 'Gaiters', 'Thermos with a warm drink', 'Snowshoes or spikes', 'Spare headlamp batteries|Days are short.']),
]
ids = [i.split('|')[0] for p in packs for i in p['items']]
assert all('|' not in p['title'] for p in packs) and len({a['id'] for a in articles}) == len(articles)
assert set(KEYS) == {a['id'] for a in articles} and all(i in KEYS for l in START.values() for i in l)
out = pathlib.Path(__file__).parent.parent / 'app/src/main/assets/guide.json'
out.write_text(json.dumps(dict(checked='December 2026', articles=articles, packs=packs, start=START), ensure_ascii=False, separators=(',', ':')), encoding='utf8')
print(len(articles), 'articles', sum(len(p['items']) for p in packs), 'items', out.stat().st_size, 'bytes')
