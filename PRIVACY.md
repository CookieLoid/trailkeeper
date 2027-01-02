# Privacy

Version 0.8.2 alpha, 2 January 2027. This page describes what the app really does, checked against its code.

**In short:** no account, no advertising, no analytics and no crash reports. We have no server, so we receive nothing from you. Your routes and treks stay on your phone unless you share them or Android backs them up.

## What stays on your phone

Your routes, recorded treks, settings, last forecast, downloaded maps and the parts of the online map you viewed. Android keeps the routes, treks and settings out of reach of other apps.

Removing the app deletes all of this from the phone. Files you saved or shared elsewhere, and back-ups, stay where they are.

## What others can see

Like every internet connection, these services see your IP address and the time. Some requests also carry your phone model and Android version, as Android adds those.

| When | Who | What they learn |
|---|---|---|
| The online map is on and you look around | OpenTopoMap | Which map area you view |
| You look at mountains on the overview with the online map on | Amazon (public height data) | Which area you view |
| You have downloaded a map, or look up the heights of a route | Amazon (public height data) | Which areas your maps or route cover. Relief for your maps downloads by itself |
| You open the map list or download a map | OpenAndroMaps, at TU Darmstadt | Which maps you choose |
| You get trail data for planning | brouter.de | Which large square you choose, hundreds of kilometres wide |
| You tap to get a forecast | Open-Meteo | The place, rounded to about 1 km, and its height. With a route: its start, highest point and finish |
| You entered a what3words key and tap **Get words (needs signal)** | what3words | Your exact position and your key |

Links such as the Strava upload page open in your browser, where that website's own rules apply. The app never sends anything to Strava or Garmin itself: you choose the file and the app that gets it.

**To send nothing at all,** download your maps and trail data first, then set **Online map when connected** to **Off** in Settings. Relief for new maps can still download while the app is open. In flight mode nothing leaves the phone.

## Back-ups

If your phone backs up to your Google account, your routes, treks and settings go along, up to 20 MB. Your tracks then also lie with Google. Switch this off under **Settings → Make or restore a back-up → Include in Android's own back-up**. Your what3words key is never in a back-up.

A back-up file you make yourself is not encrypted. Anyone who has it can see where you walked.

## Sharing

- A GPX of a recorded trek holds your exact track with times. It can show where you live if you started at home.
- **Share** on the SOS page sends your exact position, to whoever you choose.

## Permissions

| Permission | Why |
|---|---|
| Location | To show and record where you are |
| Location all the time | Optional. Only so that a recording can restart by itself after a crash. GPS is off when the app is closed and you are not recording or following a route |
| Notifications | To show that a trek is running and to warn you when you leave the route |
| Camera | Optional and off by default. Used for up to two and a half seconds to check whether you are looking at the screen. No picture is looked at by the app, kept or sent |
| Internet and network state | For the services in the table above |
| Vibration and staying awake | For alerts, and to keep recording with the screen off |

## Questions

Open an [issue](../../issues) on GitHub. Issues are public, so leave out your position, tracks and other personal details. If this page changes, the history on GitHub shows how.
