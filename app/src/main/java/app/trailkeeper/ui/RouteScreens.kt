package app.trailkeeper.ui

import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trailkeeper.core.Effort
import app.trailkeeper.core.Format
import app.trailkeeper.core.GeoPoint
import app.trailkeeper.core.Gpx
import app.trailkeeper.core.Hills
import app.trailkeeper.core.Profile
import app.trailkeeper.core.RouteFollower
import app.trailkeeper.core.Routing
import app.trailkeeper.core.tr
import app.trailkeeper.data.Exporter
import app.trailkeeper.data.Planner
import app.trailkeeper.data.Prefs
import app.trailkeeper.data.Relief
import app.trailkeeper.data.Store
import app.trailkeeper.track.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Your routes and treks. Tap one to see what it is like. The button below each starts it. */
@Composable
fun RoutesScreen(onImport: (Uri) -> Unit) {
    val go = LocalGo.current; val o by Prefs.options.collectAsStateWithLifecycle(); val s by Session.state.collectAsStateWithLifecycle()
    val routes by Store.routes.collectAsStateWithLifecycle(); val tracks by Store.tracks.collectAsStateWithLifecycle(); var known by remember { mutableStateOf(routes.isNotEmpty() || tracks.isNotEmpty()) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(onImport) }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Store.refresh() }; known = true }
    Page(tr("Routes")) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ Planner.start(); go.to(Tab.MAP) }, Modifier.weight(1f).heightIn(min = 52.dp)) { Icon(Icons.Rounded.EditLocationAlt, null); Spacer(Modifier.width(8.dp)); ButtonText(tr("Draw a route")) }
                OutlinedButton({ pick.launch(arrayOf("*/*")) }, Modifier.weight(1f).heightIn(min = 52.dp)) { Icon(Icons.Rounded.FileOpen, null); Spacer(Modifier.width(8.dp)); ButtonText(tr("Open a GPX")) }
            } }
            if (routes.isEmpty() && known) item { Text(tr("Draw a route on the map, or open a GPX file from a trail site. You can also open a GPX file straight from Downloads."), color = Muted); if (o.tips) TextButton({ go.open(Over.Read("choose")) }, contentPadding = PaddingValues(0.dp)) { Text(tr("How to choose a route that fits")) } }
            items(routes, key = { "r${it.id}" }) { r ->
                val ms = r.walkMs(o.walkKmh); val on = s.route != null && Prefs.activeRoute == r.id
                Item(r.name, listOfNotNull(Format.distance(r.lengthM), r.ascentM?.let { tr("{0} up", Format.height(it)) } ?: tr("no heights"), Format.duration(Routing.withBreaks(ms))).joinToString(" · "), if (on) tr("You are following this one") else Effort.of(ms).label, r.shape, if (on) Trail else Muted, { go.open(Over.Route(r.id)) }) {
                    FilledTonalIconButton({ Session.follow(r.id); go.to(Tab.MAP) }) { Icon(Icons.Rounded.Navigation, tr("Follow {0}", r.name)) }
                }
            }
            item { Head(tr("Recorded treks")) }
            if (tracks.isEmpty() && known) item { Text(tr("Finished recordings appear here."), color = Muted) }
            items(tracks, key = { "t${it.id}" }) { t -> val date = Store.trackDate(t.id)
                Item(t.name, listOf(Format.distance(t.distanceM), tr("{0} up", Format.height(t.ascentM)), Format.duration(t.durationMs)).joinToString(" · "), date.takeIf { it != t.name }, t.shape, Muted, { go.open(Over.Trek(t.id)) })
            }
            if (routes.isNotEmpty() || tracks.isNotEmpty()) item { TextButton({ go.open(Over.Keep) }, contentPadding = PaddingValues(0.dp)) { Icon(Icons.Rounded.Save, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(tr("Back up your routes and treks")) } }
        }
    }
}
@Composable
private fun Item(name: String, facts: String, extra: String?, shape: List<Float>, tint: androidx.compose.ui.graphics.Color, open: () -> Unit, action: @Composable () -> Unit = {}) = Surface(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = open), color = Panel, contentColor = Paper, shape = MaterialTheme.shapes.large) {
    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis); Text(facts, color = Muted, style = MaterialTheme.typography.bodyMedium); if (extra != null) Text(extra, color = tint, style = MaterialTheme.typography.bodySmall)
        }
        if (shape.isNotEmpty()) { Spacer(Modifier.width(12.dp)); MiniProfile(shape, Modifier.size(72.dp, 36.dp)) }
        Spacer(Modifier.width(8.dp)); action()
    }
}

private class Walk(val name: String, val points: List<GeoPoint>) { val profile = Profile.of(points); val follow = points.takeIf { it.size >= 2 }?.let(::RouteFollower) }

