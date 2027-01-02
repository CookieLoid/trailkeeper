# How Trailkeeper works

Native Kotlin and Compose, about 7,900 lines, no native libraries, so one APK fits every phone.

| Folder | What it does |
|---|---|
| `core/` | Logic without Android code, covered by unit tests: GPX, route following, routing, track files, daylight, units, screen awareness |
| `data/` | Options, routes and tracks, map downloads, online map, weather, planner, and the data inside the app |
| `track/` | GPS, the running trek (`Session`) and the foreground service |
| `power/` | Screen dimming, compass and the optional face check |
| `ui/` | Screens. `MapSurface` owns the map view |
| `assets/lang/` | The Dutch, French and German texts |
| `tools/` | Scripts that make `spots.bin`, `tall.bin`, `landmarks.pack`, `places.bin`, `laws.json` and `guide.json`, and `lang.py`, which checks the translations |

## How the parts work together

    GPS chip -> LocationEngine -> Session -> TrackJournal (file), RouteFollower (progress), OffRouteDetector (alert)
                     |                |
                     v                v
                 screens          TrekService (keeps it alive, notification)

- **`LocationEngine`** is the only place that talks to GPS. Each user says how often it needs a reading (`setDemand`). The chip runs at the fastest rate
  asked for and stops when nobody asks.
- **`Session`** runs on the GPS thread and holds the recording and the route. The screens only read its state.
- **`TrekService`** exists only while you record or follow a route. After a crash, Android restarts it and `Session` reads the track file back.
- **`ScreenWatcher`** decides whether you are looking. That controls brightness, the screen's GPS demand, the compass and map drawing.
- **`Overview`** is the only map up to zoom 9: soft hills, borders, main roads and towns, all inside the app. No online squares and no downloaded map there.
- **`MapChoice`** picks one source for the whole screen closer in: your own maps when they fill it, otherwise the online map. Never both side by side. Your own map
  comes back when online squares stay away for four seconds.
- **`MapSurface`** draws, from bottom to top: world outline, overview, downloaded map or online map, kilometre grid, landmarks (online map only), towers, places to sleep, route, track, plan, you.
- **`MainActivity`** has five tabs (Map, Routes, Prepare, Guide, SOS) and a stack of pages on top (`Over`). Pages get everything through `LocalGo`.

## Where things sit, and why

- **Map** shows only what you need while walking. Weather, rules, map options and settings are one tap away in the menu.
- **Prepare** follows the order of a real trek: the trek, the phone, the battery. Offline maps are its first step.
- **SOS** is always one tap away, never dims by itself, and puts latitude and longitude first because they work offline.
- The answer on the welcome page sets a starting trail level and speed, and which guide pages come first. It never hides a warning.

## Keeping it light

- Nothing runs in the background without a trek. Following a route without recording pauses after 45 minutes without movement near it.
  A recording never pauses. The network callback, sensors and all screen loops (`WhileVisible`) stop when the app is not on screen.
- The map view is built once and kept. Drawn squares are saved on the phone, so an area you have seen is not drawn again.
- Layers hidden under a better map are not drawn. A GPS reading that would move the dot by less than a pixel is not drawn either.
- Relief downloads by itself for the maps you have, nearest area first, only while the app is open and on Wi-Fi unless you allow mobile data. It is
  halved to about 60 m detail, which costs a quarter of the storage and work.
- Files are read in the background and only again after they change. Memory for map pictures follows what the phone has.
- Tracks go to Android at every reading and are forced to storage every 30 seconds. A crash loses nothing, a dead battery at most that half minute.

## Decisions worth keeping

- OpenTopoMap runs on volunteer servers. Only squares on screen are fetched. Never add bulk downloading, and keep the credit visible.
- Online pictures end at zoom 17 and get blurry beyond it. So a downloaded map wins when it fills the screen (`ownFirst`), and elsewhere you cannot zoom in further than `Tiles.SHARPEST`.
- Speed of your own maps: `OwnMaps` reads one map per square where it can, `DiskTiles` shows a square before storing it (as JPEG, up to 1,500), relief is worked out once
  for all levels, and the zoom levels next to yours are made ready while the map rests (on a trek only the one above). New maps or relief only throw away the squares they
  change (`Drawn`). To measure: `adb shell setprop log.tag.TrailkeeperMap VERBOSE`.
- After a zoom, online squares appear together once they are all there. On a slow connection they show one by one after four seconds.
- The hills in the app (`relief/`) are too coarse from zoom 7 on. There `Slopes` fetches sharp ones for the screen, under the same rules as the online map, and keeps them.
  Without them, zoom 8 and 9 show no hills at all: a grey blur is worse than nothing.
- **Two looks** for downloaded maps, both in `style.zip`: `Elevate.xml` (calm, made by `build_style.py`) and `Landmarks.xml` (made by `build_landmarks.py`, our own rules with
  Elevate symbols in one ink colour). In the landmark look a thing keeps its colour at every zoom level and only more detail appears. After changing either, run
  `build_style.py`, then `build_landmarks.py`, then `build_symbols.py`. The overview and `world-landmarks.xml` use the same colours.
