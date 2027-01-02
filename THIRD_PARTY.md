# Data, libraries and licences

| What | From | Licence |
|---|---|---|
| Map data, `spots.bin` (bivouacs, shelters, huts), `tall.bin` (masts, towers, chimneys), `landmarks.pack` (water, viewpoints, castles, churches and more) | © OpenStreetMap contributors | ODbL 1.0 |
| `places.bin` (names of places), changed: chosen and sorted by `tools/build_places.py` | GeoNames, geonames.org | CC BY 4.0 |
| Downloaded maps (not in this repository) | OpenAndroMaps | See openandromaps.org/en/license |
| `style.zip` map style, changed for this app (routes and signs). The original is `tools/Elevate-5.7.zip` | Based on Elevate by Tobias Kühn, OpenAndroMaps | CC BY-NC-SA 4.0 (non-commercial), see `CHANGES.txt` and `read_me_elevate.txt` in the zip |
| Online map (loaded on demand) and its legend pictures in `assets/otm` | © OpenTopoMap, SRTM | CC BY-SA 3.0 |
| `Landmarks.xml` and `lm-res/` in `style.zip` | Rules by Trailkeeper, most symbols are Elevate drawings in one colour, by Tobias Kühn | CC BY-NC-SA 4.0 |
| `overview.bin`, `relief/` (world overview) | Made with Natural Earth, by `tools/build_overview.py` | Public domain |
| Relief height data (loaded on demand) | Terrain Tiles by Mapzen on AWS: SRTM, GMTED2010 and 3DEP (U.S. Geological Survey), ETOPO1 (NOAA), EU-DEM (Copernicus, European Union), ArcticDEM (DigitalGlobe, NSF), © offene Daten Österreichs, © Kartverket, © Environment Agency, © Commonwealth of Australia (Geoscience Australia), INEGI, LINZ (Crown copyright), Open Government Licence – Canada | Open data, with attribution. See github.com/tilezen/joerd/blob/master/docs/attribution.md |
| Contours in the downloaded maps | Viewfinderpanoramas, Sonny | See OpenAndroMaps |
| Map engine, `world.map` | mapsforge | LGPL 3.0 |
| Route planning, `lookups.dat` | BRouter | MIT, see `app/libs/brouter-LICENSE.txt` |
| `hiking-mountain.brf` | poutnikl, with BRouter | With BRouter |
| Trail data (downloaded on demand) | brouter.de, from OpenStreetMap | ODbL 1.0 |
| Weather (loaded on demand) | Open-Meteo.com | CC BY 4.0, free for non-commercial use |
| Interface | AndroidX, Jetpack Compose, Material icons | Apache 2.0 |

`laws.json` and `guide.json` are our own summaries. The sources are named with each entry.
