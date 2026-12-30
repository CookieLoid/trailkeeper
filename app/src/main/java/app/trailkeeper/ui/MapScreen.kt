package app.trailkeeper.ui

import android.content.Intent
import android.provider.Settings
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trailkeeper.core.Daylight
import app.trailkeeper.core.Fix
import app.trailkeeper.core.Format
import app.trailkeeper.core.GeoPoint
import app.trailkeeper.core.Spot
import app.trailkeeper.core.SpotKind
import app.trailkeeper.core.bearing
import app.trailkeeper.core.distanceM
import app.trailkeeper.data.Maps
import app.trailkeeper.data.OnlineMap
import app.trailkeeper.data.OnlineUse
import app.trailkeeper.data.Outdoors
import app.trailkeeper.data.Planner
import app.trailkeeper.data.Prefs
import app.trailkeeper.data.Relief
import app.trailkeeper.power.ScreenWatcher
import app.trailkeeper.track.LocationEngine
import app.trailkeeper.track.Session
import app.trailkeeper.track.SessionState
import kotlinx.coroutines.delay
import java.time.LocalDate

/** Ticks once a second, but only while you are looking. */
@Composable
fun rememberFixAge(fix: Fix?, looking: Boolean): Long? {
    var age by remember { mutableStateOf<Long?>(null) }
    WhileVisible(fix, looking) { while (true) { age = fix?.let { LocationEngine.ageMs(it) }; if (!looking) break; delay(1000) } }
    return age
}
const val STALE_MS = 45_000L

