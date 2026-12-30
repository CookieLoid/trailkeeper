package app.trailkeeper.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trailkeeper.core.Effort
import app.trailkeeper.core.Format
import app.trailkeeper.core.MapCatalog
import app.trailkeeper.core.MapEntry
import app.trailkeeper.core.Routing
import app.trailkeeper.data.InstalledMap
import app.trailkeeper.data.Job
import app.trailkeeper.data.Maps
import app.trailkeeper.data.Outdoors
import app.trailkeeper.data.Planner
import app.trailkeeper.data.OnlineMap
import app.trailkeeper.data.Prefs
import app.trailkeeper.data.Relief
import app.trailkeeper.data.Store
import app.trailkeeper.track.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun size(b: Long) = if (b >= 1L shl 30) String.format(java.util.Locale.US, "%.1f GB", b / (1L shl 30).toDouble()) else "${b shr 20} MB"

@Composable
fun RoutesScreen(onImport: (Uri) -> Unit) {
    val go = LocalGo.current; val o by Prefs.options.collectAsStateWithLifecycle()
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val routes by Store.routes.collectAsStateWithLifecycle(); val tracks by Store.tracks.collectAsStateWithLifecycle()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(onImport) }
    var saving by remember { mutableStateOf<String?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/gpx+xml")) { uri ->
        val id = saving; if (uri != null && id != null) scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { Store.exportTrack(id, uri) }.isSuccess }
            go.say(if (ok) "GPX saved" else "Could not save the file")
        }
    }
    var remove by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Store.refresh() } }
    Page("Routes") {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { Button({ Planner.start(); go.to(Tab.MAP) }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Icon(Icons.Rounded.EditLocationAlt, null); Spacer(Modifier.width(8.dp)); Text("Plan a route") } }
            item { OutlinedButton({ pick.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Icon(Icons.Rounded.FileOpen, null); Spacer(Modifier.width(8.dp)); Text("Import a GPX file") } }
            if (routes.isEmpty()) item { Text("Plan a route on the map, or import a GPX from a trail site. You can also open a GPX file straight from Downloads.", color = Muted); if (o.tips) TextButton({ go.open(Over.Read("choose")) }, contentPadding = PaddingValues(0.dp)) { Text("How to choose a route that fits") } }
            items(routes, key = { "r${it.id}" }) { r ->
                Card2 {
                    Text(r.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(Format.distance(r.lengthM) + (r.ascentM?.let { ", ${Format.height(it)} climb" } ?: ", no height data"), color = Muted)
                    val ms = r.walkMs(o.walkKmh); Text("${Effort.of(ms).label.removeSuffix(" Most people split this.").removeSuffix(".")}, ${if (r.ascentM == null) "at least" else "about"} ${Format.duration(Routing.withBreaks(ms))} with breaks", color = Muted)
                    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button({ Session.follow(r.id); go.to(Tab.MAP) }) { Text("Follow") }
                        Spacer(Modifier.weight(1f))
                        IconButton({ remove = r.name to { if (Prefs.activeRoute == r.id) Session.unfollow(); Store.deleteRoute(r.id) } }) { Icon(Icons.Rounded.DeleteOutline, "Delete route", tint = Muted) }
                    }
                }
            }
            item { Text("Recorded treks", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 12.dp)) }
            if (tracks.isEmpty()) item { Text("Finished recordings appear here.", color = Muted) }
            items(tracks, key = { "t${it.id}" }) { t ->
                Card2 {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(t.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        IconButton({ remove = t.name to { Store.deleteTrack(t.id) } }) { Icon(Icons.Rounded.DeleteOutline, "Delete trek", tint = Muted) }
                    }
                    Text("${Format.distance(t.distanceM)}, ${Format.height(t.ascentM)} climb, ${Format.duration(t.durationMs)}", color = Muted)
                    FlowRow(Modifier.padding(top = 8.dp)) {
                        OutlinedButton({ saving = t.id; save.launch("trek-${t.id}.gpx") }) { Text("Save GPX") }
                        Spacer(Modifier.width(8.dp)); OutlinedButton({ ctx.startActivity(Store.shareTrack(t.id)) }) { Text("Share") }
                        Spacer(Modifier.width(8.dp)); OutlinedButton({ open(ctx, "https://www.strava.com/upload/select") }) { Text("Strava upload") }
                    }
                }
            }
            if (tracks.isNotEmpty()) item { Text("For Strava: save the GPX, open the upload page, then pick that file.", color = Muted) }
        }
    }
    remove?.let { (name, act) -> Confirm("Delete $name?", "This cannot be undone.", "Delete", { remove = null }) { act() } }
}

