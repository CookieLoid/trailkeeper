package app.trailkeeper.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trailkeeper.BuildConfig
import app.trailkeeper.core.Experience
import app.trailkeeper.core.Format
import app.trailkeeper.core.Lang
import app.trailkeeper.core.Level
import app.trailkeeper.core.SpotKind
import app.trailkeeper.data.GpsMode
import app.trailkeeper.data.MapLayer
import app.trailkeeper.data.MapStyle
import app.trailkeeper.data.OnlineMap
import app.trailkeeper.data.OnlineUse
import app.trailkeeper.data.Options
import app.trailkeeper.data.Outdoors
import app.trailkeeper.data.Prefs
import app.trailkeeper.data.Relief
import app.trailkeeper.data.Switches
import app.trailkeeper.data.WhatIs
import app.trailkeeper.power.FaceCheck
import app.trailkeeper.power.ScreenWatcher
import app.trailkeeper.track.Session
import app.trailkeeper.core.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(watcher: ScreenWatcher) {
    val go = LocalGo.current
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val o by Prefs.options.collectAsStateWithLifecycle()
    val cam = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> Prefs.update { it.copy(faceCheck = ok) } }
    val canFace = remember { FaceCheck(ctx).supported() }; var reset by remember { mutableStateOf(false) }
    var bytes by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(Unit) { bytes = withContext(Dispatchers.IO) { OnlineMap.savedBytes() } }
    LaunchedEffect(o) { watcher.optionsChanged(); Session.optionsChanged(); OnlineMap.check() }
    Page(tr("Settings"), null, go.back) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Head(tr("You"))
            Card2 {
                Title(tr("Language")); Choices(Lang.entries, o.lang, { it.label }) { v -> Prefs.update { it.copy(lang = v) } }; Spacer(Modifier.height(12.dp))
                Title(tr("My experience")); Choices(Experience.entries, o.experience, { it?.label ?: "" }) { v -> Prefs.update { it.copy(experience = v) } }
                Text(tr("Decides which explanations and guide pages you see first."), color = Muted)
                Title(tr("Units"), Modifier.padding(top = 12.dp)); Choices(listOf(false, true), o.miles, { if (it) tr("Miles, feet and °F") else tr("Kilometres, metres and °C") }) { v -> Prefs.update { it.copy(miles = v) } }
            }
            Head(tr("Map"))
            Card2 {
                Title(tr("Online map when connected")); Choices(OnlineUse.entries, o.onlineMap, { it.label }) { v -> Prefs.update { it.copy(onlineMap = v) } }
                Text(tr("Without internet, your downloaded maps take over by themselves. Areas you viewed online stay saved, up to 300 MB. OpenTopoMap, and for mountains on the overview Amazon, can see which area you look at."), color = Muted)
                if (o.onlineMap != OnlineUse.OFF) { Title(tr("Where you also have a downloaded map"), Modifier.padding(top = 8.dp)); Choices(listOf(true, false), o.ownFirst, { if (it) tr("Show my terrain map") else tr("Show OpenTopoMap") }) { v -> Prefs.update { it.copy(ownFirst = v) } } }
                if (o.onlineMap == OnlineUse.ALWAYS) Toggle(tr("Also while roaming"), tr("Can be expensive outside your own country or the EU."), o.onlineRoaming) { v -> Prefs.update { it.copy(onlineRoaming = v) } }
                bytes?.takeIf { it > 0 }?.let { b -> TextButton({ scope.launch { withContext(Dispatchers.IO) { OnlineMap.clear() }; bytes = 0 } }) { Text(tr("Delete {0} MB of saved online map", maxOf(1, b shr 20))) } }
            }
            Card2 { Toggle(tr("Landmarks on the online map"), tr("Water, emergency points, viewpoints, castles, churches and more, all over the world. They are in the app, so they use no data."), o.onlineMarks) { v -> Prefs.update { it.copy(onlineMarks = v) } } }
            Card2 { Toggle(tr("Dark map"), tr("Uses less power and is easier at night. Harder to read in sunlight."), o.darkMap) { v -> Prefs.update { it.copy(darkMap = v) } } }
            Card2 {
                Title(tr("Look of your downloaded maps")); Choices(MapStyle.entries, o.style, { it.label }) { v -> Prefs.update { it.copy(style = v) } }; Text(o.style.detail, color = Muted)
                Toggle(tr("Kilometre grid"), tr("The numbered squares of paper maps and GPS devices."), o.grid) { v -> Prefs.update { it.copy(grid = v) } }
                Title(tr("What they show"), Modifier.padding(top = 8.dp)); Text(tr("Paths, trail difficulty, contour lines and water always show."), color = Muted)
                Toggle(tr("Relief"), tr("Shaded hills and valleys, not on the dark map. The height data downloads by itself with each map, from a public Amazon server."), o.relief) { v -> Prefs.update { it.copy(relief = v) } }
                MapLayer.entries.filter { o.style == MapStyle.LANDMARKS || !it.landmarksOnly }.forEach { l -> Toggle(l.label, l.detail, l in o.layers) { v -> scope.launch(Dispatchers.Default) { val all = WhatIs.symbols; Prefs.update { Switches.set(l, v, all, it) } } } }
            }
            Card2 {
                Title(tr("Path colours on downloaded maps"))
                Legend()
                TextButton({ go.open(Over.Symbols) }, contentPadding = PaddingValues(0.dp)) { Text(tr("Turn symbols on or off")) }
                if (o.hidden.isNotEmpty()) Text(tr("Symbols you turned off: {0}", o.hidden.size), color = Muted)
            }
            Head(tr("Places to sleep"))
            Card2 {
                Toggle(SpotKind.BIVOUAC.plural, tr("Simple places for a tent, such as the bivouac zones in Belgium."), o.showBivouacs) { v -> Prefs.update { it.copy(showBivouacs = v) } }
                Toggle(SpotKind.SHELTER.plural, tr("Unstaffed huts and lean-tos."), o.showShelters) { v -> Prefs.update { it.copy(showShelters = v) } }
                Toggle(SpotKind.HUT.plural, tr("Usually staffed in season."), o.showHuts) { v -> Prefs.update { it.copy(showHuts = v) } }
                TextButton({ go.open(Over.Laws(Outdoors.lawsAt(null))) }) { Text(tr("Camping rules per country")) }
            }
            Head(tr("Screen"))
            Card2 {
                Toggle(tr("Save power when I look away"), tr("Uses touch, the proximity sensor and how you hold the phone. When off, the screen follows the normal time-out of your phone."), o.autoScreen) { v -> Prefs.update { it.copy(autoScreen = v) } }
                if (o.autoScreen) {
                    Text(tr("Dim after no touch for"), Modifier.padding(top = 12.dp)); Text(tr("Three times as long while you hold it to read."), color = Muted)
                    Choices(listOf(30, 60, 120), o.idleSeconds, { "$it s" }) { v -> Prefs.update { it.copy(idleSeconds = v) } }
                    val dark by watcher.lastDark.collectAsStateWithLifecycle(); dark?.let { Text(tr("Last went dark because {0}.", it.label), color = Muted) }
                    if (canFace) Toggle(tr("Check for my face before dimming"), tr("Experimental. Uses the front camera for up to two seconds. No picture is kept."), o.faceCheck) { v ->
                        if (v && ctx.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) cam.launch(Manifest.permission.CAMERA) else Prefs.update { it.copy(faceCheck = v) }
                    }
                }
            }
            Head(tr("Recording and routes"))
            Card2 { Title(tr("GPS while the screen is off")); Choices(GpsMode.entries, o.gpsMode, { it.label }) { v -> Prefs.update { it.copy(gpsMode = v) } }; Text(tr("{0}. Slower lasts longer, but cuts corners and warns you later.", o.gpsMode.detail), color = Muted) }
            Card2 { Title(tr("Warn me when I am off route by")); Choices(listOf(30, 50, 100), o.offRouteM, { Format.height(it.toDouble()) }) { v -> Prefs.update { it.copy(offRouteM = v) } } }
            Card2 {
                Title(tr("Hardest trail when planning")); Choices(Level.entries, o.planLevel, { it.label }) { v -> Prefs.update { it.copy(planLevel = v) } }
                Title(tr("My speed on flat ground"), Modifier.padding(top = 12.dp)); Choices(listOf(3, 4, 5), o.walkKmh, { Format.speed(it.toDouble()) }) { v -> Prefs.update { it.copy(walkKmh = v) } }
                Text(tr("Used for walking and arrival times. With a heavy pack or children, choose the slowest."), color = Muted)
            }
            Head(tr("Back-up"))
            Card2 { Text(tr("Your routes and treks are only on this phone. Keep a copy somewhere else, in case you lose it."), color = Muted); Button({ go.open(Over.Keep) }, Modifier.padding(top = 8.dp)) { Text(tr("Make or restore a back-up")) } }
            Head(tr("Downloads"))
            Card2 { Toggle(tr("Use mobile data for maps"), tr("Maps are often over 500 MB."), o.mobileDownloads) { v -> Prefs.update { it.copy(mobileDownloads = v) } } }
            Head(tr("Emergency"))
            Card2 {
                var number by remember { mutableStateOf(o.sosNumber) }
                Title(tr("Emergency number")); Text(tr("112 is free in the whole EU. Change it for a trek elsewhere."), color = Muted)
                OutlinedTextField(number, { v -> number = v.filter { it.isDigit() || it == '+' }.take(16); Prefs.update { it.copy(sosNumber = number.ifBlank { "112" }) } }, Modifier.fillMaxWidth().padding(top = 8.dp),
                    singleLine = true, placeholder = { Text("112") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
                Title(tr("what3words key"), Modifier.padding(top = 16.dp)); Text(tr("Optional. Shows the words on the emergency screen when you have signal."), color = Muted)
                OutlinedTextField(o.w3wKey, { v -> Prefs.update { it.copy(w3wKey = v.trim()) } }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, placeholder = { Text(tr("API key")) })
            }
            Head(tr("About"))
            Card2 {
                Title(tr("Trailkeeper {0}", BuildConfig.VERSION_NAME))
                Text(tr("This is the version on your phone."), color = Muted)
                Title(tr("Credits"), Modifier.padding(top = 12.dp))
                Text(tr("Map data, huts and bivouacs © OpenStreetMap contributors (ODbL). Maps by OpenAndroMaps. Online map: © OpenTopoMap (CC-BY-SA), with SRTM elevation. {0} Contours from Viewfinderpanoramas and Sonny. Map style: based on Elevate by Tobias Kühn, with calmer routes (CC BY-NC-SA 4.0). Map engine and world map: mapsforge (LGPL). Overview: made with Natural Earth (public domain). Route planning: BRouter (MIT) with its hiking profile by poutnikl. Weather data by Open-Meteo.com (CC BY 4.0). Place names: GeoNames (CC BY 4.0).", Relief.CREDIT), color = Muted)
                TextButton({ open(ctx, "https://www.openandromaps.org/en/license") }) { Text(tr("Map and style licence")) }
                Text(tr("Maps can be wrong or out of date. Carry a paper map and compass on serious routes."), color = Muted)
            }
            OutlinedButton({ reset = true }, Modifier.fillMaxWidth()) { Text(tr("Restore default settings")) }; Spacer(Modifier.height(16.dp))
        }
    }
    if (reset) Confirm(tr("Restore default settings?"), tr("Your maps, routes, treks and what3words key stay."), tr("Restore"), { reset = false }) { Prefs.update { Options(w3wKey = it.w3wKey, experience = it.experience, miles = it.miles, lang = it.lang, phoneBackup = it.phoneBackup) }; go.back() }
}
