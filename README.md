# Trailkeeper

**An offline map app for hiking, trekking and mountaineering on Android.** Free, without an account or tracking, and built to use as little battery as possible.

> **Alpha.** Tested on a virtual phone with several screen sizes, not yet on long treks. Never make it your only way to navigate: also carry a proven app such as
> Organic Maps or OsmAnd, and on serious routes a paper map and compass.

## What it does

- **Offline hiking maps** of almost anywhere: shaded relief, contour lines, marked routes, trail difficulty T1 to T6, via ferratas, water
  and cliffs. Outside your own maps it shows OpenTopoMap when you have a connection.
  Zoomed out, there is one calm world overview that always works offline.
- **Landmark map** with strong relief, masts, power lines, churches, buildings, tree cover and the kilometre grid, in the same colours at every zoom level.
- **Print on paper** at an exact scale from 1:10 000 to 1:100 000, from A5 to A0, one sheet or a whole route, with grid, compass angle and legend.
- **Garmin maps** (KMZ) for devices that can show your own maps, and a route file for an inReach Mini.
- **Tap any symbol or trail** on your downloaded map to see what it is, with its name, height, difficulty or route number. A page explains all symbols.
- **Draw a route with your finger**: tap where you want to go and it follows real paths, up to the difficulty you choose. Drag the line to change it, make it a
  round walk with one tap, and undo anything. Or import a GPX file.
- **See the climbs before you go**: every route and trek has a height profile coloured by steepness, with each climb and descent in words. Slide your finger over it to see
  that spot on the map. While you walk, it shows what is left and the next climb.
- **Search** villages, summits, huts and lakes by name, or a kind of place such as drinking water with the closest first, also offline.
- **Switch any symbol off**, or make the whole map dark with the moon button.
- **Following a route**: distance, climb and arrival time left, a warning when you may finish in the dark, and a buzz when you leave the route.
- **Recording** that survives crashes and an empty battery, with GPX export.
- **Back-up** of all your routes, treks and settings in one file, and with the back-up of your phone.
- **Before you go**: a checklist for your map, route, daylight, weather, packing and phone settings.
- **Places to sleep**: about 80,000 bivouacs, shelters and huts, and camping rules for 79 countries with their sources.
- **An offline guide** for beginners and experienced mountaineers, from a first hike to altitude and avalanches, with sources.
- **SOS page** with your position in large numbers, the emergency number and signals that work without a phone.
- **Battery care**: the screen goes dark when you put the phone away, and nothing runs in the background unless you record or follow a route.

## Install

1. Download the APK from the [latest release](../../releases) and open it on your phone. Android asks once to allow installing from that app.
2. Choose your experience, then download a map in **Prepare → Offline maps** on Wi-Fi.
3. Open **Prepare** and fix everything in red. Then test it in flight mode close to home.

It needs Android 8 or newer and a GPS chip. It has run on Android 16; older versions are supported by the code but not tested yet.
It works on phones without Google services. The app speaks English, Dutch, French and German, with metric or imperial units.

## Good to know

- Maps, trail data and rules can be wrong or out of date. A path without a grade is not a safe path.
- The guide is a set of short summaries, not a course or medical advice. The camping rules are not legal advice.
- Your routes and treks stay on the phone and in its own back-up: if your phone backs up to a Google account, your
  routes, treks and settings go along. You can switch that off under **Back-up** in the app.
- No account, no analytics and no server of ours. Some services can see which area you look at or download. [PRIVACY.md](PRIVACY.md) says exactly who sees what, and how to send nothing.

## More

- [Guide to the app](docs/wiki/Home.md), from the first download to problems and fixes
- [Privacy](PRIVACY.md)
- [Security](SECURITY.md), and how to check your download

## Build

You need a Java 17 JDK and the Android SDK (platform 36). Put the SDK path in `local.properties` as `sdk.dir=...`.

    ./gradlew testDebugUnitTest lintRelease assembleRelease

Without a `signing` folder the release APK is unsigned; `assembleDebug` gives one you can install next to the real app.
How the parts work together is in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md). Data and licences are in [THIRD_PARTY.md](THIRD_PARTY.md).