/** What you need while walking: where you are, what is left, and one big button. Everything else is behind the menu. */
@Composable
fun MapScreen(surface: MapSurface, watcher: ScreenWatcher) {
    val go = LocalGo.current
    val plan by Planner.state.collectAsStateWithLifecycle()
    val s by Session.state.collectAsStateWithLifecycle(); val fix by LocationEngine.fix.collectAsStateWithLifecycle()
    val maps by Maps.installed.collectAsStateWithLifecycle(); val known by Maps.ready.collectAsStateWithLifecycle(); val o by Prefs.options.collectAsStateWithLifecycle()
    val looking by watcher.looking.collectAsStateWithLifecycle(); val heading by watcher.heading.collectAsStateWithLifecycle()
    var confirmStop by remember { mutableStateOf(false) }; var routeMenu by remember { mutableStateOf(false) }; var menu by remember { mutableStateOf(false) }
    var spot by remember { mutableStateOf<Spot?>(null) }; var held by remember { mutableStateOf<GeoPoint?>(null) }
    val spots by Outdoors.spots.collectAsStateWithLifecycle(); val whole by Session.showWhole.collectAsStateWithLifecycle()
    val online by OnlineMap.online.collectAsStateWithLifecycle(); val webShown by surface.webShown.collectAsStateWithLifecycle()
    val detail by surface.detailShown.collectAsStateWithLifecycle()
    val age = rememberFixAge(fix, looking); val stale = age == null || age > STALE_MS

    DisposableEffect(surface) {
        surface.onTap = { if (Planner.state.value.active) surface.stopAt(it)?.let(Planner::pick) ?: Planner.tap(it) else spot = surface.spotAt(it) }
        surface.onHold = { if (!Planner.state.value.active) held = it }
        surface.visible(true); onDispose { surface.visible(false) }
    }
    val relief by Relief.ready.collectAsStateWithLifecycle()
    LaunchedEffect(maps, o.layers, known, relief, o.relief, o.darkMap) { if (known) surface.showMaps(maps, o.layers, if (o.relief) relief else emptySet(), o.darkMap) }
    LaunchedEffect(o.ownFirst) { surface.ownFirst(o.ownFirst) }
    LaunchedEffect(spots, o.showBivouacs, o.showShelters, o.showHuts) { surface.showSpots(spots, Outdoors.kinds(o)) }
    LaunchedEffect(o.darkMap) { surface.dark(o.darkMap) }
    LaunchedEffect(s.route) { surface.showRoute(s.route?.points, s.route?.waypoints.orEmpty(), false) }
    LaunchedEffect(whole) { if (whole) { delay(150); Session.state.value.route?.let { surface.follow = false; surface.showRoute(it.points, it.waypoints, true) }; Session.showWhole.value = false } }
    LaunchedEffect(plan.legs, plan.stops, plan.active, plan.picked) { if (plan.active) surface.follow = false; surface.showPlan(if (plan.active) plan.line else emptyList(), if (plan.active) plan.stops else emptyList(), plan.picked) }
    if (looking) {
        LaunchedEffect(s.points, s.recording) { surface.showTrack(Session.currentTrackId(), s.points) { Session.pointsFrom(it) } }
        // Without a compass in the phone, the arrow shows the way you walk.
        val way = heading ?: fix?.let { f -> f.bearing?.takeIf { (f.speed ?: 0f) > 0.7f } }
        LaunchedEffect(fix, way, stale, surface.follow) { surface.showMe(fix, way, stale) }
    }

    var root by remember { mutableStateOf<LayoutCoordinates?>(null) }; val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { root = it }) {
        val side = maxWidth > maxHeight && maxWidth >= 560.dp; val tall = maxHeight
        AndroidView({ surface.view.apply { (parent as? ViewGroup)?.removeView(this) } }, Modifier.fillMaxSize())
        // Keeps the clock and battery readable over a light map.
        Box(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(Ink.copy(alpha = 0.75f)))

        val tight = side || !roomy() || tall <= 620.dp
        val top: @Composable (Modifier) -> Unit = { m ->
            Column(m, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.Top) {
                    FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        GpsPill(fix, age, go.permission)
                        // With little room, only say so when it is not simply your own map.
                        val overview by surface.overview.collectAsStateWithLifecycle(); val own = detail && maps.isNotEmpty() && !webShown && !overview
                        if (!own || !tight) Pill(if (overview) "Overview" else if (own) "Downloaded map" else if (webShown) (if (online) "Online map" else "Saved online map") else "Overview")
                    }
                    if (!plan.active) { Spacer(Modifier.width(8.dp)); RoundButton(Icons.Rounded.Layers, "Map options, weather and settings") { menu = true } }
                }
                if (known && maps.isEmpty() && (online || webShown)) Surface(onClick = { go.open(Over.Maps) }, color = Panel, contentColor = Warn, shape = CircleShape) {
                    Text("No offline map yet. Tap to download one.", Modifier.padding(horizontal = 14.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge)
                }
                if (s.storageError) Banner("Your track is not being saved. Free up storage now.")
                if (s.offRoute && !plan.active) Banner("Off route. " + (s.progress?.let { p -> fix?.let { "The route is ${Session.where(p, it.point)}." } } ?: "Look at the map."))
                if (plan.active) PlanTop(plan, tight) else if (s.route != null) RouteCard(s, fix.takeIf { !stale }) { routeMenu = true }
            }
        }
        val bottom: @Composable (Modifier) -> Unit = { m -> Box(m) { if (plan.active) PlanBottom(plan, fix.takeIf { !stale }, tight) else RecordPanel(s, fix.takeIf { !stale }, { confirmStop = true }) { surface.follow = true } } }
        val middle: @Composable (Modifier) -> Unit = { m ->
            BoxWithConstraints(m) {
                val room = maxHeight
                Column(Modifier.align(Alignment.BottomEnd), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!plan.active && room >= 112.dp) RoundButton(Icons.Rounded.Bedtime, "Save power now") { watcher.dim() }
                    // Pinching works too, so these are the first to go when there is little room.
                    if (room >= 228.dp) Surface(color = Panel, contentColor = Paper, shape = CircleShape) { Column {
                        IconButton({ surface.zoom(1) }, Modifier.size(52.dp)) { Icon(Icons.Rounded.Add, "Zoom in") }
                        IconButton({ surface.zoom(-1) }, Modifier.size(52.dp)) { Icon(Icons.Rounded.Remove, "Zoom out") }
                    } }
                    if (room >= 52.dp) RoundButton(Icons.Rounded.MyLocation, "Go to my position", if (surface.follow) Trail else Paper) { surface.closeUp() }
                }
                Column(Modifier.align(Alignment.BottomStart).padding(end = 60.dp)) {
                    Spacer(Modifier.size(1.dp).onGloballyPositioned { c -> root?.takeIf { it.isAttached }?.let { r ->
                        val at = r.localPositionOf(c, Offset.Zero); surface.scaleBarAt(at.x.toInt(), (r.size.height - at.y + with(density) { 6.dp.toPx() }).toInt())
                    } })
                    if (webShown) Text(OnlineMap.CREDIT, Modifier.background(Ink.copy(alpha = 0.7f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp), color = Paper, fontSize = 10.sp, lineHeight = 13.sp)
                }
            }
        }
        if (side) Row(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.End)).padding(12.dp)) {
            Column(Modifier.width(320.dp).fillMaxHeight()) {
                Column(Modifier.weight(1f)) { top(Modifier.verticalScroll(rememberScrollState())) }
                bottom(Modifier.padding(top = 8.dp))
            }
            middle(Modifier.weight(1f).fillMaxHeight().padding(start = 12.dp))
        } else Column(Modifier.fillMaxSize().statusBarsPadding().padding(12.dp)) {
            top(if (!tight) Modifier else Modifier.heightIn(max = tall * 0.46f).verticalScroll(rememberScrollState()))
            middle(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp))
            bottom(Modifier)
        }

        if (known && maps.isEmpty() && !online && !webShown && !plan.active) Card2(Modifier.align(Alignment.Center).padding(start = 24.dp, end = 80.dp).widthIn(max = 380.dp)) {
            Text("No map on this phone yet", style = MaterialTheme.typography.titleLarge)
            Text("Download the area you will walk in while you have Wi-Fi. After that it works without signal.", color = Muted, modifier = Modifier.padding(vertical = 8.dp))
            Button({ go.open(Over.Maps) }, Modifier.fillMaxWidth()) { Text("Choose a map") }
        }
    }

    if (menu) MapMenu(surface) { menu = false }
    spot?.let { p ->
        Place(p.name.ifBlank { p.kind.label }, p.point, fix, stale, { spot = null }) {
            if (p.name.isNotBlank()) Text(p.kind.label, color = Muted)
            p.facts().forEach { Text(it, modifier = Modifier.padding(top = 4.dp)) }
            Text("From OpenStreetMap, so check opening, booking and permission first.", color = Muted, modifier = Modifier.padding(top = 12.dp))
        }
    }
    held?.let { p -> Place("This place", p, fix, stale, { held = null }) { Text(Format.decimal(p.lat, p.lon)) } }
    if (confirmStop) AlertDialog({ confirmStop = false }, title = { Text("Finish this trek?") },
        text = { Text("Your track is saved on this phone. You can export it for Strava next.") },
        confirmButton = { Button({ confirmStop = false; Session.stopRecording { surface.view.post { go.to(Tab.ROUTES); go.say("Trek saved") } } }) { Text("Finish and save") } },
        dismissButton = { TextButton({ confirmStop = false }) { Text("Keep recording") } })
    if (routeMenu) AlertDialog({ routeMenu = false }, title = { Text(s.route?.name ?: "Route") },
        text = {
            Column {
                TextButton({ routeMenu = false; Session.showWhole.value = true }) { Text("Show the whole route") }
                if (s.recording && s.points > 1) TextButton({ routeMenu = false; Session.retrace() }) { Text("Go back the way I came") }
                TextButton({ routeMenu = false; Session.unfollow() }) { Text("Stop following", color = Danger) }
            }
        }, confirmButton = { TextButton({ routeMenu = false }) { Text("Close") } })
}

