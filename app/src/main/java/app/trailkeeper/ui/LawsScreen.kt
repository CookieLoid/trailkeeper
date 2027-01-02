package app.trailkeeper.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.trailkeeper.core.CampLaw
import app.trailkeeper.core.CampStatus
import app.trailkeeper.data.Outdoors
import app.trailkeeper.core.tr

private val CampStatus.color get() = when (this) { CampStatus.ALLOWED -> Good; CampStatus.LIMITED -> Warn; CampStatus.FORBIDDEN -> Danger }

@Composable
fun LawsScreen(first: List<CampLaw>) {
    val go = LocalGo.current
    var search by remember { mutableStateOf("") }; var open by remember { mutableStateOf(first.singleOrNull()?.code) }
    val rest = Outdoors.laws.all.filter { it !in first && it.name.contains(search.trim(), true) }
    Page(tr("Camping rules"), tr("Checked {0}, works offline", Outdoors.laws.checked), go.back) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { Text(tr("A summary, not legal advice. Local signs, park rules and fire bans always come first."), color = Muted) }
            if (first.isNotEmpty()) {
                item { Text(tr("For your maps"), style = MaterialTheme.typography.titleLarge) }
                items(first, key = { "f" + it.code }) { l -> LawCard(l, open == l.code) { open = if (open == l.code) null else l.code } }
            }
            item { Text(tr("All countries"), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 8.dp)) }
            item { OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), placeholder = { Text(tr("Search a country")) }, singleLine = true, leadingIcon = { Icon(Icons.Rounded.Search, null) }) }
            items(rest, key = { it.code }) { l -> LawCard(l, open == l.code) { open = if (open == l.code) null else l.code } }
            if (rest.isEmpty()) item { Text(tr("Not checked yet. Ask the tourist office or the park before you camp."), color = Muted) }
        }
    }
}

@Composable
private fun LawCard(l: CampLaw, open: Boolean, toggle: () -> Unit) = Card2(Modifier.clickable(onClick = toggle)) {
    val ctx = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(l.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold); Text(l.status.label, color = l.status.color, fontWeight = FontWeight.SemiBold) }
        Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, if (open) tr("Close") else tr("Open"), tint = Muted)
    }
    Text(l.short, modifier = Modifier.padding(top = 4.dp))
    if (l.confidence == "low") Text(tr("Uncertain: we could not confirm this. Ask locally first."), color = Danger, modifier = Modifier.padding(top = 8.dp))
    if (open) {
        if (l.confidence == "medium") Text(tr("Not every rule could be confirmed. Check locally too."), color = Warn, modifier = Modifier.padding(top = 8.dp))
        Rules(tr("Allowed"), l.can, Icons.Rounded.Check, Good); Rules(tr("Not allowed"), l.cannot, Icons.Rounded.Close, Danger)
        if (l.note.isNotBlank()) Text(l.note, color = Muted, modifier = Modifier.padding(top = 12.dp))
        Text(tr("Sources"), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
        l.sources.forEach { s -> TextButton({ open(ctx, s.url) }, contentPadding = PaddingValues(0.dp)) { Text(s.title) } }
    }
}

@Composable
private fun Rules(title: String, rules: List<String>, icon: androidx.compose.ui.graphics.vector.ImageVector, color: androidx.compose.ui.graphics.Color) {
    if (rules.isEmpty()) return
    Text(title, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
    rules.forEach { Row(Modifier.padding(top = 6.dp)) { Icon(icon, null, Modifier.size(20.dp), tint = color); Spacer(Modifier.width(8.dp)); Text(it) } }
}
