package app.trailkeeper.ui

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.geometry.Rect
import android.content.Intent
import android.provider.Settings
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trailkeeper.core.Daylight
import app.trailkeeper.core.Fix
import app.trailkeeper.core.Format
import app.trailkeeper.core.GeoPoint
import app.trailkeeper.core.MapSymbol
import app.trailkeeper.core.Plan
import app.trailkeeper.core.Profile
import app.trailkeeper.core.SpotKind
import app.trailkeeper.core.Tall
import app.trailkeeper.core.Tapped
import app.trailkeeper.core.bearing
import app.trailkeeper.core.distanceM
import app.trailkeeper.core.tr
import app.trailkeeper.data.Maps
import app.trailkeeper.data.OnlineMap
import app.trailkeeper.data.OnlineUse
import app.trailkeeper.data.Outdoors
import app.trailkeeper.data.Planner
import app.trailkeeper.data.ExportState
import app.trailkeeper.data.Exporter
import app.trailkeeper.data.MapLayer
import app.trailkeeper.data.MapStyle
import app.trailkeeper.data.Prefs
import app.trailkeeper.data.Relief
import app.trailkeeper.data.WhatIs
import app.trailkeeper.power.ScreenWatcher
import app.trailkeeper.track.LocationEngine
import app.trailkeeper.track.Session
import app.trailkeeper.track.SessionState
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Ticks once a second, but only while you are looking. */
@Composable
fun rememberFixAge(fix: Fix?, looking: Boolean): Long? {
    var age by remember { mutableStateOf<Long?>(null) }
    WhileVisible(fix, looking) { while (true) { age = fix?.let { LocationEngine.ageMs(it) }; if (!looking) break; delay(1000) } }
    return age
}
const val STALE_MS = 45_000L

/** Something on the map that you tapped or searched for. */
class Shown(val title: String, val at: GeoPoint, val kind: String? = null, val lines: List<String> = emptyList(), val symbol: MapSymbol? = null, val sleep: Boolean = true, val note: String? = null)

/** The downloaded map knows the name of a tower, and our own list its height. */
private fun withTower(own: Tapped?, t: Tall?): Tapped? {
    if (t == null) return own; if (own?.symbol?.id == t.kind.symbol) return own.copy(facts = t.facts + own.facts)
    val s = WhatIs.symbols.all.find { it.id == t.kind.symbol } ?: return own; return Tapped(t.point, s.name, s, s.about, t.facts)
}

