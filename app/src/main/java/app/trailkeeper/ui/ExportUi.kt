package app.trailkeeper.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trailkeeper.core.GarminDetail
import app.trailkeeper.core.GarminMap
import app.trailkeeper.core.Gpx
import app.trailkeeper.core.MapScale
import app.trailkeeper.core.PaperSize
import app.trailkeeper.core.SheetPlan
import app.trailkeeper.core.Words
import app.trailkeeper.core.tr
import app.trailkeeper.data.ExportKind
import app.trailkeeper.data.ExportState
import app.trailkeeper.data.Exporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Choosing what goes on paper or to a Garmin. The orange frames on the map show exactly what you get. */
@Composable
fun ExportPanel(surface: MapSurface, route: Gpx?, most: Dp) {
    val go = LocalGo.current; val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val c by Exporter.choice.collectAsStateWithLifecycle(); val state by Exporter.state.collectAsStateWithLifecycle(); val along = c.alongRoute && route != null; val busy = state is ExportState.Busy
    BackHandler { Exporter.close() }
    DisposableEffect(Unit) { surface.follow = false; surface.sit(0.27f); onDispose { surface.showFrames(null); surface.sit(0.5f); surface.view.keepScreenOn = false } }
    LaunchedEffect(busy) { surface.view.keepScreenOn = busy }
    // Dragging the map moves the frames, except when they follow a route.
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(c, route) {
        // A route you just opened first gets its own close-up. Wait for that, or the frames would be out of view.
        if (first && along) delay(500); first = false
        val fixed = if (along) Exporter.frames(c, surface.center(), route!!.points) else null
        surface.showFrames { m -> fixed ?: Exporter.frames(c, m, null) }; surface.fit((fixed ?: Exporter.frames(c, surface.center(), null)).flatten(), along)
    }
    val parts = remember(c, route) { if (c.kind == ExportKind.PAPER) Exporter.sheets(c, surface.center(), route?.points).size else Exporter.pictures(c, surface.center(), route?.points).size }
    Card2 {
        Row(verticalAlignment = Alignment.CenterVertically) { Text(tr("Print or Garmin"), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge); IconButton({ Exporter.close() }) { Icon(Icons.Rounded.Close, tr("Close")) } }
        (state as? ExportState.Busy)?.let { b ->
            Text(if (c.kind == ExportKind.PAPER) tr("Drawing your map. Keep the app open.") else tr("Drawing your Garmin map. Keep the app open."), color = Muted, modifier = Modifier.padding(bottom = 10.dp))
            LinearProgressIndicator({ b.done.toFloat() / b.of.coerceAtLeast(1) }, Modifier.fillMaxWidth())
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) { Text("${b.done * 100 / b.of.coerceAtLeast(1)} %", Modifier.weight(1f)); TextButton({ Exporter.back() }) { Text(tr("Cancel")) } }
            return@Card2
        }
        fun paper(f: (SheetPlan) -> SheetPlan) = Exporter.choice.let { it.value = c.copy(sheets = f(c.sheets)) }
        val s = c.sheets; val big = c.kind == ExportKind.PAPER && parts > SheetPlan.MOST || c.kind == ExportKind.GARMIN && parts > GarminMap.MOST
        Column(Modifier.heightIn(max = most).verticalScroll(rememberScrollState())) {
            Strip(ExportKind.entries, c.kind, { if (it == ExportKind.PAPER) tr("On paper") else tr("For Garmin") }) { Exporter.choice.value = c.copy(kind = it) }
            if (route != null) Strip(listOf(true, false), along, { if (it) tr("Whole route") else tr("This part of the map") }) { Exporter.choice.value = c.copy(alongRoute = it) }
            if (c.kind == ExportKind.PAPER) {
                Small(tr("Scale")); Strip(MapScale.entries, s.scale, { it.label }) { v -> paper { it.copy(scale = v) } }; Text(tr("1 cm is {0} m.", s.scale.n / 100) + " " + s.scale.use, color = Muted, style = MaterialTheme.typography.bodyMedium)
                Small(tr("Paper")); Strip(PaperSize.entries, s.paper, { it.label }) { v -> paper { it.copy(paper = v) } }; Strip(listOf(false, true), s.landscape, { if (it) tr("Landscape") else tr("Portrait") }) { v -> paper { it.copy(landscape = v) } }
                if (!along) { Small(tr("Sheets")); Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) { Count(tr("across"), s.cols) { v -> paper { it.copy(cols = v) } }; Count(tr("down"), s.rows) { v -> paper { it.copy(rows = v) } } } }
                Toggle(tr("Explain the symbols"), tr("An extra page, for the back of the map."), c.legend) { Exporter.choice.value = c.copy(legend = it) }
            } else {
                Small(tr("Detail")); Strip(GarminDetail.entries, c.detail, { it.label }) { Exporter.choice.value = c.copy(detail = it) }
                if (!along) { Small(tr("Size")); Strip(listOf(5, 10, 20, 30, 50), c.km, { "$it km" }) { Exporter.choice.value = c.copy(km = it) } }
                Text(when { parts > GarminMap.MOST -> tr("{0} pictures. That is more than any Garmin takes, so choose less.", parts); parts > GarminMap.SMALL -> tr("{0} pictures, about {1}. Only newer devices take more than 100, such as the GPSMAP 67i.", parts, size(parts)); else -> tr("{0} pictures, about {1}. Fits on every Garmin that can show your own maps.", parts, size(parts)) }, color = if (parts > GarminMap.SMALL) Warn else Muted, modifier = Modifier.padding(top = 6.dp))
                Text(tr("For inReach devices with a map screen, such as the GPSMAP 66i and 67i and the Montana 700i."), color = Muted, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
                Text(tr("inReach Mini or Messenger?"), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
                Text(if (route != null) tr("Those cannot show a map of your own, but the Mini can guide you along a route.") else tr("Those cannot show a map of your own, but the Mini can guide you along a route. Open a route first and choose Print or Garmin there."), color = Muted, style = MaterialTheme.typography.bodyMedium)
                if (route != null) OutlinedButton({ scope.launch { runCatching { withContext(Dispatchers.IO) { Exporter.inReach(route) } }.onSuccess { ctx.share(it, "application/gpx+xml", tr("Open with Garmin Explore")) }.onFailure { go.say(tr("Could not make the file")) } } }, Modifier.padding(top = 6.dp)) { Text(tr("Send route to Garmin Explore")) }
            }
        }
        (state as? ExportState.Failed)?.let { Text(it.why, color = Danger, modifier = Modifier.padding(top = 8.dp)) }
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (c.kind == ExportKind.GARMIN) tr("{0} pictures", parts) else { val (w, h) = s.km; if (big) tr("{0} sheets is too much", parts) else (if (parts == 1) tr("1 sheet") else tr("{0} sheets", parts)) + if (along) "" else ", " + String.format(Words.lang.locale, "%.1f × %.1f km", w, h) }, Modifier.weight(1f), color = if (big) Danger else Paper)
            Button({ Exporter.start(surface.center(), route) }, enabled = !big && parts > 0) { Text(if (c.kind == ExportKind.PAPER) tr("Make PDF") else tr("Make map")) }
        }
    }
    (state as? ExportState.Ready)?.let { Ready(it) }
}

