package app.trailkeeper.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trailkeeper.core.Effort
import app.trailkeeper.core.Fix
import app.trailkeeper.core.Format
import app.trailkeeper.core.GeoPoint
import app.trailkeeper.core.Level
import app.trailkeeper.core.Routing
import app.trailkeeper.core.Search
import app.trailkeeper.core.tr
import app.trailkeeper.data.Job
import app.trailkeeper.data.Maps
import app.trailkeeper.data.PlanState
import app.trailkeeper.data.Planner
import app.trailkeeper.data.Prefs
import app.trailkeeper.data.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** The bar above the map: stop, search, back and forward again, and always one line that says what to do next. */
@Composable
fun PlanTop(p: PlanState, tight: Boolean, side: Boolean, leave: () -> Unit) {
    val go = LocalGo.current
    Surface(color = Panel, contentColor = Paper, shape = RoundedCornerShape(16.dp)) { Column(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(leave) { Icon(Icons.Rounded.Close, tr("Stop planning")) }
            Text(if (p.editing != null) p.name.ifBlank { tr("Change route") } else tr("New route"), Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            IconButton({ go.open(Over.Find) }) { Icon(Icons.Rounded.Search, tr("Search a place to add")) }
            IconButton({ Planner.undo() }, enabled = p.canUndo) { Icon(Icons.AutoMirrored.Rounded.Undo, tr("Undo last change")) }
            IconButton({ Planner.redo() }, enabled = p.canRedo) { Icon(Icons.AutoMirrored.Rounded.Redo, tr("Redo")) }
        }
        if (!tight || p.legs.size < (if (side) 1 else 2) || p.picked != null) Text(when {
            p.picked != null -> tr("Drag the orange point to move it.")
            p.stops.isEmpty() -> tr("Tap the map where you want to start.")
            p.legs.isEmpty() -> tr("Now tap where you want to go.")
            p.plan.loop -> tr("Tap a place to pass through. Drag a point or a white dot to change the route.")
            else -> tr("Tap to go further. Drag a point or a white dot to change the route.")
        }, color = if (p.picked != null) Trail else Muted, modifier = Modifier.padding(horizontal = 12.dp))
        if (p.searching) LinearProgressIndicator(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp).height(3.dp))
    } }
}

/** Trail data makes the difference between a line and a path, so it is offered where it is missing. */
@Composable
fun TrailData(tiles: List<String>, why: String) {
    val jobs by Maps.jobs.collectAsStateWithLifecycle(); val have by Maps.trails.collectAsStateWithLifecycle(); val scope = rememberCoroutineScope()
    LaunchedEffect(have) { if (tiles.any { it in have }) Planner.retry() }
    val todo = tiles.filter { it !in have }; if (todo.isEmpty()) return
    Text(why, modifier = Modifier.padding(top = 8.dp))
    for (t in todo) when (val j = jobs["$t.rd5"]) {
        is Job.Downloading -> {
            if (j.total > 0) LinearProgressIndicator({ (j.done.toFloat() / j.total).coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(top = 8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (j.waiting) tr("Waiting for a connection") else tr("{0} of {1} MB", j.done shr 20, j.total shr 20), Modifier.weight(1f), color = Muted); TextButton({ Maps.cancel("$t.rd5") }) { Text(tr("Cancel")) }
            }
        }
        else -> {
            if (j is Job.Failed) Text(j.text, color = Warn)
            if (todo.size > 1) Text(Routing.describe(t), color = Muted, modifier = Modifier.padding(top = 4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ scope.launch(Dispatchers.IO) { Maps.downloadTrails(t, false) } }) { Text(tr("Download on Wi-Fi")) }
                TextButton({ scope.launch(Dispatchers.IO) { Maps.downloadTrails(t, true) } }) { Text(tr("Use mobile data")) }
            }
        }
    }
}