/** What you need while walking: where you are, what is left, and one big button. Everything else is behind the menu. */
@Composable
fun MapScreen(surface: MapSurface, watcher: ScreenWatcher) {
    val go = LocalGo.current
    val plan by Planner.state.collectAsStateWithLifecycle()
    val s by Session.state.collectAsStateWithLifecycle(); val fix by LocationEngine.fix.collectAsStateWithLifecycle()
    val maps by Maps.installed.collectAsStateWithLifecycle(); val known by Maps.ready.collectAsStateWithLifecycle(); val o by Prefs.options.collectAsStateWithLifecycle()
    val looking by watcher.looking.collectAsStateWithLifecycle(); val heading by watcher.heading.collectAsStateWithLifecycle()
    var confirmStop by remember { mutableStateOf(false) }; var routeMenu by remember { mutableStateOf(false) }; var menu by remember { mutableStateOf(false) }; var discard by remember { mutableStateOf(false) }
    val spots by Outdoors.spots.collectAsStateWithLifecycle(); val whole by Session.showWhole.collectAsStateWithLifecycle(); val fitPlan by Session.showPlan.collectAsStateWithLifecycle(); val looked by Session.looked.collectAsStateWithLifecycle()
    val online by OnlineMap.online.collectAsStateWithLifecycle(); val webShown by surface.webShown.collectAsStateWithLifecycle()
    val detail by surface.detailShown.collectAsStateWithLifecycle()
    val export by Exporter.state.collectAsStateWithLifecycle(); val exporting = export != ExportState.Off
    val age = rememberFixAge(fix, looking); val stale = age == null || age > STALE_MS; val shown = surface.shown.takeIf { !exporting }

    DisposableEffect(surface) {
        surface.onTap = { p ->
            val spot = surface.spotAt(p); val tower = surface.towerAt(p); val mark = surface.markAt(p)
            if (Exporter.state.value != ExportState.Off) Unit
            else if (spot != null) surface.shown = Shown(spot.name.ifBlank { spot.kind.label }, spot.point, spot.kind.label.takeIf { spot.name.isNotBlank() }, spot.facts(), note = tr("From OpenStreetMap, so check opening, booking and permission first."))
            else surface.whatIs(p) { own -> val t = withTower(own, tower) ?: mark?.let { m -> WhatIs.symbols.all.find { it.id == m.kind.symbol }?.let { Tapped(m.point, it.name, it, it.about, emptyList()) } }; surface.shown = t?.let { Shown(it.title, it.at, it.symbol?.name?.takeIf { n -> n != it.title }, listOf(it.about).filter { a -> a.isNotBlank() } + it.facts, it.symbol, it.symbol?.sleep == true) } }
        }
        surface.onHold = { if (Exporter.state.value == ExportState.Off) surface.shown = Shown(tr("This place"), it, Format.decimal(it.lat, it.lon)) }
        surface.visible(true); onDispose { surface.visible(false) }
    }
    val relief by Relief.ready.collectAsStateWithLifecycle()
    // Each new height square means drawing the map again. While they come in, only those you are looking at are worth that.
    val fetching = Relief.state.collectAsStateWithLifecycle().value.phase == Relief.Phase.WORKING; var hills by remember { mutableStateOf(relief) }
    LaunchedEffect(relief, fetching) { if (!fetching || hills.isEmpty() || (relief - hills).any(surface::sees) || (hills - relief).isNotEmpty()) hills = relief }
    LaunchedEffect(maps, o.layers, o.hidden, known, hills, o.relief, o.darkMap, o.style) { if (known) surface.showMaps(maps, o.layers, o.hidden, if (o.relief) hills else emptySet(), o.darkMap, o.style) }
    LaunchedEffect(o.grid) { surface.showGrid(o.grid) }
    LaunchedEffect(o.ownFirst) { surface.ownFirst(o.ownFirst) }
    val towers by Outdoors.tall.collectAsStateWithLifecycle(); LaunchedEffect(towers, o.layers, o.hidden) { surface.showTowers(towers, MapLayer.TALL in o.layers, o.hidden) }
    LaunchedEffect(o.onlineMarks, o.hidden) { surface.showMarks(o.onlineMarks, o.hidden) }
    LaunchedEffect(spots, o.hidden, o.showBivouacs, o.showShelters, o.showHuts) { surface.showSpots(spots, Outdoors.kinds(o)) }
    LaunchedEffect(o.darkMap) { surface.dark(o.darkMap) }
    // While you draw a route, the one you follow would only be in the way.
    val line = if (plan.active) null else looked?.second ?: s.route
    LaunchedEffect(line, looked) { if (looked != null && !plan.active) { surface.shown = null; delay(150) }; surface.showRoute(line?.points, line?.waypoints.orEmpty(), looked != null && !plan.active) }
    LaunchedEffect(whole) { if (whole) { delay(150); Session.state.value.route?.let { surface.follow = false; surface.showRoute(it.points, it.waypoints, true) }; Session.showWhole.value = false } }
    LaunchedEffect(fitPlan) { if (fitPlan) { delay(150); surface.fit(Planner.state.value.plan.line); val at = surface.center()
        // The path can go much further than the line that was there first. Once you move the map yourself, it stays where you put it.
        if (withTimeoutOrNull(30_000) { Planner.state.first { !it.searching } } != null) { delay(250); if (surface.center() == at) surface.fit(Planner.state.value.plan.line) }; Session.showPlan.value = false } }
    LaunchedEffect(shown) { surface.mark(shown?.at) }
    DisposableEffect(plan.active) {
        if (plan.active) {
            surface.follow = false; surface.shown = null; Session.look(null)
            surface.hands = PlanHands(Planner::tap, Planner::pick, { g, p -> when (g) { is Grab.Stop -> Planner.move(g.i, p); is Grab.Bend -> Planner.bend(g.leg, p) } }, Planner::untap)
        }
        onDispose { surface.hands = null }
    }
    LaunchedEffect(plan.plan, plan.active, plan.picked) { surface.showPlan(if (plan.active) plan.plan else Plan(), plan.picked) }
    if (looking) {
        LaunchedEffect(s.points, s.recording) { surface.showTrack(Session.currentTrackId(), s.points) { Session.pointsFrom(it) } }
        // Without a compass in the phone, the arrow shows the way you walk.
        val way = heading ?: fix?.let { f -> f.bearing?.takeIf { (f.speed ?: 0f) > 0.7f } }
        LaunchedEffect(fix, way, stale, surface.follow) { surface.showMe(fix, way, stale) }
    }
    val leave = { if (plan.legs.isNotEmpty() && (plan.canUndo || plan.restored)) discard = true else Planner.close() }
    BackHandler(plan.active || shown != null || looked != null) { if (shown != null) surface.shown = null else if (plan.active) { if (plan.picked != null) Planner.pick(null) else leave() } else Session.look(null) }

    var root by remember { mutableStateOf<LayoutCoordinates?>(null) }; val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { root = it }) {
        val side = maxWidth > maxHeight && maxWidth >= 560.dp; val tall = maxHeight
        AndroidView({ surface.view.apply { (parent as? ViewGroup)?.removeView(this) } }, Modifier.fillMaxSize())
        if (plan.active) PlanDrag(surface)
        // Keeps the clock and battery readable over a light map.
        Box(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(Ink.copy(alpha = 0.75f)))

        val tight = side || !roomy() || tall <= 620.dp; val view = looked
        val top: @Composable (Modifier) -> Unit = { m ->
            Column(m, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!plan.active) Row(verticalAlignment = Alignment.Top) {
                    FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        GpsPill(fix, age, go.permission)
                        // Only say which map this is when it is not simply your own.
                        val overview by surface.overview.collectAsStateWithLifecycle(); val own = detail && maps.isNotEmpty() && !webShown && !overview
                        if (!own) Pill(if (overview || !webShown) tr("Overview") else if (online) tr("Online map") else tr("Saved online map"))
                    }
                    if (!exporting) {
                        Spacer(Modifier.width(8.dp)); RoundButton(Icons.Rounded.Search, tr("Search a place")) { go.open(Over.Find) }
                        Spacer(Modifier.width(8.dp)); RoundButton(Icons.Rounded.Layers, tr("Map options, weather and settings")) { menu = true }
                    }
                }
                if (known && maps.isEmpty() && !plan.active && (online || webShown)) Surface(onClick = { go.open(Over.Maps) }, color = Panel, contentColor = Warn, shape = CircleShape) {
                    Text(tr("No offline map yet. Tap to download one."), Modifier.padding(horizontal = 14.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge)
                }
                if (s.storageError) Banner(tr("Your track is not being saved. Free up storage now."))
                if (s.offRoute && !plan.active && !exporting) Banner(s.progress?.let { p -> fix?.let { tr("Off route. The route is {0}.", Session.where(p, it.point)) } } ?: tr("Off route. Look at the map."))
                if (plan.active) PlanTop(plan, tight, side, leave) else if (s.route != null && view == null && !exporting) RouteCard(s, fix.takeIf { !stale }, tight, shown == null, { surface.mark(it ?: surface.shown?.at) }) { routeMenu = true }
            }
        }
        val bottom: @Composable (Modifier) -> Unit = { m -> Box(m) {
            val now = fix.takeIf { !stale }
            if (exporting) ExportPanel(surface, line, if (side) tall - 190.dp else tall * 0.3f)
            else if (plan.active) PlanBottom(plan, now, tight, surface::center, surface::mark)
            else if (shown != null) PlaceCard(shown, now, tall * 0.5f) { surface.shown = null }
            else if (view != null) LookCard(view.first, view.second, surface::mark) { Session.look(null) }
            else RecordPanel(s, now, { confirmStop = true }) { surface.follow = true }
        } }
        val middle: @Composable (Modifier) -> Unit = { m ->
            BoxWithConstraints(m.onGloballyPositioned { c -> root?.takeIf { it.isAttached }?.let { r ->
                // Without the buttons on the right and the scale at the bottom.
                val a = r.localPositionOf(c, Offset.Zero); surface.free = Rect(a.x, a.y, a.x + c.size.width - with(density) { 64.dp.toPx() }, a.y + c.size.height - with(density) { 30.dp.toPx() })
            } }) {
                val room = maxHeight
                Column(Modifier.align(Alignment.BottomEnd), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!plan.active && !exporting && room >= 112.dp) RoundButton(if (o.darkMap) Icons.Rounded.LightMode else Icons.Rounded.DarkMode, if (o.darkMap) tr("Light map") else tr("Dark map")) { Prefs.update { it.copy(darkMap = !it.darkMap) } }
                    // Pinching works too, so these are the first to go when there is little room.
                    if (room >= 228.dp) Surface(color = Panel, contentColor = Paper, shape = CircleShape) { Column {
                        IconButton({ surface.zoom(1) }, Modifier.size(52.dp)) { Icon(Icons.Rounded.Add, tr("Zoom in")) }
                        IconButton({ surface.zoom(-1) }, Modifier.size(52.dp)) { Icon(Icons.Rounded.Remove, tr("Zoom out")) }
                    } }
                    if (plan.legs.isNotEmpty() && room >= 112.dp) RoundButton(Icons.Rounded.ZoomOutMap, tr("Show the whole route")) { surface.fit(plan.plan.line) }
                    if (room >= 52.dp) RoundButton(Icons.Rounded.MyLocation, tr("Go to my position"), if (surface.follow) Trail else Paper) { surface.closeUp() }
                }
                Column(Modifier.align(Alignment.BottomStart).padding(end = 60.dp)) {
                    Spacer(Modifier.size(1.dp).onGloballyPositioned { c -> root?.takeIf { it.isAttached }?.let { r ->
                        val at = r.localPositionOf(c, Offset.Zero); surface.scaleBarAt(at.x.toInt(), (r.size.height - at.y + with(density) { 6.dp.toPx() }).toInt())
                    } })
                    if (webShown) Text(OnlineMap.CREDIT, Modifier.background(Ink.copy(alpha = 0.7f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp), color = Paper, fontSize = 10.sp, lineHeight = 13.sp)
                }
            }
        }
        // The bar at the bottom makes room while you draw, so Android's own buttons need their space here.
        val foot = if (plan.active) WindowInsets.navigationBars.only(WindowInsetsSides.Bottom) else WindowInsets(0)
        if (side) Row(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.End + if (plan.active) WindowInsetsSides.Start else WindowInsetsSides.End)).windowInsetsPadding(foot).padding(12.dp)) {
            Column(Modifier.width(320.dp).fillMaxHeight()) {
                Column(Modifier.weight(1f)) { top(Modifier.verticalScroll(rememberScrollState())) }
                bottom(Modifier.padding(top = 8.dp).heightIn(max = tall * 0.7f).verticalScroll(rememberScrollState()))
            }
            middle(Modifier.weight(1f).fillMaxHeight().padding(start = 12.dp))
        } else Column(Modifier.fillMaxSize().statusBarsPadding().windowInsetsPadding(foot).padding(12.dp)) {
            top(if (!tight) Modifier else Modifier.heightIn(max = tall * 0.46f).verticalScroll(rememberScrollState()))
            middle(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp))
            bottom(Modifier)
        }

        if (known && maps.isEmpty() && !online && !webShown && !plan.active && shown == null && view == null) Card2(Modifier.align(Alignment.Center).padding(start = 24.dp, end = 80.dp).widthIn(max = 380.dp)) {
            Text(tr("No map on this phone yet"), style = MaterialTheme.typography.titleLarge)
            Text(tr("Download the area you will walk in while you have Wi-Fi. After that it works without signal."), color = Muted, modifier = Modifier.padding(vertical = 8.dp))
            Button({ go.open(Over.Maps) }, Modifier.fillMaxWidth()) { Text(tr("Choose a map")) }
        }
    }

    if (menu) MapMenu(surface) { menu = false }
    if (discard) Confirm(if (plan.editing != null) tr("Leave without saving?") else tr("Throw this route away?"), if (plan.editing != null) tr("The saved route stays as it was.") else tr("It is not saved yet."), if (plan.editing != null) tr("Leave") else tr("Throw away"), { discard = false }) { Planner.close() }
    if (confirmStop) AlertDialog({ confirmStop = false }, title = { Text(tr("Finish this trek?")) },
        text = { Text(tr("Your track is saved on this phone. You can export it for Strava next.")) },
        confirmButton = { Button({ confirmStop = false; Session.stopRecording { id -> surface.view.post { go.to(Tab.ROUTES); go.open(Over.Trek(id)); go.say(tr("Trek saved")) } } }) { Text(tr("Finish and save")) } },
        dismissButton = { TextButton({ confirmStop = false }) { Text(tr("Keep recording")) } })
    if (routeMenu) AlertDialog({ routeMenu = false }, title = { Text(s.route?.name ?: tr("Route")) },
        text = {
            Column {
                TextButton({ routeMenu = false; Session.showWhole.value = true }) { Text(tr("Show the whole route")) }
                TextButton({ routeMenu = false; Prefs.activeRoute?.let { go.open(Over.Route(it)) } }) { Text(tr("Climbs and details")) }
                TextButton({ routeMenu = false; Exporter.open(true) }) { Text(tr("Print it or send it to a Garmin")) }
                if (s.recording && s.points > 1) TextButton({ routeMenu = false; Session.retrace() }) { Text(tr("Go back the way I came")) }
                TextButton({ routeMenu = false; Session.unfollow() }) { Text(tr("Stop following"), color = Danger) }
            }
        }, confirmButton = { TextButton({ routeMenu = false }) { Text(tr("Close")) } })
}