@Composable
private fun RouteCard(s: SessionState, fix: Fix?, onClick: () -> Unit) {
    val kmh = Prefs.options.collectAsStateWithLifecycle().value.walkKmh; val p = s.progress; val left = s.timeLeftMs(kmh); val now = System.currentTimeMillis()
    val clock = fix != null && p != null && left < 10 * 3_600_000L
    val dark = fix?.let { f -> remember(LocalDate.now(), Math.round(f.lat * 5), Math.round(f.lon * 5)) { Daylight.of(f.point, LocalDate.now()).set } }
    Surface(onClick = onClick, color = Panel, contentColor = Paper, shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.route?.name ?: "Route", Modifier.weight(1f), maxLines = 1, color = Muted); Icon(Icons.Rounded.MoreHoriz, "Route options", tint = Muted)
            }
            Row(Modifier.padding(top = 4.dp)) {
                Stat("To go", Format.distance(p?.remainingM ?: s.routeLengthM), Modifier.weight(1f))
                Stat("Climb left", (if (p != null) p.remainingAscentM else s.routeUpM)?.let { Format.height(it) } ?: "–", Modifier.weight(1f))
                Stat(if (clock) "There at about" else "Time left", if (clock) Format.clock(now + left) else Format.duration(left), Modifier.weight(1f))
            }
            if (clock && dark != null && now < dark && now + left > dark - 30 * 60_000L) Text("The sun sets at ${Format.clock(dark)}. You may finish in the dark.", color = Warn, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

@Composable
private fun RecordPanel(s: SessionState, fix: Fix?, onStop: () -> Unit, onStart: () -> Unit) {
    val go = LocalGo.current
    Surface(color = Panel, contentColor = Paper, shape = RoundedCornerShape(20.dp)) {
        if (s.recording) Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Stat("Walked", Format.distance(s.distanceM), Modifier.weight(1f))
            Stat("Climbed", Format.height(s.ascentM), Modifier.weight(1f))
            Stat("Time", s.startMs?.let { Format.duration((System.currentTimeMillis() - it).coerceAtLeast(0)) } ?: "–", Modifier.weight(1f))
            fix?.ele?.let { Stat("Altitude", Format.height(it), Modifier.weight(1f)) }
            FilledIconButton(onStop, Modifier.size(56.dp), colors = IconButtonDefaults.filledIconButtonColors(Danger, Color.White)) { Icon(Icons.Rounded.Stop, "Finish recording") }
        } else {
            val sunset = fix?.let { f -> remember(LocalDate.now(), Math.round(f.lat * 5), Math.round(f.lon * 5)) { Daylight.of(f.point, LocalDate.now()).set } }
            val info = listOfNotNull(fix?.ele?.let { "Altitude ${if (fix.eleIsSeaLevel) "" else "about "}${Format.height(it)}" }, sunset?.let { "Sunset ${Format.clock(it)}" }).joinToString(". ").ifEmpty { "Works without signal" }
            val words: @Composable (Modifier) -> Unit = { m -> Column(m) { Text("Ready to walk", fontWeight = FontWeight.SemiBold); Text(info, color = Muted) } }
            val button: @Composable (Modifier) -> Unit = { m -> Button({ if (LocationEngine.allowed()) { Session.startRecording(); onStart() } else go.permission() }, m.heightIn(min = 56.dp)) { Text("Start recording") } }
            if (roomy()) Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) { words(Modifier.weight(1f).padding(end = 12.dp)); button(Modifier) }
            else Column(Modifier.fillMaxWidth().padding(16.dp)) { words(Modifier.padding(bottom = 8.dp)); button(Modifier.fillMaxWidth()) }
        }
    }
}

