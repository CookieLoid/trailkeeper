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
import app.trailkeeper.core.Level
import app.trailkeeper.core.SpotKind
import app.trailkeeper.data.GpsMode
import app.trailkeeper.data.MapLayer
import app.trailkeeper.data.OnlineMap
import app.trailkeeper.data.OnlineUse
import app.trailkeeper.data.Options
import app.trailkeeper.data.Outdoors
import app.trailkeeper.data.Prefs
import app.trailkeeper.data.Relief
import app.trailkeeper.power.FaceCheck
import app.trailkeeper.power.ScreenWatcher
import app.trailkeeper.track.Session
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
    Page("Settings", null, go.back) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Head("You")
            Card2 {
                Title("My experience"); Choices(Experience.entries, o.experience, { it?.label ?: "" }) { v -> Prefs.update { it.copy(experience = v) } }
                Text("Decides which explanations and guide pages you see first.", color = Muted)
                Title("Units", Modifier.padding(top = 12.dp)); Choices(listOf(false, true), o.miles, { if (it) "Miles, feet and °F" else "Kilometres, metres and °C" }) { v -> Prefs.update { it.copy(miles = v) } }
            }
            Head("Map")
            Card2 {
                Title("Online map when connected"); Choices(OnlineUse.entries, o.onlineMap, { it.label }) { v -> Prefs.update { it.copy(onlineMap = v) } }
                Text("Without internet, your downloaded maps take over by themselves. Areas you viewed online stay saved, up to 300 MB. OpenTopoMap, and for mountains on the overview Amazon, can see which area you look at.", color = Muted)
                if (o.onlineMap != OnlineUse.OFF) { Title("Where you also have a downloaded map", Modifier.padding(top = 8.dp)); Choices(listOf(true, false), o.ownFirst, { if (it) "Show my terrain map" else "Show OpenTopoMap" }) { v -> Prefs.update { it.copy(ownFirst = v) } } }
                if (o.onlineMap == OnlineUse.ALWAYS) Toggle("Also while roaming", "Can be expensive outside your own country or the EU.", o.onlineRoaming) { v -> Prefs.update { it.copy(onlineRoaming = v) } }
                bytes?.takeIf { it > 0 }?.let { b -> TextButton({ scope.launch { withContext(Dispatchers.IO) { OnlineMap.clear() }; bytes = 0 } }) { Text("Delete ${maxOf(1, b shr 20)} MB of saved online map") } }
            }
            Card2 { Toggle("Dark map", "Uses less power and is easier at night. Harder to read in sunlight.", o.darkMap) { v -> Prefs.update { it.copy(darkMap = v) } } }
            Card2 {
                Title("On your downloaded maps"); Text("Paths, trail difficulty, contour lines and water always show.", color = Muted)
                Toggle("Relief", "Shaded hills and valleys, not on the dark map. The height data downloads by itself with each map, from a public Amazon server.", o.relief) { v -> Prefs.update { it.copy(relief = v) } }
                MapLayer.entries.forEach { l -> Toggle(l.label, l.detail, l in o.layers) { v -> Prefs.update { it.copy(layers = if (v) it.layers + l else it.layers - l) } } }
            }
            Card2 {
                Title("Path colours on downloaded maps")
                Legend()
                Text("Via ferratas, ladders, ropes, cliffs and glaciers also have their own signs.", color = Muted, modifier = Modifier.padding(top = 8.dp))
            }
            Head("Places to sleep")
            Card2 {
                Toggle(SpotKind.BIVOUAC.plural, "Simple places for a tent, such as the bivouac zones in Belgium.", o.showBivouacs) { v -> Prefs.update { it.copy(showBivouacs = v) } }
                Toggle(SpotKind.SHELTER.plural, "Unstaffed huts and lean-tos.", o.showShelters) { v -> Prefs.update { it.copy(showShelters = v) } }
                Toggle(SpotKind.HUT.plural, "Usually staffed in season.", o.showHuts) { v -> Prefs.update { it.copy(showHuts = v) } }
                TextButton({ go.open(Over.Laws(Outdoors.lawsAt(null))) }) { Text("Camping rules per country") }
            }
            Head("Screen")
            Card2 {
                Toggle("Save power when I look away", "Uses touch, the proximity sensor and how you hold the phone. When off, only the moon button dims the screen and a tap wakes it.", o.autoScreen) { v -> Prefs.update { it.copy(autoScreen = v) } }
                if (o.autoScreen) {
                    Text("Dim after no touch for", Modifier.padding(top = 12.dp)); Text("Three times as long while you hold it to read.", color = Muted)
                    Choices(listOf(30, 60, 120), o.idleSeconds, { "$it s" }) { v -> Prefs.update { it.copy(idleSeconds = v) } }
                    val dark by watcher.lastDark.collectAsStateWithLifecycle(); dark?.let { Text("Last went dark because $it.", color = Muted) }
                    if (canFace) Toggle("Check for my face before dimming", "Experimental. Uses the front camera for up to two seconds. No picture is kept.", o.faceCheck) { v ->
                        if (v && ctx.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) cam.launch(Manifest.permission.CAMERA) else Prefs.update { it.copy(faceCheck = v) }
                    }
                }
            }
            Head("Recording and routes")
            Card2 { Title("GPS while the screen is off"); Choices(GpsMode.entries, o.gpsMode, { it.label }) { v -> Prefs.update { it.copy(gpsMode = v) } }; Text("${o.gpsMode.detail}. Slower lasts longer, but cuts corners and warns you later.", color = Muted) }
            Card2 { Title("Warn me when I am off route by"); Choices(listOf(30, 50, 100), o.offRouteM, { Format.height(it.toDouble()) }) { v -> Prefs.update { it.copy(offRouteM = v) } } }
            Card2 {
                Title("Hardest trail when planning"); Choices(Level.entries, o.planLevel, { it.label }) { v -> Prefs.update { it.copy(planLevel = v) } }
                Title("My speed on flat ground", Modifier.padding(top = 12.dp)); Choices(listOf(3, 4, 5), o.walkKmh, { Format.speed(it.toDouble()) }) { v -> Prefs.update { it.copy(walkKmh = v) } }
                Text("Used for walking and arrival times. With a heavy pack or children, choose the slowest.", color = Muted)
            }
            Head("Downloads")
            Card2 { Toggle("Use mobile data for maps", "Maps are often over 500 MB.", o.mobileDownloads) { v -> Prefs.update { it.copy(mobileDownloads = v) } } }
            Head("Emergency")
            Card2 {
                var number by remember { mutableStateOf(o.sosNumber) }
                Title("Emergency number"); Text("112 is free in the whole EU. Change it for a trek elsewhere.", color = Muted)
                OutlinedTextField(number, { v -> number = v.filter { it.isDigit() || it == '+' }.take(16); Prefs.update { it.copy(sosNumber = number.ifBlank { "112" }) } }, Modifier.fillMaxWidth().padding(top = 8.dp),
                    singleLine = true, placeholder = { Text("112") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
                Title("what3words key", Modifier.padding(top = 16.dp)); Text("Optional. Shows the words on the emergency screen when you have signal.", color = Muted)
                OutlinedTextField(o.w3wKey, { v -> Prefs.update { it.copy(w3wKey = v.trim()) } }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, placeholder = { Text("API key") })
            }
            Head("About")
            Card2 {
                Title("Trailkeeper ${BuildConfig.VERSION_NAME}")
                Text("This is the version on your phone.", color = Muted)
                Title("Credits", Modifier.padding(top = 12.dp))
                Text("Map data, huts and bivouacs © OpenStreetMap contributors (ODbL). Maps by OpenAndroMaps. Online map: © OpenTopoMap (CC-BY-SA), with SRTM elevation. ${Relief.CREDIT} Contours from Viewfinderpanoramas and Sonny. Map style: based on Elevate by Tobias Kühn, with calmer routes (CC BY-NC-SA 4.0). Map engine and world map: mapsforge (LGPL). Overview: made with Natural Earth (public domain). Route planning: BRouter (MIT) with its hiking profile by poutnikl. Weather data by Open-Meteo.com (CC BY 4.0).", color = Muted)
                TextButton({ open(ctx, "https://www.openandromaps.org/en/license") }) { Text("Map and style licence") }
                Text("Maps can be wrong or out of date. Carry a paper map and compass on serious routes.", color = Muted)
            }
            OutlinedButton({ reset = true }, Modifier.fillMaxWidth()) { Text("Restore default settings") }; Spacer(Modifier.height(16.dp))
        }
    }
    if (reset) Confirm("Restore default settings?", "Your maps, routes, treks and what3words key stay.", "Restore", { reset = false }) { Prefs.update { Options(w3wKey = it.w3wKey, experience = it.experience, miles = it.miles) }; go.back() }
}