private fun size(pictures: Int) = "${(pictures * 23 + 99) / 100} MB"
@Composable private fun Small(t: String) = Text(t, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
/** One line of choices that slides sideways, to keep the panel low. */
@Composable private fun <T> Strip(all: List<T>, now: T, label: (T) -> String, set: (T) -> Unit) = Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { all.forEach { FilterChip(it == now, { set(it) }, { Text(label(it)) }) } }
@Composable private fun Count(what: String, n: Int, set: (Int) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    IconButton({ set(n - 1) }, enabled = n > 1) { Icon(Icons.Rounded.Remove, tr("Fewer sheets {0}", what)) }; Text("$n $what"); IconButton({ set(n + 1) }, enabled = n < 6) { Icon(Icons.Rounded.Add, tr("More sheets {0}", what)) }
}

@Composable
private fun Ready(r: ExportState.Ready) {
    val ctx = LocalContext.current; val go = LocalGo.current; val scope = rememberCoroutineScope(); val paper = r.kind == ExportKind.PAPER; val type = if (paper) "application/pdf" else "application/vnd.google-earth.kmz"
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(type)) { uri -> if (uri != null) scope.launch { go.say(if (withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.openOutputStream(uri, "wt")!!.use { o -> r.file.inputStream().use { it.copyTo(o) } } }.getOrNull() == r.file.length() }) tr("Saved") else tr("Could not save the file")) } }
    AlertDialog({ Exporter.back() }, title = { Text(if (paper) tr("Your map is ready to print") else tr("Your Garmin map is ready")) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("${r.file.name}, ${String.format(Words.lang.locale, "%.1f", r.file.length() / 1048576.0)} MB", color = Muted)
            if (paper) {
                Text(tr("Print at 100 % or Actual size, never Fit to page. Then measure the check line under the map. If it is right, every distance is right."), modifier = Modifier.padding(top = 10.dp))
                Text(tr("Paper gets wet. Use waterproof paper in a laser printer, or carry the map in a clear bag."), color = Muted, modifier = Modifier.padding(top = 8.dp))
            } else {
                Text(tr("1. Save the file and copy it to a computer.\n2. Connect the Garmin with a cable.\n3. Put the file in the folder Garmin, then CustomMaps. Make that folder if it is not there.\n4. On the Garmin, switch the map on in the map settings."), modifier = Modifier.padding(top = 10.dp))
                Text(tr("Try it at home first. This has not been tested on every Garmin."), color = Warn, modifier = Modifier.padding(top = 8.dp))
            }
            Spacer(Modifier.height(12.dp))
            if (paper) Button({ ctx.print(r) }, Modifier.fillMaxWidth()) { Icon(Icons.Rounded.Print, null); Spacer(Modifier.width(8.dp)); Text(tr("Print")) }
            OutlinedButton({ save.launch(r.file.name) }, Modifier.fillMaxWidth()) { Icon(Icons.Rounded.SaveAlt, null); Spacer(Modifier.width(8.dp)); Text(tr("Save on this phone")) }
            OutlinedButton({ ctx.share(r.file, type, tr("Share the map")) }, Modifier.fillMaxWidth()) { Icon(Icons.Rounded.Share, null); Spacer(Modifier.width(8.dp)); Text(tr("Share")) }
        }
    }, confirmButton = { TextButton({ Exporter.close() }) { Text(tr("Done")) } }, dismissButton = { TextButton({ Exporter.back() }) { Text(tr("Change something")) } })
}