@Composable
fun RouteScreen(id: String) {
    val go = LocalGo.current; val scope = rememberCoroutineScope(); val routes by Store.routes.collectAsStateWithLifecycle(); val info = routes.find { it.id == id }; var version by remember { mutableIntStateOf(0) }
    val o by Prefs.options.collectAsStateWithLifecycle(); val w by produceState<Walk?>(null, info?.name, version) { value = withContext(Dispatchers.Default) { Store.route(id)?.let { Walk(it.name ?: tr("Route"), it.points) } } }
    val s by Session.state.collectAsStateWithLifecycle(); val on = s.route != null && Prefs.activeRoute == id; var remove by remember { mutableStateOf(false) }; var getting by remember { mutableStateOf(false) }
    var replace by remember { mutableStateOf(false) }; val change: () -> Unit = { scope.launch { if (Planner.change(id)) { go.to(Tab.MAP); Session.showPlan.value = true } else go.say(tr("Could not open that file.")) } }
    if (replace) Confirm(tr("You are still drawing another route"), tr("It is not saved yet. If you change this one, you lose the other."), tr("Throw away"), { replace = false }, change)
    Details(w, false, id, info?.walkMs(o.walkKmh), { name -> Store.renameRoute(id, name) }, {
        Button({ if (on) { go.to(Tab.MAP); Session.showWhole.value = true } else { Session.follow(id); go.to(Tab.MAP) } }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Icon(if (on) Icons.Rounded.Map else Icons.Rounded.Navigation, null); Spacer(Modifier.width(8.dp)); Text(if (on) tr("Show on the map") else tr("Follow this route")) }
        FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!on) Act(Icons.Rounded.Map, tr("View on the map")) { Session.look(id); go.to(Tab.MAP) }
            Act(Icons.Rounded.Print, tr("Print or Garmin")) { if (!on) Session.look(id); go.to(Tab.MAP); Exporter.open(true) }
            Act(Icons.Rounded.Edit, tr("Change")) { if (Planner.state.value.let { it.active && it.legs.isNotEmpty() }) replace = true else change() }
            Act(Icons.Rounded.SwapHoriz, tr("Reverse")) { scope.launch { withContext(Dispatchers.IO) { Store.reverseRoute(id); if (on) Session.follow(id) }; version++ } }
        }
    }, {
        val missing = remember(w) { w?.let { Relief.missing(it.points) }.orEmpty() }
        if (missing.isEmpty()) Button({ scope.launch { withContext(Dispatchers.IO) { Store.measureRoute(id) }; version++ } }) { Text(tr("Look up the heights")) }
        else Button({ getting = true; scope.launch { val ok = Relief.get(missing.take(12)); withContext(Dispatchers.IO) { Store.measureRoute(id) }; getting = false; version++; if (!ok) go.say(tr("Could not get the heights. Check your connection.")) } }, enabled = !getting) { Text(if (getting) tr("Getting the heights") else tr("Download the heights, about {0} MB", minOf(missing.size, 12) * 12)) }
    }) { remove = true }
    if (remove) Confirm(tr("Delete {0}?", info?.name ?: ""), tr("This cannot be undone."), tr("Delete"), { remove = false }) { if (on) Session.unfollow(); go.back(); Store.later { Store.deleteRoute(id) } }
}

@Composable
fun TrekScreen(id: String) {
    val go = LocalGo.current; val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val tracks by Store.tracks.collectAsStateWithLifecycle(); val info = tracks.find { it.id == id }; var remove by remember { mutableStateOf(false) }
    val w by produceState<Walk?>(null, info?.name) { value = withContext(Dispatchers.Default) { Walk(Store.trackName(id), Store.trackPoints(id)) } }
    Details(w, true, id, null, { name -> Store.renameTrack(id, name) }, {
        Button({ scope.launch { val r = withContext(Dispatchers.IO) { runCatching { Store.trackAsRoute(id) }.getOrNull() }; if (r != null) { go.back(); go.open(Over.Route(r.id)); go.say(tr("Saved as a route")) } else go.say(tr("Could not save the route")) } }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Icon(Icons.Rounded.Route, null); Spacer(Modifier.width(8.dp)); Text(tr("Walk this again")) }
        FlowRow(Modifier.padding(top = 4.dp)) { Act(Icons.Rounded.Upload, tr("Strava upload")) { open(ctx, "https://www.strava.com/upload/select") } }
        Text(tr("For Strava: save the GPX, open the upload page, then pick that file."), color = Muted, style = MaterialTheme.typography.bodySmall)
    }, null, info?.durationMs) { remove = true }
    if (remove) Confirm(tr("Delete {0}?", info?.name ?: ""), tr("This cannot be undone."), tr("Delete"), { remove = false }) { go.back(); Store.later { Store.deleteTrack(id) } }
}
@Composable private fun Act(icon: ImageVector, text: String, run: () -> Unit) = OutlinedButton(run, contentPadding = PaddingValues(horizontal = 14.dp)) { Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(text) }

