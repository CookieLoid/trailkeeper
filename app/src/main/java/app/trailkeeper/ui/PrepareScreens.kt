package app.trailkeeper.ui

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trailkeeper.core.Daylight
import app.trailkeeper.core.Experience
import app.trailkeeper.core.Forecast
import app.trailkeeper.core.Format
import app.trailkeeper.core.Routing
import app.trailkeeper.data.GpsMode
import app.trailkeeper.data.Maps
import app.trailkeeper.data.OnlineMap
import app.trailkeeper.data.OnlineUse
import app.trailkeeper.data.Outdoors
import app.trailkeeper.data.Prefs
import app.trailkeeper.data.Weather
import app.trailkeeper.power.FaceCheck
import app.trailkeeper.power.ScreenWatcher
import app.trailkeeper.track.LocationEngine
import app.trailkeeper.track.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

private enum class Ready { OK, WARN, BAD }
private data class Check(val title: String, val detail: String, val level: Ready, val action: String? = null, val run: () -> Unit = {})

private fun Context.go(vararg intents: Intent) { for (i in intents) if (runCatching { startActivity(i) }.isSuccess) return }
private fun Context.appPage() = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))

@Composable
fun PrepareScreen() {
    val go = LocalGo.current; val onMaps = { go.open(Over.Maps) }; val onRoutes = { go.to(Tab.ROUTES) }; val onWeather = { go.open(Over.Weather) }
    val o by Prefs.options.collectAsStateWithLifecycle(); val packed by Prefs.packed.collectAsStateWithLifecycle(); val known by Maps.ready.collectAsStateWithLifecycle()
    val ctx = LocalContext.current; var tick by remember { mutableIntStateOf(0) }
    WhileVisible { while (true) { delay(2000); tick++ } }
    val s by Session.state.collectAsStateWithLifecycle(); val maps by Maps.installed.collectAsStateWithLifecycle(); val fix by LocationEngine.fix.collectAsStateWithLifecycle()
    val checks = remember(tick, s.route, maps, fix, o, packed) {
        val pm = ctx.getSystemService(PowerManager::class.java)
        val battery = ctx.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val airplane = Settings.Global.getInt(ctx.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
        val route = s.route
        // Every tenth point is plenty: maps are far larger than the steps between them.
        val missing = route?.points?.filterIndexed { i, _ -> i % 10 == 0 }?.count { p -> maps.none { it.covers(p) } } ?: 0
        val screenOffGps = Build.VERSION.SDK_INT < 28 || pm.locationPowerSaveMode.let { it == PowerManager.LOCATION_MODE_NO_CHANGE || it == PowerManager.LOCATION_MODE_THROTTLE_REQUESTS_WHEN_SCREEN_OFF || it == PowerManager.LOCATION_MODE_FOREGROUND_ONLY }
        val age = fix?.let { LocationEngine.ageMs(it) }
        val trek = listOf(
            when {
                maps.isEmpty() -> Check("Offline map", "None on this phone", Ready.BAD, "Download", onMaps)
                route == null -> Check("Offline map", maps.joinToString { it.title } + ". Choose a route to check that it is covered.", Ready.WARN, "Open", onMaps)
                missing > 0 -> Check("Offline map", "Part of your route is outside the maps on this phone", Ready.BAD, "Download", onMaps)
                else -> Check("Offline map", "Covers the area of your route", Ready.OK, "Open", onMaps)
            },
            if (route == null) Check("Route", "None chosen", Ready.WARN, "Choose", onRoutes) else Check("Route", "${route.name}, ${Format.distance(s.routeLengthM)}", Ready.OK, "Change", onRoutes),
            route?.points?.first().let { start ->
                val today = Daylight.of(start ?: fix?.point ?: return@let null, LocalDate.now()); val light = if (today.rise != null && today.set != null) today.set - today.rise else return@let null
                val walk = if (route == null) null else Routing.withBreaks(Routing.walkMs(s.routeLengthM, s.routeUpM ?: 0.0, s.routeDownM ?: 0.0, o.walkKmh))
                val sun = "It is light from ${Format.clock(today.rise)} to ${Format.clock(today.set)} today."
                when {
                    walk == null -> Check("Daylight", sun, Ready.OK)
                    walk > light - 3_600_000L -> Check("Daylight", "The route takes about ${Format.duration(walk)} with breaks. $sun Split it over more days, or take a light.", Ready.WARN)
                    else -> Check("Daylight", "The route takes about ${Format.duration(walk)} with breaks. $sun", Ready.OK)
                }
            },
            Weather.saved.value.let { w ->
                val old = w?.let { System.currentTimeMillis() - it.fetchedAt }
                val asks = route?.let { Forecast.places(it.points) } ?: fix?.let { listOf(Forecast.Ask("", it.point.copy(ele = null))) }
                val risk = w?.places?.flatMap { it.risks(System.currentTimeMillis(), 24) }.orEmpty().distinctBy { it.text }
                when {
                    w == null || old == null -> Check("Weather", "No forecast saved. Get it while you have signal.", Ready.WARN, "Open", onWeather)
                    asks != null && !w.covers(asks) -> Check("Weather", "The saved forecast is for another place", Ready.WARN, "Open", onWeather)
                    old > 24 * 3_600_000L -> Check("Weather", "The saved forecast is ${Format.age(old)} old", Ready.WARN, "Open", onWeather)
                    risk.isNotEmpty() -> Check("Weather", "Next 24 hours: " + risk.joinToString { it.text.lowercase() }, Ready.WARN, "Open", onWeather)
                    else -> Check("Weather", "Forecast saved ${Format.age(old)} ago. No warnings for the next 24 hours.", Ready.OK, "Open", onWeather)
                }
            },
        )
        val phone = listOf(
            when {
                !LocationEngine.allowed() -> Check("GPS", "Location is not allowed", Ready.BAD, "Allow", go.permission)
                !LocationEngine.gpsOn() -> Check("GPS", "Location is off", Ready.BAD, "Turn on") { ctx.go(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
                age == null || age > STALE_MS -> Check("GPS", "No recent position. Test this outside.", Ready.WARN)
                else -> Check("GPS", "Position found, within ${Format.height(fix!!.accuracy.toDouble())}", Ready.OK)
            },
            if (ctx.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) Check("Route alerts", "Allowed", Ready.OK)
            else Check("Route alerts", "Notifications are off, so you would miss them", Ready.BAD, "Allow") { ctx.go(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)) },
            if (Build.VERSION.SDK_INT < 29 || ctx.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED) Check("Restart after a crash", "Recording can carry on by itself", Ready.OK)
            else Check("Restart after a crash", "Set location to \"Allow all the time\" so recording can restart by itself. GPS still stays off when you are not on a trek.", Ready.WARN, "Open") { ctx.go(ctx.appPage()) },
            if (Maps.freeBytes() > 500L shl 20) Check("Storage", "Enough room to record", Ready.OK) else Check("Storage", "Less than 500 MB free", Ready.WARN),
        )
        val power = listOf(
            Check("Battery", "$battery%", if (battery >= 80) Ready.OK else if (battery >= 40) Ready.WARN else Ready.BAD),
            if (airplane) Check("Flight mode", "On. Turn it off to call for help.", Ready.OK)
            else Check("Flight mode", "Off. GPS works with it on, and searching for signal drains the battery.", Ready.WARN, "Open") { ctx.go(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)) },
            if (pm.isPowerSaveMode) Check("Battery saver", if (screenOffGps) "On. Other apps are held back." else "On, but on this phone it may stop GPS when the screen is off. Test recording first.", if (screenOffGps) Ready.OK else Ready.WARN)
            else Check("Battery saver", "Off. Turn it on to hold back other apps.", Ready.WARN, "Open") { ctx.go(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS), Intent(Settings.ACTION_SETTINGS)) },
            if (pm.isIgnoringBatteryOptimizations(ctx.packageName)) Check("Keep Trailkeeper running", "Battery use is unrestricted", Ready.OK)
            else Check("Keep Trailkeeper running", "In App info, open Battery and choose Unrestricted. Many brands stop a recording otherwise.", Ready.BAD, "Open") { ctx.go(ctx.appPage()) },
        )
        Triple(trek.filterNotNull(), phone, power)
    }
    Page("Prepare", "Check everything before you lose signal") {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!known) return@Column
            val bad = (checks.first + checks.second + checks.third).count { it.level == Ready.BAD }
            Text(if (bad == 0) "Nothing is blocking you" else "$bad to fix before you go", color = if (bad == 0) Good else Danger, fontWeight = FontWeight.SemiBold)
            if (o.tips) Entry("First time out?", "Five steps to a good first hike") { go.open(Over.Read("first")) }
            Head("Your trek"); checks.first.forEach { CheckRow(it) }
            Entry("Packing lists", packedText(packed)) { go.open(Over.Packing) }
            Entry("Camping rules", "For the countries on your maps") { go.open(Over.Laws(Outdoors.lawsAt(s.route?.points?.first()))) }
            if (o.experience == Experience.ALPINE) Entry("Snow and avalanches", "The danger scale and what to carry") { go.open(Over.Read("avalanche")) }
            Head("Your phone"); checks.second.forEach { CheckRow(it) }
            TextButton({ open(ctx, "https://dontkillmyapp.com/" + Build.MANUFACTURER.lowercase().filter { it.isLetterOrDigit() }) }, contentPadding = PaddingValues(0.dp)) { Text("Battery settings for your phone brand (website)") }
            Head("Make the battery last"); checks.third.forEach { CheckRow(it) }
            Text("Last test: with flight mode on, close the app, open it again and zoom in along your route.", color = Muted)
            Spacer(Modifier.height(16.dp))
        }
    }
}
@Composable
private fun CheckRow(c: Check) = Card2 {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(when (c.level) { Ready.OK -> Icons.Rounded.CheckCircle; Ready.WARN -> Icons.Rounded.Info; Ready.BAD -> Icons.Rounded.Error },
            when (c.level) { Ready.OK -> "Ready"; Ready.WARN -> "Worth checking"; Ready.BAD -> "Needs fixing" }, tint = when (c.level) { Ready.OK -> Good; Ready.WARN -> Warn; Ready.BAD -> Danger })
        Spacer(Modifier.width(12.dp)); Column(Modifier.weight(1f)) { Text(c.title, fontWeight = FontWeight.SemiBold); Text(c.detail, color = Muted) }
        c.action?.let { TextButton(c.run) { Text(it) } }
    }
}