private fun Context.share(f: File, type: String, title: String) {
    val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
    go(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), title))
}

/** Hands the finished PDF to Android as it is, with the right paper chosen and no extra margins. */
private fun Context.print(r: ExportState.Ready) {
    val p = r.plan.paper; val size = when (p) { PaperSize.A5 -> PrintAttributes.MediaSize.ISO_A5; PaperSize.A4 -> PrintAttributes.MediaSize.ISO_A4; PaperSize.A3 -> PrintAttributes.MediaSize.ISO_A3; PaperSize.A2 -> PrintAttributes.MediaSize.ISO_A2; PaperSize.A1 -> PrintAttributes.MediaSize.ISO_A1; PaperSize.A0 -> PrintAttributes.MediaSize.ISO_A0; PaperSize.LETTER -> PrintAttributes.MediaSize.NA_LETTER; PaperSize.LEGAL -> PrintAttributes.MediaSize.NA_LEGAL; PaperSize.TABLOID -> PrintAttributes.MediaSize.NA_TABLOID }
    val a = PrintAttributes.Builder().setMediaSize(if (r.plan.landscape) size.asLandscape() else size.asPortrait()).setColorMode(PrintAttributes.COLOR_MODE_COLOR).setMinMargins(PrintAttributes.Margins.NO_MARGINS).build()
    runCatching { getSystemService(PrintManager::class.java).print(r.file.nameWithoutExtension, object : PrintDocumentAdapter() {
        override fun onLayout(old: PrintAttributes?, new: PrintAttributes?, cancel: CancellationSignal?, done: LayoutResultCallback, extras: Bundle?) = done.onLayoutFinished(PrintDocumentInfo.Builder(r.file.name).setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).setPageCount(PrintDocumentInfo.PAGE_COUNT_UNKNOWN).build(), old != new)
        override fun onWrite(pages: Array<out PageRange>?, to: ParcelFileDescriptor, cancel: CancellationSignal?, done: WriteResultCallback) {
            try { ParcelFileDescriptor.AutoCloseOutputStream(to).use { o -> r.file.inputStream().use { it.copyTo(o) } }; done.onWriteFinished(arrayOf(PageRange.ALL_PAGES)) } catch (e: Exception) { done.onWriteFailed(tr("Could not read the map")) }
        }
    }, a) }
}