- **Paper and Garmin**: `Exporter` makes both from the downloaded maps, without internet. `Sheets.kt` divides an area or route over sheets or Garmin pictures, `MapPainter` draws
  map squares apart from the screen, and `Pdf` writes the file. Every square is laid on the UTM grid, so distances on paper are exact. Never use OpenTopoMap here: it forbids
  bulk downloads. `GarminMap` holds Garmin's limits: pictures of 1024 by 1024 dots, 100 on older devices and 500 on newer ones. Those numbers come from users and other map
  makers, as Garmin's own page could not be read. An inReach without a map screen gets the route as at most 200 points.
- Tapping a symbol: `WhatIs` reads the squares under the finger from the map file, and `Symbols` decides which symbol the style gives them. `symbols.json` is made by
  `tools/build_symbols.py`, which takes the conditions from the style, so run it after `build_style.py`. The meanings are ours and live in that script.
- **Symbol switches.** The builders put a mark around every drawn symbol in the style. `StyleFilter` leaves out what you turned off before the map engine reads the style, and `Switches` says what belongs to a
  symbol. Drawn symbols are kept per app version (`App.kt`), as the map engine reuses old pictures with the same name.
- **Landmarks on the online map.** `landmarks.pack` has almost three million places, made by `tools/build_marks.py` from Overpass lists. `MarkIndex` reads it straight from the app file and unpacks only the squares of one
  degree you look at, so it costs almost no memory. It must stay uncompressed (`noCompress`). Ask Overpass for one list at a time and wait when it says 429.
- **Search for a kind of place.** `Kinds` finds what you mean, in your language or English. `Nearby` first takes the worldwide lists and then reads your downloaded maps in rings around you, up to 25 km or 20 seconds.
- Pictures along a line, such as pylons, are repeated at a fixed distance on the screen and do not stand on real spots. So they are only there when zoomed out (13 and 14).
- **Privacy and security.** `PRIVACY.md` and `SECURITY.md` make promises about the code. Change them together with any new connection, permission or stored file.
- **Wiki.** The pages are in `docs/wiki/`. The wiki on GitHub is a copy, with `.md` taken out of the links between pages.
- `overview.bin` and `relief/` are made by `tools/build_overview.py` from Natural Earth. The colours of the overview, `world.xml` and `style.zip` belong together.
- A country map is empty in part of its rectangle. `MapCoverage` reads from the file's index where it really has something, also for the route check.
- The dark map has no relief: swapping light and dark would turn valleys into ridges. Both looks keep their own drawn squares.
- **Drawing a route.** `Plan` holds the points and every change as a pure function, `Planner` finds the paths and keeps undo steps and a draft that survives a restart. A point is on
  the map the moment you lift your finger; the path follows. Only stretches that change are worked out again. Where there is no path the line stays straight, dashed and orange, and the
  app says so: never hide that. `PlanTouch` in `MapSurface` decides between tapping, dragging a point, bending the line and moving the map.
- **Heights.** `Profile` smooths small bumps away before it counts climbs, so the numbers on the map, the list and the route page are the same. It is also what colours the steepness.
- **Off the route** only gives an alarm once you have been on it (`OffRouteDetector.reached`). On your way to the start there is nothing to warn about.
- **Languages.** The English text is the key: `tr("Draw a route")`. Put changing parts in as `{0}`, never with `$`. Texts are in `<lang>.json`, the guide and rules in `<lang>-content.json`. After a
  change, run `python tools/lang.py check`. A missing text shows in English.
- **Back-up.** `Archive` is a zip with plain GPX and CSV files, so it can be read without the app. Restoring adds what is missing and never replaces. `PhoneBackup` gives the same files to Android,
  without maps, which are too large and can be downloaded again.
- **Search.** `places.bin` is made by `tools/build_places.py` from GeoNames. It takes tens of megabytes of memory, so it is
  only loaded while you search and Android may take it back. `Search.onMap` adds the small names from your downloaded map around where you look.
- A guide page starts with a few short lines (`KEYS`). The rest folds open, but emergency pages never hide a step.
- The proximity sensor alone never dims the screen while you use the phone, as a hand can cover it. The rules are in `ScreenAttention`.
- `app/libs/brouter-1.7.11-core.jar` is the official BRouter 1.7.11 jar with only the routing classes. The profile and `lookups.dat` must come from the same release.
- BRouter can use a path above the chosen difficulty when there is no other way, so `Routing.grade` checks every result.
- `style.zip` starts from `tools/Elevate-5.7.zip` and `tools/build_style.py`: marked routes get one colour that thins as you zoom out. Do not edit it by hand.
  Maps and style may not be sold (CC BY-NC-SA).
- Safety facts live in `tools/build_guide.py` with their sources. No source, no fact. In `laws.json`, never raise `confidence` without an official source.
- `signing/` is never committed. Losing that key means users must uninstall to update.

## Tests

The routing tests on real trails need real data and are skipped without it: download `E5_N45.rd5` and `E5_N50.rd5` (about 250 MB each) from https://brouter.de/brouter/segments4/ and
set `TREK_SEGMENTS` to its folder. The relief test needs `N45E006.hgt.gz` (17 MB) from https://s3.amazonaws.com/elevation-tiles-prod/skadi/N45/ in the folder `TREK_DEM`. The coverage test needs the unpacked
`Belgium_oam.osm.map` in the folder `TREK_MAPS`.

Not proven yet on real phones: battery life, GPS under trees, proximity sensors, the face check and how each brand limits background apps.
