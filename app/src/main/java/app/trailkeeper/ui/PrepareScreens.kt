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
import app.trailkeeper.core.tr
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

internal fun Context.go(vararg intents: Intent) { for (i in intents) if (runCatching { startActivity(i) }.isSuccess) return }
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
                maps.isEmpty() -> Check(tr("Offline map"), tr("None on this phone"), Ready.BAD, tr("Download"), onMaps)
                route == null -> Check(tr("Offline map"), maps.joinToString { it.title } + ". " + tr("Choose a route to check that it is covered."), Ready.WARN, tr("Open"), onMaps)
                missing > 0 -> Check(tr("Offline map"), tr("Part of your route is outside the maps on this phone"), Ready.BAD, tr("Download"), onMaps)
                else -> Check(tr("Offline map"), tr("Covers the area of your route"), Ready.OK, tr("Open"), onMaps)
            },
            if (route == null) Check(tr("Route"), tr("None chosen"), Ready.WARN, tr("Choose"), onRoutes) else Check(tr("Route"), "${route.name}, ${Format.distance(s.routeLengthM)}", Ready.OK, tr("Change"), onRoutes),
            route?.points?.first().let { start ->
                val today = Daylight.of(start ?: fix?.point ?: return@let null, LocalDate.now()); val light = if (today.rise != null && today.set != null) today.set - today.rise else return@let null
                val walk = if (route == null) null else Routing.withBreaks(Routing.walkMs(s.routeLengthM, s.routeUpM ?: 0.0, s.routeDownM ?: 0.0, o.walkKmh))
                val sun = tr("It is light from {0} to {1} today.", Format.clock(today.rise), Format.clock(today.set))
                when {
                    walk == null -> Check(tr("Daylight"), sun, Ready.OK)
                    walk > light - 3_600_000L -> Check(tr("Daylight"), tr("The route takes about {0} with breaks. {1} Split it over more days, or take a light.", Format.duration(walk), sun), Ready.WARN)
                    else -> Check(tr("Daylight"), tr("The route takes about {0} with breaks. {1}", Format.duration(walk), sun), Ready.OK)
                }
            },
            Weather.saved.value.let { w ->
                val old = w?.let { System.currentTimeMillis() - it.fetchedAt }
                val asks = route?.let { Forecast.places(it.points) } ?: fix?.let { listOf(Forecast.Ask("", it.point.copy(ele = null))) }
                val risk = w?.places?.flatMap { it.risks(System.currentTimeMillis(), 24) }.orEmpty().distinctBy { it.text }
                when {
                    w == null || old == null -> Check(tr("Weather"), tr("No forecast saved. Get it while you have signal."), Ready.WARN, tr("Open"), onWeather)
                    asks != null && !w.covers(asks) -> Check(tr("Weather"), tr("The saved forecast is for another place"), Ready.WARN, tr("Open"), onWeather)
                    old > 24 * 3_600_000L -> Check(tr("Weather"), tr("The saved forecast is {0} old", Format.age(old)), Ready.WARN, tr("Open"), onWeather)
                    risk.isNotEmpty() -> Check(tr("Weather"), tr("Next 24 hours: {0}", risk.joinToString { it.text.replaceFirstChar { c -> if (app.trailkeeper.core.Words.lang == app.trailkeeper.core.Lang.DE) c else c.lowercaseChar() } }), Ready.WARN, tr("Open"), onWeather)
                    else -> Check(tr("Weather"), tr("Forecast saved {0} ago. No warnings for the next 24 hours.", Format.age(old)), Ready.OK, tr("Open"), onWeather)
                }
            },
        )
        val phone = listOf(
            when {
                !LocationEngine.allowed() -> Check("GPS", tr("Location is not allowed"), Ready.BAD, tr("Allow"), go.permission)
                !LocationEngine.gpsOn() -> Check("GPS", tr("Location is off"), Ready.BAD, tr("Turn on")) { ctx.go(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
                age == null || age > STALE_MS -> Check("GPS", tr("No recent position. Test this outside."), Ready.WARN)
                else -> Check("GPS", tr("Position found, within {0}", Format.height(fix!!.accuracy.toDouble())), Ready.OK)
            },
            if (ctx.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) Check(tr("Route alerts"), tr("Allowed"), Ready.OK)
            else Check(tr("Route alerts"), tr("Notifications are off, so you would miss them"), Ready.BAD, tr("Allow")) { ctx.go(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)) },
            if (Build.VERSION.SDK_INT < 29 || ctx.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED) Check(tr("Restart after a crash"), tr("Recording can carry on by itself"), Ready.OK)
            else Check(tr("Restart after a crash"), tr("Set location to \"Allow all the time\" so recording can restart by itself. GPS still stays off when you are not on a trek."), Ready.WARN, tr("Open")) { ctx.go(ctx.appPage()) },
            if (Maps.freeBytes() > 500L shl 20) Check(tr("Storage"), tr("Enough room to record"), Ready.OK) else Check(tr("Storage"), tr("Less than 500 MB free"), Ready.WARN),
        )
        val power = listOf(
            Check(tr("Battery"), "$battery%", if (battery >= 80) Ready.OK else if (battery >= 40) Ready.WARN else Ready.BAD),
            if (airplane) Check(tr("Flight mode"), tr("On. Turn it off to call for help."), Ready.OK)
            else Check(tr("Flight mode"), tr("Off. GPS works with it on, and searching for signal drains the battery."), Ready.WARN, tr("Open")) { ctx.go(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)) },
            if (pm.isPowerSaveMode) Check(tr("Battery saver"), if (screenOffGps) tr("On. Other apps are held back.") else tr("On, but on this phone it may stop GPS when the screen is off. Test recording first."), if (screenOffGps) Ready.OK else Ready.WARN)
            else Check(tr("Battery saver"), tr("Off. Turn it on to hold back other apps."), Ready.WARN, tr("Open")) { ctx.go(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS), Intent(Settings.ACTION_SETTINGS)) },
            if (pm.isIgnoringBatteryOptimizations(ctx.packageName)) Check(tr("Keep Trailkeeper running"), tr("Battery use is unrestricted"), Ready.OK)
            else Check(tr("Keep Trailkeeper running"), tr("In App info, open Battery and choose Unrestricted. Many brands stop a recording otherwise."), Ready.BAD, tr("Open")) { ctx.go(ctx.appPage()) },
        )
        Triple(trek.filterNotNull(), phone, power)
    }
    Page(tr("Prepare"), tr("Check everything before you lose signal")) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!known) return@Column
            val bad = (checks.first + checks.second + checks.third).count { it.level == Ready.BAD }
            Text(if (bad == 0) tr("Nothing is blocking you") else tr("{0} to fix before you go", bad), color = if (bad == 0) Good else Danger, fontWeight = FontWeight.SemiBold)
            if (o.tips) Entry(tr("First time out?"), tr("Five steps to a good first hike")) { go.open(Over.Read("first")) }
            Head(tr("Your trek")); checks.first.forEach { CheckRow(it) }
            Entry(tr("Packing lists"), packedText(packed)) { go.open(Over.Packing) }
            Entry(tr("Camping rules"), tr("For the countries on your maps")) { go.open(Over.Laws(Outdoors.lawsAt(s.route?.points?.first()))) }
            if (o.experience == Experience.ALPINE) Entry(tr("Snow and avalanches"), tr("The danger scale and what to carry")) { go.open(Over.Read("avalanche")) }
            Head(tr("Your phone")); checks.second.forEach { CheckRow(it) }
            TextButton({ open(ctx, "https://dontkillmyapp.com/" + Build.MANUFACTURER.lowercase().filter { it.isLetterOrDigit() }) }, contentPadding = PaddingValues(0.dp)) { Text(tr("Battery settings for your phone brand (website)")) }
            Head(tr("Make the battery last")); checks.third.forEach { CheckRow(it) }
            Text(tr("Last test: with flight mode on, close the app, open it again and zoom in along your route."), color = Muted)
            Spacer(Modifier.height(16.dp))
        }
    }
}
@Composable
private fun CheckRow(c: Check) = Card2 {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(when (c.level) { Ready.OK -> Icons.Rounded.CheckCircle; Ready.WARN -> Icons.Rounded.Info; Ready.BAD -> Icons.Rounded.Error },
            when (c.level) { Ready.OK -> tr("Ready"); Ready.WARN -> tr("Worth checking"); Ready.BAD -> tr("Needs fixing") }, tint = when (c.level) { Ready.OK -> Good; Ready.WARN -> Warn; Ready.BAD -> Danger })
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
    Page(tr("Emergency")) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (Settings.Global.getInt(ctx.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1) Card2 {
                Text(tr("Flight mode is on"), color = Warn, fontWeight = FontWeight.Bold); Text(tr("Turn it off before you call."))
                Button({ ctx.go(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)) }) { Text(tr("Open flight mode")) }
            }
            Button({ ctx.go(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${o.sosNumber}"))) }, Modifier.fillMaxWidth().heightIn(min = 72.dp), colors = ButtonDefaults.buttonColors(Danger, Color.White)) {
                Icon(Icons.Rounded.Call, null); Spacer(Modifier.width(12.dp)); Text(tr("Call {0}", o.sosNumber), fontSize = 24.sp, fontWeight = FontWeight.Bold)
            }
            Card2 {
                if (f == null) Text(tr("No position yet. Go where you can see open sky and keep this screen open."), style = MaterialTheme.typography.titleLarge)
                else {
                    val old = age == null || age > STALE_MS
                    Text(tr("Read this out"), color = Muted)
                    SelectionContainer { Column {
                        Text(String.format(java.util.Locale.US, "%.5f", f.lat), fontSize = 40.sp, lineHeight = 46.sp, fontWeight = FontWeight.Bold)
                        Text(String.format(java.util.Locale.US, "%.5f", f.lon), fontSize = 40.sp, lineHeight = 46.sp, fontWeight = FontWeight.Bold)
                        Text("${Format.dmsLat(f.lat)}\n${Format.dmsLon(f.lon)}", fontSize = 18.sp, modifier = Modifier.padding(top = 8.dp))
                    } }
                    Text(tr("Within {0}, measured {1} ago", Format.height(f.accuracy.toDouble()), Format.age(age ?: 0)) + (f.ele?.let { "\n" + if (f.eleIsSeaLevel) tr("Altitude {0}", Format.height(it)) else tr("Altitude about {0}", Format.height(it)) } ?: ""), color = if (old) Danger else Good, modifier = Modifier.padding(top = 8.dp))
                    if (old) Text(tr("This position is old. You may have moved since."), color = Danger, fontWeight = FontWeight.Bold)
                }
            }
            if (f != null) {
                val msg = tr("My position: {0} (within {1} m).", Format.decimal(f.lat, f.lon), Math.round(f.accuracy)) + " https://www.openstreetmap.org/?mlat=${f.lat}&mlon=${f.lon}#map=16/${f.lat}/${f.lon}"
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(tr("Position"), Format.decimal(f.lat, f.lon))) }, Modifier.weight(1f)) { Text(tr("Copy")) }
                    OutlinedButton({ ctx.go(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, msg), tr("Share position"))) }, Modifier.weight(1f)) { Text(tr("Share")) }
                }
            }
            Text(if (o.sosNumber == "112") tr("Opens the dialler. 112 is free in the whole EU and works in some other countries. Elsewhere, set the local number in Settings. No bars? Try anyway: it can use any network in reach.") else tr("Opens the dialler with the number you set in Settings."), color = Muted)
            Card2 {
                Title(tr("No phone signal?"))
                Text(tr("Whistle, shout or flash a light 6 times in a minute. Wait a minute and repeat. The answer is 3 times in a minute."), modifier = Modifier.padding(top = 4.dp))
                Text(tr("To a helicopter: both arms up like a Y means yes, we need help. One arm up and one down means no."), modifier = Modifier.padding(top = 8.dp))
                TextButton({ go.open(Over.Read("emergency")) }, contentPadding = PaddingValues(0.dp)) { Text(tr("What to tell the rescuers")) }
            }
            listOf("lost", "lightning", "cold", "heat").mapNotNull { Outdoors.guide.article(it) }.let { l -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { l.forEach { a -> OutlinedButton({ go.open(Over.Read(a.id)) }) { Text(a.title) } } } }
            Card2 {
                Text("what3words", fontWeight = FontWeight.SemiBold)
                words?.let { Text(it, fontSize = 22.sp, fontWeight = FontWeight.Bold) }
                Text(tr("An extra. Give rescuers the numbers above first."), color = Muted)
                val app = ctx.packageManager.getLaunchIntentForPackage("com.what3words.android")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                    if (o.w3wKey.isNotBlank() && f != null) OutlinedButton({ busy = true; scope.launch { words = threeWords(f.lat, f.lon, o.w3wKey); busy = false } }, enabled = !busy) { Text(tr("Get words (needs signal)")) }
                    OutlinedButton({ if (app != null) ctx.go(app) else open(ctx, "https://play.google.com/store/apps/details?id=com.what3words.android") }) { Text(if (app != null) tr("Open what3words") else tr("Get the app")) }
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
    }.getOrDefault(tr("Could not get the words. Use the numbers above."))
}
