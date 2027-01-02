package app.trailkeeper.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trailkeeper.core.Words
import app.trailkeeper.core.tr
import app.trailkeeper.data.Backup
import app.trailkeeper.data.Prefs
import app.trailkeeper.data.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Everything you made in one file, and back again. */
@Composable
fun KeepScreen() {
    val go = LocalGo.current; val scope = rememberCoroutineScope(); val o by Prefs.options.collectAsStateWithLifecycle(); var busy by remember { mutableStateOf(false) }; var last by remember { mutableLongStateOf(Prefs.lastBackup) }
    val routes by Store.routes.collectAsStateWithLifecycle(); val tracks by Store.tracks.collectAsStateWithLifecycle(); LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Store.refresh() } }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri -> if (uri != null) { busy = true; scope.launch { val r = Backup.write(uri); busy = false; last = Prefs.lastBackup; go.say(if (r != null) tr("Back-up saved. Routes: {0}, treks: {1}", r.routes, r.treks) else tr("Could not save the back-up. Try another place.")) } } }
    val read = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) { busy = true; scope.launch { val r = Backup.read(uri); busy = false
        go.say(if (r == null) tr("This is not a back-up of Trailkeeper, or it is damaged.") else if (r.routes + r.treks == 0) tr("Everything in this back-up is already on your phone.") else tr("Restored. Routes: {0}, treks: {1}", r.routes, r.treks)) } } }
    Page(tr("Back-up"), null, go.back) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Card2 {
                Title(tr("Save everything in one file")); Text(tr("Routes: {0}, treks: {1}, with their names, and your settings. Put it where you can reach it without this phone, such as your cloud storage or computer. Maps are not in it, you can download those again.", routes.size, tracks.size), color = Muted, modifier = Modifier.padding(vertical = 8.dp))
                Text(if (last == 0L) tr("You have not made a back-up yet.") else tr("Last back-up: {0}", DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(Words.lang.locale).format(Instant.ofEpochMilli(last).atZone(ZoneId.systemDefault()))), color = if (last == 0L) Warn else Good, fontWeight = FontWeight.SemiBold)
                Button({ save.launch(Backup.fileName()) }, Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 52.dp), enabled = !busy) { Icon(Icons.Rounded.Save, null); Spacer(Modifier.width(8.dp)); Text(tr("Make a back-up")) }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
            }
            Card2 {
                Title(tr("Restore a back-up")); Text(tr("Adds the routes and treks that are not on this phone yet. Nothing you have is replaced."), color = Muted, modifier = Modifier.padding(vertical = 8.dp))
                OutlinedButton({ read.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed")) }, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = !busy) { Icon(Icons.Rounded.FileOpen, null); Spacer(Modifier.width(8.dp)); Text(tr("Choose a back-up file")) }
            }
            Card2 { Toggle(tr("Include in Android's own back-up"), tr("If your phone backs up to your Google account, your routes, treks and settings go along, up to 20 MB. Your track then also lies with Google. Switch it off to keep everything on this phone."), o.phoneBackup) { v -> Prefs.update { it.copy(phoneBackup = v) } } }
        }
    }
}