/** What your route looks like so far, and what you can do with it. [mark] shows a place on the map while your finger is on the profile. */
@Composable
fun PlanBottom(p: PlanState, fix: Fix?, tight: Boolean, middle: () -> GeoPoint, mark: (GeoPoint?) -> Unit) {
    val kmh = Prefs.options.collectAsStateWithLifecycle().value.walkKmh; var naming by remember { mutableStateOf(false) }; val go = LocalGo.current
    Surface(Modifier.fillMaxWidth(), color = Panel, contentColor = Paper, shape = RoundedCornerShape(20.dp)) { Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
        if (p.legs.isEmpty()) {
            if (p.stops.isEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ fix?.let { Planner.tap(it.point) } }, enabled = fix != null) { Icon(Icons.Rounded.MyLocation, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(tr("Start where I am")) }
                OutlinedButton({ go.open(Over.Find) }) { Icon(Icons.Rounded.Search, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(tr("Search a place")) }
            }
            if (!p.straight) { val at = p.stops.firstOrNull() ?: middle(); TrailData(Routing.tiles(at, at, 0.0), tr("To follow real paths here, the app needs trail data once, often up to 250 MB. After that it works offline. Until then you get straight lines.")) }
        } else {
            val ms = p.walkMs(kmh)
            Row {
                Stat(tr("Distance"), Format.distance(p.lengthM), Modifier.weight(1f)); Stat(tr("Up"), if (p.searching) "…" else p.upM?.let { Format.height(it) } ?: "–", Modifier.weight(0.9f)); Stat(tr("Down"), if (p.searching) "…" else p.downM?.let { Format.height(it) } ?: "–", Modifier.weight(0.9f))
                Stat(tr("With breaks"), if (p.searching) "…" else Format.duration(Routing.withBreaks(ms)), Modifier.weight(1f))
            }
            p.profile?.let { f -> ProfileView(f, if (tight) 64.dp else 96.dp, Modifier.padding(top = 6.dp), upM = p.upM) { mark(it?.point) } }
            if (!p.searching) Notes(p, ms)
        }
        if (p.picked != null && p.picked < p.stops.size) Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (p.picked == 0) tr("Start") else if (p.picked == p.stops.lastIndex) tr("End") else tr("Point {0}", p.picked), Modifier.weight(1f).padding(start = 4.dp), fontWeight = FontWeight.SemiBold)
            TextButton({ Planner.pick(null) }) { Text(tr("Done")) }
            FilledTonalButton({ Planner.delete(p.picked) }) { Icon(Icons.Rounded.DeleteOutline, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(tr("Delete")) }
        } else Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { LevelMenu(p); if (p.stops.size > 1) { BackMenu(p) } }
            if (p.legs.isNotEmpty()) { Spacer(Modifier.width(8.dp)); Button({ naming = true }) { Text(tr("Save")) } }
        }
    } }
    if (naming) SaveDialog(p) { naming = false }
}

/** Only what you need to know. Each line says what you can do about it. */
@Composable
private fun Notes(p: PlanState, ms: Long) {
    @Composable fun note(t: String, hot: Boolean = false) = Row(Modifier.padding(top = 6.dp)) { Icon(Icons.Rounded.Warning, null, Modifier.size(18.dp), tint = if (hot) Danger else Warn); Spacer(Modifier.width(8.dp)); Text(t, style = MaterialTheme.typography.bodyMedium, color = if (hot) Paper else Muted) }
    if (p.plan.hardest > p.level.sac) note(if (p.plan.hardest == 7) tr("This route uses a via ferrata.") else tr("This route has a T{0} section, harder than the level you chose.", p.plan.hardest), true)
    if (p.plan.count(Search.NO_PATH) > 0) note(tr("No path found for the dashed orange part. Drag a point closer to a trail, or choose a harder level."))
    if (p.plan.count(Search.TOO_FAR) > 0) note(tr("The dashed orange part is over 40 km in one go. Add a point in between."))
    if (p.missing.isNotEmpty()) TrailData(p.missing, tr("The dashed orange part needs trail data for this area, often up to 250 MB. After that it works offline."))
    if (Effort.of(ms) == Effort.LONG) note(tr("A very long day. Most people split this."))
}

