package app.trailkeeper.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trailkeeper.core.Effort
import app.trailkeeper.core.Fix
import app.trailkeeper.core.Format
import app.trailkeeper.core.Level
import app.trailkeeper.core.Routing
import app.trailkeeper.data.Job
import app.trailkeeper.data.Maps
import app.trailkeeper.data.PlanState
import app.trailkeeper.data.Planner
import app.trailkeeper.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun PlanTop(p: PlanState) = Card2 {
    val tips = Prefs.options.collectAsStateWithLifecycle().value.tips
    if (p.legs.isEmpty()) {
        Text("Plan a route", fontWeight = FontWeight.SemiBold)
        Text(if (p.stops.isEmpty()) "Tap the map where you want to start." else "Now tap where you want to go. Add as many points as you like.", color = Muted)
        if (tips || p.level == Level.ALPINE) Text("${p.level.label}: ${p.level.detail}", color = if (p.level == Level.ALPINE) Warn else Muted, modifier = Modifier.padding(top = 6.dp))
    } else Row {
        Stat("Distance", Format.distance(p.lengthM), Modifier.weight(1f))
        Stat("Climb", p.climbM?.let { Format.height(it) } ?: "–", Modifier.weight(1f))
        Stat("With breaks", Format.duration(Routing.withBreaks(p.timeMs)), Modifier.weight(1f))
    }
    if (p.legs.isNotEmpty()) Text(Effort.of(p.timeMs).label, color = if (Effort.of(p.timeMs) == Effort.LONG) Warn else Muted, modifier = Modifier.padding(top = 4.dp))
    if (p.busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
    p.error?.let { Text(it, color = Warn, modifier = Modifier.padding(top = 8.dp)) }
    if (p.hardest > p.level.sac) Text(
        if (p.hardest == 7) "This route uses a via ferrata." else "This route has a T${p.hardest} section, harder than the level you chose.",
        color = Danger, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
    if (p.missing.isNotEmpty()) TrailData(p.missing)
}

@Composable
private fun TrailData(tiles: List<String>) {
    val jobs by Maps.jobs.collectAsStateWithLifecycle(); val have by Maps.trails.collectAsStateWithLifecycle(); val scope = rememberCoroutineScope()
    LaunchedEffect(have) { if (tiles.all { it in have }) Planner.retry() }
    Text("Following trails here needs a one-time download, often up to 250 MB. After that it works offline.", modifier = Modifier.padding(top = 8.dp))
    for (t in tiles.filter { it !in have }) when (val j = jobs["$t.rd5"]) {
        is Job.Downloading -> {
            if (j.total > 0) LinearProgressIndicator({ (j.done.toFloat() / j.total).coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(top = 8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (j.waiting) "Waiting for a connection" else "${j.done shr 20} of ${j.total shr 20} MB", Modifier.weight(1f), color = Muted); TextButton({ Maps.cancel("$t.rd5") }) { Text("Cancel") }
            }
        }
        else -> {
            if (j is Job.Failed) Text(j.why, color = Warn)
            Text(Routing.describe(t), color = Muted, modifier = Modifier.padding(top = 4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ scope.launch(Dispatchers.IO) { Maps.downloadTrails(t, false) } }) { Text("Download on Wi-Fi") }
                TextButton({ scope.launch(Dispatchers.IO) { Maps.downloadTrails(t, true) } }) { Text("Use mobile data") }
            }
        }
    }
}

@Composable
fun PlanBottom(p: PlanState, fix: Fix?) {
    val go = LocalGo.current
    val scope = rememberCoroutineScope(); var naming by remember { mutableStateOf(false) }; var leave by remember { mutableStateOf(false) }; var name by remember { mutableStateOf("") }
    Card2 {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Level.entries.forEach { l -> FilterChip(p.level == l && !p.straight, { if (p.straight) Planner.setStraight(false); Planner.setLevel(l) }, { Text(l.label) }, enabled = !p.busy) }
            FilterChip(p.straight, { Planner.setStraight(!p.straight) }, { Text("Straight") }, enabled = !p.busy)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ if (p.legs.isEmpty()) Planner.close() else leave = true }) { Icon(Icons.Rounded.Close, "Stop planning") }
            IconButton({ Planner.undo() }, enabled = p.stops.isNotEmpty() && !p.busy) { Icon(Icons.AutoMirrored.Rounded.Undo, "Undo last point") }
            if (p.stops.isEmpty()) TextButton({ fix?.let { Planner.tap(it.point) } }, enabled = fix != null) { Text("Start where I am") }
            else TextButton({ Planner.backToStart() }, enabled = p.stops.size > 1 && !p.busy) { Text("Back to start") }
            Spacer(Modifier.weight(1f))
            Button({ naming = true }, enabled = p.legs.isNotEmpty() && !p.busy) { Text("Save") }
        }
    }
    if (leave) Confirm("Discard this plan?", "The route you drew is not saved.", "Discard", { leave = false }) { Planner.close() }
    if (naming) AlertDialog({ naming = false }, title = { Text("Save route") }, text = {
        Column {
            OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Name") })
            Text("Trails can be closed or wrongly mapped, and unrated paths can be hard. Check the route against another source.", color = Muted, modifier = Modifier.padding(top = 12.dp))
        }
    }, confirmButton = { Button({ naming = false; scope.launch { go.say(if (withContext(Dispatchers.IO) { Planner.save(name.trim()) }) "Route saved. You are now following it." else "Could not save the route") } }) { Text("Save and follow") } },
        dismissButton = { TextButton({ naming = false }) { Text("Cancel") } })
}