fun open(ctx: android.content.Context, url: String) { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }

@Composable
fun Confirm(title: String, text: String, action: String, close: () -> Unit, go: () -> Unit) = AlertDialog(close, title = { Text(title) }, text = { Text(text) },
    confirmButton = { Button({ close(); go() }) { Text(action) } }, dismissButton = { TextButton(close) { Text("Cancel") } })

@Composable
fun MapsScreen() {
    val scope = rememberCoroutineScope(); val go = LocalGo.current
    val installed by Maps.installed.collectAsStateWithLifecycle(); val jobs by Maps.jobs.collectAsStateWithLifecycle()
    var region by remember { mutableStateOf("europe") }; var list by remember { mutableStateOf<List<MapEntry>?>(null) }
    var failed by remember { mutableStateOf(false) }; var search by remember { mutableStateOf("") }; val o by Prefs.options.collectAsStateWithLifecycle(); val mobile = o.mobileDownloads
    val relief by Relief.state.collectAsStateWithLifecycle(); val heights by Relief.ready.collectAsStateWithLifecycle()
    var remove by remember { mutableStateOf<InstalledMap?>(null) }; var attempt by remember { mutableIntStateOf(0) }
    val trails by Maps.trails.collectAsStateWithLifecycle(); var removeTrail by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(region, attempt) { list = null; failed = false; runCatching { Maps.catalog(region) }.onSuccess { list = it }.onFailure { failed = true } }
    Page("Offline maps", "${size(Maps.freeBytes())} free on this phone", go.back) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { Text("Made for hiking, with trails, difficulty, contour lines and water.", color = Muted) }
            if (o.relief && relief.want > 0 && relief.phase != Relief.Phase.DONE) item { Card2 {
                Title("Relief for your maps")
                LinearProgressIndicator({ relief.got.toFloat() / relief.want }, Modifier.fillMaxWidth().padding(vertical = 8.dp))
                Text("${relief.got} of ${relief.want} areas. " + when (relief.phase) {
                    Relief.Phase.WORKING, Relief.Phase.DONE -> "Downloading while the app is open, usually 7 to 17 MB each."
                    Relief.Phase.WAITING -> if (mobile) "Continues when you have a connection." else "Continues on Wi-Fi."
                    Relief.Phase.FULL -> "Free up storage to continue."
                    Relief.Phase.FAILED -> "The download keeps failing. It tries again when you reopen the app."
                }, color = Muted)
            } }
            if (installed.isNotEmpty()) item { Text("On this phone", style = MaterialTheme.typography.titleLarge) }
            items(installed, key = { it.file.name }) { m ->
                Card2 {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.CheckCircle, null, tint = Good); Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) { Text(m.title, fontWeight = FontWeight.SemiBold); Text("${size(m.bytes)}, works offline" + if (o.relief && Relief.of(m).all { it in heights }) ", with relief" else "", color = Muted) }
                        IconButton({ remove = m }) { Icon(Icons.Rounded.DeleteOutline, "Delete map", tint = Muted) }
                    }
                    val rules = remember(m) { Outdoors.laws.of(Outdoors.laws.codes(m.file.nameWithoutExtension)) }
                    rules.singleOrNull()?.let { Text("Camping: " + it.short, color = Muted, modifier = Modifier.padding(top = 8.dp)) }
                    TextButton({ go.open(Over.Laws(rules)) }, contentPadding = PaddingValues(0.dp)) { Text(if (rules.isEmpty()) "Camping rules not checked for this map" else "Camping rules") }
                }
            }
            if (trails.isNotEmpty()) {
                item { Text("Trail data for planning", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 8.dp)) }
                items(trails.toList(), key = { "s" + it.first }) { (tile, bytes) ->
                    Card2 {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) { Text(Routing.describe(tile), fontWeight = FontWeight.SemiBold); Text("${size(bytes)}, works offline", color = Muted) }
                            IconButton({ removeTrail = tile }) { Icon(Icons.Rounded.DeleteOutline, "Delete trail data", tint = Muted) }
                        }
                    }
                }
            }
            item { Text("Download", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 8.dp)) }
            item { Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { MapCatalog.regions.forEach { (id, name) -> FilterChip(region == id, { region = id }, { Text(name) }) } } }
            item { OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), placeholder = { Text("Search, for example Belgium") }, singleLine = true, leadingIcon = { Icon(Icons.Rounded.Search, null) }) }
            item { Row(verticalAlignment = Alignment.CenterVertically) { Text("Allow mobile data", Modifier.weight(1f)); Switch(mobile, { v -> Prefs.update { it.copy(mobileDownloads = v) }; OnlineMap.check() }) } }
            when {
                failed -> item { Card2 { Text("Could not load the map list. Check your internet connection."); TextButton({ attempt++ }) { Text("Try again") } } }
                list == null -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                else -> items(list!!.filter { it.title.contains(search.trim(), true) }, key = { it.region + it.file }) { e ->
                    val have = installed.any { it.file.nameWithoutExtension == e.file.removeSuffix(".zip") }; val job = jobs[e.file]
                    Card2 {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(e.title, fontWeight = FontWeight.SemiBold)
                                val newer = have && (Prefs.mapDate(e.file) ?: e.date) < e.date
                                Text("${size(e.bytes)}, ${if (newer) "update from" else "made"} ${e.date}", color = if (newer) Warn else Muted)
                            }
                            if (job is Job.Downloading) TextButton({ Maps.cancel(e.file) }) { Text("Cancel") }
                            else if (job !is Job.Unpacking) FilledTonalButton({ scope.launch(Dispatchers.IO) { Maps.download(e, mobile) } }) { Text(if (have) "Update" else "Download") }
                        }
                        when (job) {
                            is Job.Downloading -> {
                                if (job.total > 0) LinearProgressIndicator({ (job.done.toFloat() / job.total).coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(top = 8.dp))
                                Text(if (job.waiting) "Waiting for ${if (mobile) "a connection" else "Wi-Fi"}" else "${size(job.done)} of ${size(job.total)}", color = Muted)
                            }
                            is Job.Unpacking -> { LinearProgressIndicator({ job.percent / 100f }, Modifier.fillMaxWidth().padding(top = 8.dp)); Text("Installing. You can use the rest of the app.", color = Muted) }
                            is Job.Failed -> Text(job.why, color = Warn)
                            null -> {}
                        }
                    }
                }
            }
            item { Text("Maps by OpenAndroMaps, from OpenStreetMap contributors. Style based on Elevate by Tobias Kühn. Details are in Settings.", color = Muted, style = MaterialTheme.typography.bodySmall) }
        }
    }
    removeTrail?.let { t -> Confirm("Delete this trail data?", "You can still follow saved routes, but not plan new ones here offline.", "Delete", { removeTrail = null }) { Maps.deleteTrails(t) } }
    remove?.let { m -> Confirm("Delete ${m.title}?", "You need internet to download it again.", "Delete", { remove = null }) { Maps.delete(m) } }
}
