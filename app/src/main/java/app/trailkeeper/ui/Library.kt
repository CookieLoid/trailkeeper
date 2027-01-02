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
import app.trailkeeper.core.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun size(b: Long) = if (b >= 1L shl 30) Format.number(b / (1L shl 30).toDouble(), 1) + " GB" else "${b shr 20} MB"

fun open(ctx: android.content.Context, url: String) { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }

@Composable
fun Confirm(title: String, text: String, action: String, close: () -> Unit, go: () -> Unit) = AlertDialog(close, title = { Text(title) }, text = { Text(text) },
    confirmButton = { Button({ close(); go() }) { Text(action) } }, dismissButton = { TextButton(close) { Text(tr("Cancel")) } })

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
    Page(tr("Offline maps"), tr("{0} free on this phone", size(Maps.freeBytes())), go.back) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { Text(tr("Made for hiking, with trails, difficulty, contour lines and water."), color = Muted) }
            if (o.relief && relief.want > 0 && relief.phase != Relief.Phase.DONE) item { Card2 {
                Title(tr("Relief for your maps"))
                LinearProgressIndicator({ relief.got.toFloat() / relief.want }, Modifier.fillMaxWidth().padding(vertical = 8.dp))
                Text(tr("{0} of {1} areas.", relief.got, relief.want) + " " + when (relief.phase) {
                    Relief.Phase.WORKING, Relief.Phase.DONE -> tr("Downloading while the app is open, usually 7 to 17 MB each.")
                    Relief.Phase.WAITING -> if (mobile) tr("Continues when you have a connection.") else tr("Continues on Wi-Fi.")
                    Relief.Phase.FULL -> tr("Free up storage to continue.")
                    Relief.Phase.FAILED -> tr("The download keeps failing. It tries again when you reopen the app.")
                }, color = Muted)
            } }
            if (installed.isNotEmpty()) item { Text(tr("On this phone"), style = MaterialTheme.typography.titleLarge) }
            items(installed, key = { it.file.name }) { m ->
                Card2 {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.CheckCircle, null, tint = Good); Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) { Text(MapCatalog.local(m.title), fontWeight = FontWeight.SemiBold); Text(if (o.relief && Relief.of(m).all { it in heights }) tr("{0}, works offline, with relief", size(m.bytes)) else tr("{0}, works offline", size(m.bytes)), color = Muted) }
                        IconButton({ remove = m }) { Icon(Icons.Rounded.DeleteOutline, tr("Delete map"), tint = Muted) }
                    }
                    val rules = remember(m) { Outdoors.laws.of(Outdoors.laws.codes(m.file.nameWithoutExtension)) }
                    rules.singleOrNull()?.let { Text(tr("Camping: {0}", it.short), color = Muted, modifier = Modifier.padding(top = 8.dp)) }
                    TextButton({ go.open(Over.Laws(rules)) }, contentPadding = PaddingValues(0.dp)) { Text(if (rules.isEmpty()) tr("Camping rules not checked for this map") else tr("Camping rules")) }
                    // Without this, planning far from home would only give straight lines, and there may be no signal to get it then.
                    val need = m.trails.filter { it !in trails }; val busy = need.mapNotNull { jobs["$it.rd5"] as? Job.Downloading }
                    if (busy.isNotEmpty()) { val all = busy.sumOf { it.total }.coerceAtLeast(1); LinearProgressIndicator({ (busy.sumOf { it.done }.toFloat() / all).coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(vertical = 8.dp)); Text(if (busy.all { it.waiting }) (if (mobile) tr("Waiting for a connection") else tr("Waiting for Wi-Fi")) else tr("{0} of {1}", size(busy.sumOf { it.done }), size(all)), color = Muted) }
                    else if (need.size in 1..8) {
                        Text(tr("To draw routes along real paths anywhere on this map, get the trail data too: {0} files, often up to 250 MB each.", need.size), color = Muted, modifier = Modifier.padding(top = 4.dp))
                        need.firstNotNullOfOrNull { jobs["$it.rd5"] as? Job.Failed }?.let { Text(it.text, color = Warn) }
                        TextButton({ scope.launch(Dispatchers.IO) { need.forEach { Maps.downloadTrails(it, mobile) } } }, contentPadding = PaddingValues(0.dp)) { Text(tr("Get trail data")) }
                    }
                }
            }
            if (trails.isNotEmpty()) {
                item { Text(tr("Trail data for planning"), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 8.dp)) }
                items(trails.toList(), key = { "s" + it.first }) { (tile, bytes) ->
                    Card2 {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) { Text(Routing.describe(tile), fontWeight = FontWeight.SemiBold); Text(tr("{0}, works offline", size(bytes)), color = Muted) }
                            IconButton({ removeTrail = tile }) { Icon(Icons.Rounded.DeleteOutline, tr("Delete trail data"), tint = Muted) }
                        }
                    }
                }
            }
            item { Text(tr("Download"), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 8.dp)) }
            item { Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { MapCatalog.regions.forEach { (id, name) -> FilterChip(region == id, { region = id }, { Text(tr(name)) }) } } }
            item { OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), placeholder = { Text(tr("Search, for example Belgium")) }, singleLine = true, leadingIcon = { Icon(Icons.Rounded.Search, null) }) }
            item { Row(verticalAlignment = Alignment.CenterVertically) { Text(tr("Allow mobile data"), Modifier.weight(1f)); Switch(mobile, { v -> Prefs.update { it.copy(mobileDownloads = v) }; OnlineMap.check() }) } }
            when {
                failed -> item { Card2 { Text(tr("Could not load the map list. Check your internet connection.")); TextButton({ attempt++ }) { Text(tr("Try again")) } } }
                list == null -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                else -> items(list!!.filter { MapCatalog.matches(it.title, search) }, key = { it.region + it.file }) { e ->
                    val have = installed.any { it.file.nameWithoutExtension == e.file.removeSuffix(".zip") }; val job = jobs[e.file]
                    Card2 {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(MapCatalog.local(e.title), fontWeight = FontWeight.SemiBold)
                                val newer = have && (Prefs.mapDate(e.file) ?: e.date) < e.date
                                Text(if (newer) tr("{0}, update from {1}", size(e.bytes), e.date) else tr("{0}, made {1}", size(e.bytes), e.date), color = if (newer) Warn else Muted)
                            }
                            if (job is Job.Downloading) TextButton({ Maps.cancel(e.file) }) { Text(tr("Cancel")) }
                            else if (job !is Job.Unpacking) FilledTonalButton({ scope.launch(Dispatchers.IO) { Maps.download(e, mobile) } }) { Text(if (have) tr("Update") else tr("Download")) }
                        }
                        when (job) {
                            is Job.Downloading -> {
                                if (job.total > 0) LinearProgressIndicator({ (job.done.toFloat() / job.total).coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(top = 8.dp))
                                Text(if (job.waiting) (if (mobile) tr("Waiting for a connection") else tr("Waiting for Wi-Fi")) else tr("{0} of {1}", size(job.done), size(job.total)), color = Muted)
                            }
                            is Job.Unpacking -> { LinearProgressIndicator({ job.percent / 100f }, Modifier.fillMaxWidth().padding(top = 8.dp)); Text(tr("Installing. You can use the rest of the app."), color = Muted) }
                            is Job.Failed -> Text(job.text, color = Warn)
                            null -> {}
                        }
                    }
                }
            }
            item { Text(tr("Maps by OpenAndroMaps, from OpenStreetMap contributors. Style based on Elevate by Tobias Kühn. Details are in Settings."), color = Muted, style = MaterialTheme.typography.bodySmall) }
        }
    }
    removeTrail?.let { t -> Confirm(tr("Delete this trail data?"), tr("You can still follow saved routes, but not plan new ones here offline."), tr("Delete"), { removeTrail = null }) { Maps.deleteTrails(t) } }
    remove?.let { m -> Confirm(tr("Delete {0}?", MapCatalog.local(m.title)), tr("You need internet to download it again."), tr("Delete"), { remove = null }) { Maps.delete(m) } }
}