@Composable
fun SosScreen(watcher: ScreenWatcher) {
    val go = LocalGo.current
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val fix by LocationEngine.fix.collectAsStateWithLifecycle()
    val looking by watcher.looking.collectAsStateWithLifecycle(); val age = rememberFixAge(fix, looking); val f = fix; val o by Prefs.options.collectAsStateWithLifecycle()
    var words by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }
    Page("Emergency") {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (Settings.Global.getInt(ctx.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1) Card2 {
                Text("Flight mode is on", color = Warn, fontWeight = FontWeight.Bold); Text("Turn it off before you call.")
                Button({ ctx.go(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)) }) { Text("Open flight mode") }
            }
            Button({ ctx.go(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${o.sosNumber}"))) }, Modifier.fillMaxWidth().heightIn(min = 72.dp), colors = ButtonDefaults.buttonColors(Danger, Color.White)) {
                Icon(Icons.Rounded.Call, null); Spacer(Modifier.width(12.dp)); Text("Call ${o.sosNumber}", fontSize = 24.sp, fontWeight = FontWeight.Bold)
            }
            Card2 {
                if (f == null) Text("No position yet. Go where you can see open sky and keep this screen open.", style = MaterialTheme.typography.titleLarge)
                else {
                    val old = age == null || age > STALE_MS
                    Text("Read this out", color = Muted)
                    SelectionContainer { Column {
                        Text(String.format(java.util.Locale.US, "%.5f", f.lat), fontSize = 40.sp, lineHeight = 46.sp, fontWeight = FontWeight.Bold)
                        Text(String.format(java.util.Locale.US, "%.5f", f.lon), fontSize = 40.sp, lineHeight = 46.sp, fontWeight = FontWeight.Bold)
                        Text("${Format.dmsLat(f.lat)}\n${Format.dmsLon(f.lon)}", fontSize = 18.sp, modifier = Modifier.padding(top = 8.dp))
                    } }
                    Text("Within ${Format.height(f.accuracy.toDouble())}, measured ${Format.age(age ?: 0)} ago" + (f.ele?.let { "\nAltitude ${if (f.eleIsSeaLevel) "" else "about "}${Format.height(it)}" } ?: ""), color = if (old) Danger else Good, modifier = Modifier.padding(top = 8.dp))
                    if (old) Text("This position is old. You may have moved since.", color = Danger, fontWeight = FontWeight.Bold)
                }
            }
            if (f != null) {
                val msg = "My position: ${Format.decimal(f.lat, f.lon)} (within ${Math.round(f.accuracy)} m). https://www.openstreetmap.org/?mlat=${f.lat}&mlon=${f.lon}#map=16/${f.lat}/${f.lon}"
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Position", Format.decimal(f.lat, f.lon))) }, Modifier.weight(1f)) { Text("Copy") }
                    OutlinedButton({ ctx.go(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, msg), "Share position")) }, Modifier.weight(1f)) { Text("Share") }
                }
            }
            Text(if (o.sosNumber == "112") "Opens the dialler. 112 is free in the whole EU and works in some other countries. Elsewhere, set the local number in Settings. No bars? Try anyway: it can use any network in reach." else "Opens the dialler with the number you set in Settings.", color = Muted)
            Card2 {
                Title("No phone signal?")
                Text("Whistle, shout or flash a light 6 times in a minute. Wait a minute and repeat. The answer is 3 times in a minute.", modifier = Modifier.padding(top = 4.dp))
                Text("To a helicopter: both arms up like a Y means yes, we need help. One arm up and one down means no.", modifier = Modifier.padding(top = 8.dp))
                TextButton({ go.open(Over.Read("emergency")) }, contentPadding = PaddingValues(0.dp)) { Text("What to tell the rescuers") }
            }
            listOf("lost", "lightning", "cold", "heat").mapNotNull { Outdoors.guide.article(it) }.let { l -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { l.forEach { a -> OutlinedButton({ go.open(Over.Read(a.id)) }) { Text(a.title) } } } }
            Card2 {
                Text("what3words", fontWeight = FontWeight.SemiBold)
                words?.let { Text(it, fontSize = 22.sp, fontWeight = FontWeight.Bold) }
                Text("An extra. Give rescuers the numbers above first.", color = Muted)
                val app = ctx.packageManager.getLaunchIntentForPackage("com.what3words.android")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                    if (o.w3wKey.isNotBlank() && f != null) OutlinedButton({ busy = true; scope.launch { words = threeWords(f.lat, f.lon, o.w3wKey); busy = false } }, enabled = !busy) { Text("Get words (needs signal)") }
                    OutlinedButton({ if (app != null) ctx.go(app) else open(ctx, "https://play.google.com/store/apps/details?id=com.what3words.android") }) { Text(if (app != null) "Open what3words" else "Get the app") }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
private suspend fun threeWords(lat: Double, lon: Double, key: String): String = withContext(Dispatchers.IO) {
    runCatching {
        val c = URL("https://api.what3words.com/v3/convert-to-3wa?coordinates=$lat,$lon&format=json").openConnection() as HttpURLConnection
        c.setRequestProperty("X-Api-Key", key); c.connectTimeout = 10000; c.readTimeout = 10000
        try { "///" + JSONObject(c.inputStream.bufferedReader().readText()).getString("words") } finally { c.disconnect() }
    }.getOrDefault("Could not get the words. Use the numbers above.")
}