@Composable
private fun LevelMenu(p: PlanState) = Box {
    var open by remember { mutableStateOf(false) }
    AssistChip({ open = true }, { Text(if (p.straight) tr("Straight lines") else p.level.label) }, trailingIcon = { Icon(Icons.Rounded.ExpandLess, null, Modifier.size(18.dp)) })
    DropdownMenu(open, { open = false }, containerColor = Line) {
        @Composable fun row(title: String, detail: String, on: Boolean, warn: Boolean = false, act: () -> Unit) = DropdownMenuItem({ Column(Modifier.widthIn(max = 260.dp).padding(vertical = 6.dp)) { Text(title, fontWeight = FontWeight.SemiBold); Text(detail, color = if (warn) Warn else Muted, style = MaterialTheme.typography.bodySmall) } }, { open = false; act() },
            leadingIcon = { Icon(if (on) Icons.Rounded.RadioButtonChecked else Icons.Rounded.RadioButtonUnchecked, null, tint = if (on) Trail else Muted) })
        Level.entries.forEach { l -> row(l.label, l.detail, !p.straight && p.level == l, l == Level.ALPINE) { Planner.setLevel(l) } }
        HorizontalDivider(color = Panel)
        row(tr("Straight lines"), tr("For places without mapped paths. Only for what you add next."), p.straight) { Planner.setStraight(true) }
    }
}
@Composable
private fun BackMenu(p: PlanState) = Box {
    var open by remember { mutableStateOf(false) }; val now = if (p.plan.back) tr("Same way back") else if (p.plan.loop) tr("Round walk") else tr("Way back")
    FilterChip(p.plan.back || p.plan.loop, { open = true }, { Text(now) }, leadingIcon = { Icon(Icons.Rounded.Loop, null, Modifier.size(18.dp)) }, trailingIcon = { Icon(Icons.Rounded.ExpandLess, null, Modifier.size(18.dp)) })
    DropdownMenu(open, { open = false }, containerColor = Line) {
        @Composable fun row(title: String, detail: String, act: () -> Unit) = DropdownMenuItem({ Column(Modifier.widthIn(max = 260.dp).padding(vertical = 6.dp)) { Text(title, fontWeight = FontWeight.SemiBold); Text(detail, color = Muted, style = MaterialTheme.typography.bodySmall) } }, { open = false; act() })
        if (!p.plan.loop) row(tr("Round walk"), tr("Back to the start along other paths, where there are any.")) { Planner.otherWayBack() }
        if (!p.plan.back && !p.plan.loop) row(tr("Same way back"), tr("Turn around at the end and walk back the way you came.")) { Planner.sameWayBack(true) }
        if (p.plan.back || p.plan.loop) row(tr("No way back"), tr("The route stops at the last point.")) { Planner.noWayBack() }
        HorizontalDivider(color = Panel); row(tr("Reverse"), tr("Walk it the other way round.")) { Planner.reverse() }
    }
}

@Composable
private fun SaveDialog(p: PlanState, close: () -> Unit) {
    val go = LocalGo.current; val busy = app.trailkeeper.track.Session.state.collectAsStateWithLifecycle().value.route != null
    var name by remember { mutableStateOf(p.name) }; var typed by remember { mutableStateOf(p.name.isNotBlank()) }; var follow by remember { mutableStateOf(!busy) }; var copy by remember { mutableStateOf(false) }
    LaunchedEffect(p.searching) { if (!typed) app.trailkeeper.data.Search.nameFor(p.plan).let { if (!typed) name = it } }
    AlertDialog(close, title = { Text(tr("Save route")) }, text = { Column {
        OutlinedTextField(name, { name = it; typed = true }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(tr("Name")) })
        if (p.editing != null) Toggle(tr("Keep the old route too"), null, copy) { copy = it }
        Toggle(tr("Follow it now"), null, follow) { follow = it }
        // Saved too early, a route would keep a straight line where a path is about to be found.
        if (p.searching) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Text(tr("Still looking for the path"), Modifier.padding(start = 10.dp)) }
        else if (p.legs.any { !it.straight && it.state != Search.FOUND }) Text(tr("Part of this route is still a line without a path."), color = Warn, modifier = Modifier.padding(top = 8.dp))
        Text(tr("Trails can be closed or wrongly mapped, and unrated paths can be hard. Check the route against another source."), color = Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp))
    } }, confirmButton = { Button({ close(); Planner.save(name.trim(), copy, follow) { id ->
        if (id == null) go.say(tr("Could not save the route")) else if (follow) go.say(tr("Route saved. You are now following it.")) else { go.to(Tab.ROUTES); go.open(Over.Route(id)) }
    } }, enabled = !p.searching) { Text(tr("Save")) } }, dismissButton = { TextButton(close) { Text(tr("Cancel")) } })
}

/** The point you are dragging and the lines that will follow it. This is above the map, so it keeps up with your finger. */
@Composable
fun PlanDrag(surface: MapSurface) {
    val d = surface.drag ?: return
    Canvas(Modifier.fillMaxSize()) {
        val dash = Stroke(4.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(1.dp.toPx(), 9.dp.toPx())))
        d.ends.forEach { drawLine(Paper, it, d.at, 8.dp.toPx(), StrokeCap.Round, alpha = 0.8f); drawLine(Plum, it, d.at, dash.width, StrokeCap.Round, dash.pathEffect) }
        drawCircle(Paper, 15.dp.toPx(), d.at); drawCircle(Trail, 12.dp.toPx(), d.at); drawCircle(Ink, 2.5.dp.toPx(), d.at)
    }
}