@Composable
private fun RouteCard(s: SessionState, fix: Fix?, tight: Boolean, room: Boolean, mark: (GeoPoint?) -> Unit, onClick: () -> Unit) {
    val o by Prefs.options.collectAsStateWithLifecycle(); val p = s.progress?.takeIf { s.reached }; val left = s.timeLeftMs(o.walkKmh); val now = System.currentTimeMillis()
    var opened by remember { mutableStateOf(false) }
    val clock = fix != null && p != null && left < 10 * 3_600_000L
    val dark = fix?.let { f -> remember(LocalDate.now(), Math.round(f.lat * 5), Math.round(f.lon * 5)) { Daylight.of(f.point, LocalDate.now()).set } }
    val profile by produceState<Profile?>(null, s.route) { value = withContext(Dispatchers.Default) { s.route?.let { Profile.of(it.points) } } }
    // Far from the route, a place on it says nothing.
    val along = p?.takeIf { it.offsetM < 500 }?.alongM
    Surface(color = Panel, contentColor = Paper, shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth()) {
            Column(Modifier.clickable(onClickLabel = tr("Route options"), onClick = onClick).padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(s.route?.name ?: tr("Route"), Modifier.weight(1f), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, color = Muted); Icon(Icons.Rounded.MoreHoriz, tr("Route options"), tint = Muted)
                }
                if (!s.reached && s.progress != null && fix != null) Text(tr("On your way to the route. It is {0}.", Session.where(s.progress, fix.point)), color = Warn, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
                Row(Modifier.padding(top = 4.dp)) {
                    Stat(tr("To go"), Format.distance(p?.remainingM ?: s.routeLengthM), Modifier.weight(1f))
                    Stat(tr("Climb left"), (if (p != null) p.remainingAscentM else s.routeUpM)?.let { Format.height(it) } ?: "–", Modifier.weight(1f))
                    Stat(if (clock) tr("There at about") else tr("Time left"), if (clock) Format.clock(now + left) else Format.duration(left), Modifier.weight(1f))
                }
                if (clock && dark != null && now < dark && now + left > dark - 30 * 60_000L) Text(tr("The sun sets at {0}. You may finish in the dark.", Format.clock(dark)), color = Warn, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
            }
            if (room) profile?.let { f ->
                // On a small screen the map comes first, so there you open the profile when you want it.
                val open = if (tight) opened else o.profile; val turn = { if (tight) opened = !opened else Prefs.update { it.copy(profile = !it.profile) } }
                val words = nextClimb(f, along ?: 0.0) ?: tr("No more climbs")
                Row(Modifier.fillMaxWidth().clickable(onClickLabel = if (open) tr("Hide the heights") else tr("Show the heights")) { turn() }.padding(start = 16.dp, end = 12.dp, top = 2.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(words, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold); Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, if (open) tr("Hide the heights") else tr("Show the heights"), tint = Muted)
                }
                if (open) ProfileView(f, if (tight) 56.dp else 84.dp, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp), along, s.routeUpM) { mark(it?.point) }
            }
        }
    }
}