/** Everything about the map that you do not need at every step. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MapMenu(surface: MapSurface, close: () -> Unit) {
    val go = LocalGo.current; val o by Prefs.options.collectAsStateWithLifecycle()
    fun open(p: Over) { close(); go.open(p) }
    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Panel, contentColor = Paper) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 20.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Tile(Icons.Rounded.WbCloudy, "Weather") { open(Over.Weather) }
                Tile(Icons.Rounded.Cabin, "Camping rules here") { open(Over.Laws(Outdoors.lawsAt(surface.center()))) }
                Tile(Icons.Rounded.DownloadForOffline, "Offline maps") { open(Over.Maps) }
                Tile(Icons.Rounded.Settings, "Settings") { open(Over.Settings) }
            }
            Head("Show on the map")
            Toggle(SpotKind.BIVOUAC.plural, null, o.showBivouacs) { v -> Prefs.update { it.copy(showBivouacs = v) } }
            Toggle(SpotKind.SHELTER.plural, null, o.showShelters) { v -> Prefs.update { it.copy(showShelters = v) } }
            Toggle(SpotKind.HUT.plural, null, o.showHuts) { v -> Prefs.update { it.copy(showHuts = v) } }
            Toggle("Dark map", "Easier at night, harder to read in the sun.", o.darkMap) { v -> Prefs.update { it.copy(darkMap = v) } }
            Toggle("Relief", "Shaded hills and valleys. Not on the dark map.", o.relief) { v -> Prefs.update { it.copy(relief = v) } }
            Toggle("Online map when connected", "Off saves power and data.", o.onlineMap != OnlineUse.OFF) { v -> Prefs.update { it.copy(onlineMap = if (v) OnlineUse.ALWAYS else OnlineUse.OFF) }; OnlineMap.check() }
            Head("Path colours on downloaded maps"); Legend()
            TextButton({ open(Over.Read("grades")) }, contentPadding = PaddingValues(0.dp)) { Text("What do T1 to T6 mean?") }
        }
    }
}
@Composable private fun Tile(icon: ImageVector, text: String, onClick: () -> Unit) = FilledTonalButton(onClick, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) { Icon(icon, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text(text) }

@Composable
private fun Place(title: String, at: GeoPoint, fix: Fix?, stale: Boolean, close: () -> Unit, about: @Composable ColumnScope.() -> Unit) {
    val go = LocalGo.current
    AlertDialog(close, title = { Text(title) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            fix?.let { Text("${Format.distance(distanceM(it.point, at))} to the ${Format.wind(bearing(it.point, at))}, in a straight line", color = Muted) }
            about()
            TextButton({ close(); go.open(Over.Laws(Outdoors.lawsAt(at))) }, contentPadding = PaddingValues(0.dp)) { Text("Camping rules") }
            if (fix == null || stale) Text("Planning from here needs your position. Wait for GPS first.", color = Warn)
        }
    }, confirmButton = { Button({ close(); if (fix != null) Planner.planTo(fix.point, at) }, enabled = fix != null && !stale) { Text("Plan a route here") } },
        dismissButton = { TextButton(close) { Text("Close") } })
}

@Composable
private fun Pill(text: String) = Surface(color = Panel, contentColor = Paper, shape = CircleShape) { Text(text, Modifier.padding(horizontal = 14.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge, maxLines = 1) }

@Composable
fun GpsPill(fix: Fix?, age: Long?, onNeedPermission: () -> Unit) {
    val ctx = LocalContext.current; val allowed = LocationEngine.allowed(); val on = LocationEngine.gpsOn()
    val (text, color) = when {
        !allowed -> "Location is not allowed. Tap to fix." to Danger
        !on -> "Location is switched off. Tap to fix." to Danger
        fix == null || age == null -> "Looking for GPS. Go outside, with open sky." to Warn
        age > STALE_MS -> "Old position, from ${Format.age(age)} ago" to Danger
        fix.accuracy > 30 -> "Weak GPS, within ${Format.height(fix.accuracy.toDouble())}" to Warn
        else -> "GPS good, within ${Format.height(fix.accuracy.toDouble())}" to Good
    }
    Surface(onClick = { if (!allowed) onNeedPermission() else runCatching { ctx.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) } }, enabled = !allowed || !on, color = Panel, contentColor = Paper, shape = CircleShape) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(Modifier.size(10.dp), color = color, shape = CircleShape) {}
            Spacer(Modifier.width(8.dp)); Text(text, style = MaterialTheme.typography.labelLarge)
        }
    }
}
@Composable
private fun Banner(text: String) = Surface(color = Danger, contentColor = Color.White, shape = RoundedCornerShape(16.dp)) {
    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Warning, null); Spacer(Modifier.width(12.dp)); Text(text, fontWeight = FontWeight.SemiBold)
    }
}
@Composable
private fun RoundButton(icon: ImageVector, label: String, tint: Color = Paper, onClick: () -> Unit) =
    FilledIconButton(onClick, Modifier.size(52.dp), colors = IconButtonDefaults.filledIconButtonColors(Panel, tint)) { Icon(icon, label) }