/** The same page for a route and a trek: what it is like, and what you can do with it. */
@Composable
private fun Details(w: Walk?, track: Boolean, id: String, walkMs: Long?, rename: (String) -> Unit, actions: @Composable ColumnScope.() -> Unit, heights: (@Composable () -> Unit)?, tookMs: Long? = null, delete: () -> Unit) {
    val go = LocalGo.current; val ctx = LocalContext.current; val scope = rememberCoroutineScope(); var naming by remember { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/gpx+xml")) { uri -> if (uri != null) scope.launch { val ok = withContext(Dispatchers.IO) { runCatching { Store.export(track, id, uri) }.isSuccess }; go.say(if (ok) tr("GPX saved") else tr("Could not save the file")) } }
    Page(w?.name ?: "", if (track) Store.trackDate(id).takeIf { it != w?.name } else null, go.back, action = { IconButton({ naming = true }) { Icon(Icons.Rounded.DriveFileRenameOutline, tr("Change the name"), tint = Muted) } }) {
        if (w == null) return@Page
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val f = w.follow; val p = w.profile
            if (f == null) Text(tr("This recording is too short to show."), color = Muted)
            else {
                Card2 {
                    Row { Stat(tr("Distance"), Format.distance(f.lengthM), Modifier.weight(1f)); Stat(tr("Up"), f.ascentM?.let { Format.height(it) } ?: "–", Modifier.weight(0.9f)); Stat(tr("Down"), f.descentM?.let { Format.height(it) } ?: "–", Modifier.weight(0.9f))
                        if (walkMs != null) Stat(tr("With breaks"), Format.duration(Routing.withBreaks(walkMs)), Modifier.weight(1f)) else if (tookMs != null) Stat(tr("Time"), Format.duration(tookMs), Modifier.weight(1f)) }
                    if (walkMs != null) Effort.of(walkMs).let { e -> Text(e.label + if (e == Effort.LONG) ". " + tr("Most people split this.") else "", color = if (e == Effort.LONG) Warn else Muted, modifier = Modifier.padding(top = 4.dp)) }
                }
                if (p != null) {
                    Card2 { Title(tr("Ups and downs")); ProfileView(p, 190.dp, Modifier.padding(top = 4.dp), upM = f.ascentM); Text(tr("Slide your finger over it to see the height and steepness of each place."), color = Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp, bottom = 10.dp)); SteepList(p) }
                } else Card2 { Title(tr("No heights")); Text(tr("This route has no height data, so the climbing and the walking time are not known."), color = Muted, modifier = Modifier.padding(vertical = 8.dp)); heights?.invoke() }
            }
            if (f != null) Column { actions() }
            if (p != null) Card2 { Title(if (track) tr("The climbs and descents") else tr("What is ahead of you")); ClimbList(p) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Act(Icons.Rounded.Share, tr("Share")) { scope.launch { runCatching { withContext(Dispatchers.IO) { Store.share(track, id) } }.onSuccess { ctx.startActivity(it) }.onFailure { go.say(tr("Could not save the file")) } } }
                Act(Icons.Rounded.Save, tr("Save GPX")) { save.launch(Store.fileName(w.name)) }
                Act(Icons.Rounded.DeleteOutline, tr("Delete"), delete)
            }
            Spacer(Modifier.height(16.dp))
        }
    }
    if (naming && w != null) { val first = remember { FocusRequester() }; var name by remember { mutableStateOf(TextFieldValue(w.name, TextRange(0, w.name.length))) }; LaunchedEffect(Unit) { first.requestFocus() }
        AlertDialog({ naming = false }, title = { Text(tr("Change the name")) }, text = { OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth().focusRequester(first), singleLine = true, label = { Text(tr("Name")) }) },
            confirmButton = { Button({ naming = false; Store.later { rename(name.text.trim()) } }, enabled = name.text.isNotBlank()) { Text(tr("Save")) } }, dismissButton = { TextButton({ naming = false }) { Text(tr("Cancel")) } }) }
}

/** What a route on the map looks like before you choose it: the same profile, with your finger shown on the map. */
@Composable
fun LookCard(id: String, r: Gpx, mark: (GeoPoint?) -> Unit, close: () -> Unit) {
    val w = remember(r) { Walk(r.name ?: tr("Route"), r.points) }; val go = LocalGo.current; val kmh = Prefs.options.collectAsStateWithLifecycle().value.walkKmh; val f = w.follow ?: return
    Card2 {
        Row(verticalAlignment = Alignment.CenterVertically) { Text(w.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis); IconButton(close, Modifier.size(36.dp)) { Icon(Icons.Rounded.Close, tr("Close")) } }
        Row { Stat(tr("Distance"), Format.distance(f.lengthM), Modifier.weight(1f)); Stat(tr("Up"), f.ascentM?.let { Format.height(it) } ?: "–", Modifier.weight(1f)); Stat(tr("With breaks"), Format.duration(Routing.withBreaks(Routing.walkMs(f.lengthM, f.ascentM ?: 0.0, f.descentM ?: 0.0, kmh))), Modifier.weight(1f)) }
        w.profile?.let { ProfileView(it, 96.dp, Modifier.padding(top = 6.dp), upM = f.ascentM) { a -> mark(a?.point) } }
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button({ close(); Session.follow(id) }, Modifier.weight(1f)) { ButtonText(tr("Follow this route")) }; OutlinedButton({ go.open(Over.Route(id)) }) { Text(tr("Details")) } }
    }
}