@Composable
private fun RecordPanel(s: SessionState, fix: Fix?, onStop: () -> Unit, onStart: () -> Unit) {
    val go = LocalGo.current
    Surface(color = Panel, contentColor = Paper, shape = RoundedCornerShape(20.dp)) {
        if (s.recording) Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Stat(tr("Walked"), Format.distance(s.distanceM), Modifier.weight(1f))
            Stat(tr("Climbed"), Format.height(s.ascentM), Modifier.weight(1f))
            Stat(tr("Time"), s.startMs?.let { Format.duration((System.currentTimeMillis() - it).coerceAtLeast(0)) } ?: "–", Modifier.weight(1f))
            fix?.ele?.let { Stat(tr("Altitude"), Format.height(it), Modifier.weight(1f)) }
            FilledIconButton(onStop, Modifier.size(56.dp), colors = IconButtonDefaults.filledIconButtonColors(Danger, Color.White)) { Icon(Icons.Rounded.Stop, tr("Finish recording")) }
        } else Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 14.dp)) {
            val sunset = fix?.let { f -> remember(LocalDate.now(), Math.round(f.lat * 5), Math.round(f.lon * 5)) { Daylight.of(f.point, LocalDate.now()).set } }
            val info = listOfNotNull(fix?.ele?.let { if (fix.eleIsSeaLevel) tr("Altitude {0}", Format.height(it)) else tr("Altitude about {0}", Format.height(it)) }, sunset?.let { tr("Sunset {0}", Format.clock(it)) }).joinToString(" · ").ifEmpty { tr("Works without signal") }
            Text(info, color = Muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 8.dp))
            val record: @Composable (Modifier) -> Unit = { m -> Button({ if (LocationEngine.allowed()) { Session.startRecording(); onStart() } else go.permission() }, m.heightIn(min = 54.dp), contentPadding = PaddingValues(horizontal = 14.dp)) { Icon(Icons.Rounded.FiberManualRecord, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); ButtonText(tr("Start recording")) } }
            val draw: @Composable (Modifier) -> Unit = { m -> FilledTonalButton({ Planner.start() }, m.heightIn(min = 54.dp), contentPadding = PaddingValues(horizontal = 14.dp)) { Icon(Icons.Rounded.EditLocationAlt, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); ButtonText(tr("Draw a route")) } }
            // Side by side when it fits, in whatever language.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { if (s.route == null) draw(Modifier.weight(1f)); record(Modifier.weight(1f)) }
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
                Tile(Icons.Rounded.WbCloudy, tr("Weather")) { open(Over.Weather) }
                Tile(Icons.Rounded.Cabin, tr("Camping rules here")) { open(Over.Laws(Outdoors.lawsAt(surface.center()))) }
                Tile(Icons.Rounded.Print, tr("Print or Garmin")) { close(); Exporter.open(Session.state.value.route != null || Session.looked.value != null) }
                Tile(Icons.Rounded.Category, tr("Map symbols")) { open(Over.Symbols) }
                Tile(Icons.Rounded.DownloadForOffline, tr("Offline maps")) { open(Over.Maps) }
                Tile(Icons.Rounded.Settings, tr("Settings")) { open(Over.Settings) }
            }
            Head(tr("Look of your maps")); Choices(MapStyle.entries, o.style, { it.label }) { v -> Prefs.update { it.copy(style = v) } }; Text(o.style.detail, color = Muted)
            Head(tr("Show on the map"))
            Toggle(tr("Kilometre grid"), tr("The numbered squares of paper maps and GPS devices."), o.grid) { v -> Prefs.update { it.copy(grid = v) } }
            Toggle(SpotKind.BIVOUAC.plural, null, o.showBivouacs) { v -> Prefs.update { it.copy(showBivouacs = v) } }
            Toggle(SpotKind.SHELTER.plural, null, o.showShelters) { v -> Prefs.update { it.copy(showShelters = v) } }
            Toggle(SpotKind.HUT.plural, null, o.showHuts) { v -> Prefs.update { it.copy(showHuts = v) } }
            Toggle(tr("Dark map"), tr("Easier at night, harder to read in the sun."), o.darkMap) { v -> Prefs.update { it.copy(darkMap = v) } }
            Toggle(tr("Relief"), tr("Shaded hills and valleys. Not on the dark map."), o.relief) { v -> Prefs.update { it.copy(relief = v) } }
            Toggle(tr("Online map when connected"), tr("Off saves power and data."), o.onlineMap != OnlineUse.OFF) { v -> Prefs.update { it.copy(onlineMap = if (v) OnlineUse.ALWAYS else OnlineUse.OFF) }; OnlineMap.check() }
            Head(tr("Path colours on downloaded maps")); Legend(o.style)
            TextButton({ open(Over.Read("grades")) }, contentPadding = PaddingValues(0.dp)) { Text(tr("What do T1 to T6 mean?")) }
        }
    }
}
@Composable private fun Tile(icon: ImageVector, text: String, onClick: () -> Unit) = FilledTonalButton(onClick, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) { Icon(icon, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text(text) }

/** What you tapped, below the map, so you still see where it is. */
@Composable
private fun PlaceCard(p: Shown, fix: Fix?, most: Dp, close: () -> Unit) {
    val go = LocalGo.current; val far = fix?.let { distanceM(it.point, p.at) }
    Surface(Modifier.fillMaxWidth(), color = Panel, contentColor = Paper, shape = RoundedCornerShape(20.dp)) { Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (p.symbol != null && p.symbol.icon.isNotEmpty()) { SymbolPicture(p.symbol); Spacer(Modifier.width(12.dp)) }
            Column(Modifier.weight(1f)) { Text(p.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis); if (p.kind != null) Text(p.kind, color = Muted, style = MaterialTheme.typography.bodyMedium) }
            IconButton(close) { Icon(Icons.Rounded.Close, tr("Close")) }
        }
        Column(Modifier.padding(end = 8.dp).heightIn(max = most - 120.dp).verticalScroll(rememberScrollState())) {
            if (fix != null && far != null) Text(tr("{0} to the {1}, in a straight line", Format.distance(far), Format.wind(bearing(fix.point, p.at))), color = Muted)
            p.lines.forEach { Text(it, modifier = Modifier.padding(top = 4.dp)) }
            if (p.note != null) Text(p.note, color = Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
            Row { if (p.sleep) TextButton({ go.open(Over.Laws(Outdoors.lawsAt(p.at))) }, contentPadding = PaddingValues(end = 16.dp)) { Text(tr("Camping rules")) }; if (p.symbol != null) TextButton({ go.open(Over.Symbols) }, contentPadding = PaddingValues(0.dp)) { Text(tr("All map symbols")) } }
        }
        FlowRow(Modifier.padding(top = 4.dp, end = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // A walk there only makes sense when it is near, and when it is known where you are.
            if (fix != null && far!! < 40_000) Button({ close(); Planner.planTo(fix.point, p.at); Session.showPlan.value = true }, Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 14.dp)) { Icon(Icons.Rounded.Navigation, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); ButtonText(tr("Route to here")) }
            FilledTonalButton({ close(); Planner.startAt(p.at) }, Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 14.dp)) { Icon(Icons.Rounded.EditLocationAlt, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); ButtonText(tr("Start here")) }
        }
    } }
}

@Composable
private fun Pill(text: String) = Surface(color = Panel, contentColor = Paper, shape = CircleShape) { Text(text, Modifier.padding(horizontal = 14.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge, maxLines = 1) }

@Composable
fun GpsPill(fix: Fix?, age: Long?, onNeedPermission: () -> Unit) {
    val ctx = LocalContext.current; val allowed = LocationEngine.allowed(); val on = LocationEngine.gpsOn()
    val (text, color) = when {
        !allowed -> tr("Location is not allowed. Tap to fix.") to Danger
        !on -> tr("Location is switched off. Tap to fix.") to Danger
        fix == null || age == null -> tr("Looking for GPS. Go outside, with open sky.") to Warn
        age > STALE_MS -> tr("Old position, from {0} ago", Format.age(age)) to Danger
        fix.accuracy > 30 -> tr("Weak GPS, within {0}", Format.height(fix.accuracy.toDouble())) to Warn
        else -> tr("GPS good, within {0}", Format.height(fix.accuracy.toDouble())) to Good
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
