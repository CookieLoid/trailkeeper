# Trailkeeper

**An offline map app for hiking, trekking and mountaineering on Android.** Free, without an account or tracking, and built to use as little battery as possible.

> **Alpha.** Tested on a virtual phone with several screen sizes, not yet on long treks. Never make it your only way to navigate: also carry a proven app such as
> Organic Maps or OsmAnd, and on serious routes a paper map and compass.

## What it does

- **Offline hiking maps** of almost anywhere: shaded relief, contour lines, marked routes, trail difficulty T1 to T6, via ferratas, water
  and cliffs. Outside your own maps it shows OpenTopoMap when you have a connection.
  Zoomed out, there is one calm world overview that always works offline.
- **Route planning on the phone**, along real paths and up to the difficulty you choose. Add points in between, move or delete them. Or import a GPX file.
- **Following a route**: distance, climb and arrival time left, a warning when you may finish in the dark, and a buzz when you leave the route.
- **Recording** that survives crashes and an empty battery, with GPX export.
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
It works on phones without Google services. The app is in English, with metric or imperial units.

## Good to know

- Maps, trail data and rules can be wrong or out of date. A path without a grade is not a safe path.
- The guide is a set of short summaries, not a course or medical advice. The camping rules are not legal advice.
- Your position stays on the phone. The weather service gets it rounded to about 1 km, only when you ask for a forecast. OpenTopoMap and
  Amazon's public height data can see which area you look at while the online map is on, and Amazon also which areas you have maps of. what3words is optional and needs your own key.

## Build

You need a Java 17 JDK and the Android SDK (platform 36). Put the SDK path in `local.properties` as `sdk.dir=...`.

    ./gradlew testDebugUnitTest lintRelease assembleRelease

Without a `signing` folder the release APK is unsigned; `assembleDebug` gives one you can install next to the real app.
How the parts work together is in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md). Data and licences are in [THIRD_PARTY.md](THIRD_PARTY.md).
