package app.trailkeeper.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trailkeeper.core.Article
import app.trailkeeper.core.Experience
import app.trailkeeper.data.Outdoors
import app.trailkeeper.data.Prefs

/** Shown once. One question, so the app can explain more to newcomers and stay out of the way of experts. */
@Composable
fun WelcomeScreen(done: (Experience) -> Unit) {
    val o by Prefs.options.collectAsStateWithLifecycle(); var pick by remember { mutableStateOf<Experience?>(null) }
    Page("Welcome to Trailkeeper", "Maps, routes and your position, also without signal", bare = true) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Head("How much have you hiked?")
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Experience.entries.forEach { e ->
                    Surface(Modifier.fillMaxWidth().selectable(pick == e, role = Role.RadioButton) { pick = e }, color = if (pick == e) Line else Panel, contentColor = Paper, shape = MaterialTheme.shapes.large) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) { Text(e.label, fontWeight = FontWeight.SemiBold); Text(e.detail, color = Muted) }
                            RadioButton(pick == e, null)
                        }
                    }
                }
            }
            Text("This sets a trail level and walking speed to start with. You can change everything in Settings.", color = Muted)
            Choices(listOf(false, true), o.miles, { if (it) "Miles and feet" else "Kilometres and metres" }) { v -> Prefs.update { it.copy(miles = v) } }
            Card2 {
                Title("Good to know")
                Text("No account and no tracking. Your treks stay on this phone until you share them.", color = Muted, modifier = Modifier.padding(top = 4.dp))
                Text("Next, Android asks for your location. Choose Precise, so the map can show where you are.", color = Muted, modifier = Modifier.padding(top = 8.dp))
                Text("A phone can break or run empty. On serious routes, also carry a paper map and compass.", color = Muted, modifier = Modifier.padding(top = 8.dp))
            }
        }
        Button({ pick?.let(done) }, Modifier.fillMaxWidth().padding(vertical = 12.dp).heightIn(min = 52.dp).navigationBarsPadding(), enabled = pick != null) { Text("Continue") }
    }
}

@Composable
fun GuideScreen() {
    val go = LocalGo.current; val o by Prefs.options.collectAsStateWithLifecycle(); val packed by Prefs.packed.collectAsStateWithLifecycle()
    var level by remember { mutableStateOf(o.experience) }; val g = Outdoors.guide
    val shown = g.articles.filter { level == null || level in it.levels }
    Page("Guide", "Works offline, checked ${g.checked}") {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Experience.entries.forEach { e -> FilterChip(level == e, { level = e }, { Text(when (e) { Experience.NEW -> "New"; Experience.REGULAR -> "Regular"; Experience.ALPINE -> "Mountaineer" }) }) }
                FilterChip(level == null, { level = null }, { Text("Everything") })
            } }
            // What you need in a hurry always comes first.
            shown.groupBy { it.group }.toList().sortedByDescending { (_, l) -> l.any { it.urgent } }.forEach { (group, list) ->
                item(key = "g$group") { Head(group) }
                if (list.none { it.urgent } && list.any { it.id == "pack" || it.id == "phone" }) {
                    item(key = "packing") { Entry("Packing lists", packedText(packed)) { go.open(Over.Packing) } }
                    item(key = "laws") { Entry("Camping rules", "${Outdoors.laws.all.size} countries, with sources") { go.open(Over.Laws(Outdoors.lawsAt(null))) } }
                }
                items(list, key = { it.id }) { a -> Entry(a.title, a.intro, a.urgent) { go.open(Over.Read(a.id)) } }
            }
            item { Text("Short summaries, not a course or medical advice. Practise the serious parts with people who know them.", color = Muted) }
        }
    }
}
fun packedText(packed: Set<String>): String {
    val lists = Outdoors.guide.packs.filter { p -> p.id == "day" || p.items.any { it.id in packed } }
    return "${lists.sumOf { p -> p.items.count { it.id in packed } }} of ${lists.sumOf { it.items.size }} packed"
}

@Composable
fun Entry(title: String, detail: String, urgent: Boolean = false, open: () -> Unit) = Card2(Modifier.clickable(role = Role.Button, onClick = open)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (urgent) { Icon(Icons.Rounded.MedicalServices, null, tint = Danger); Spacer(Modifier.width(12.dp)) }
        Column(Modifier.weight(1f)) { Text(title, fontWeight = FontWeight.SemiBold); Text(detail, color = Muted) }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Muted)
    }
}

@Composable
fun ArticleScreen(a: Article) {
    val go = LocalGo.current; val ctx = LocalContext.current
    Page(a.title, a.intro, go.back) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (a.urgent) Button({ go.back(); go.to(Tab.SOS) }, Modifier.fillMaxWidth().heightIn(min = 52.dp), colors = ButtonDefaults.buttonColors(Danger, Paper)) { Text("My position and emergency number") }
            if (a.id == "grades") Card2 { Title("Colours on downloaded maps"); Legend() }
            a.parts.forEach { p ->
                Card2 {
                    Title(p.title)
                    p.points.forEach { Row(Modifier.padding(top = 8.dp)) { Text("•", Modifier.width(16.dp), color = Trail); Text(it) } }
                }
            }
            if (a.sources.isNotEmpty()) {
                Text("Sources, checked ${Outdoors.guide.checked}", color = Muted, modifier = Modifier.padding(top = 8.dp))
                Column { a.sources.forEach { s -> TextButton({ open(ctx, s.url) }, contentPadding = PaddingValues(0.dp)) { Text(s.title) } } }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
fun PackingScreen() {
    val go = LocalGo.current; val packed by Prefs.packed.collectAsStateWithLifecycle(); val packs = Outdoors.guide.packs
    var at by remember { mutableStateOf("day") }; val p = packs.first { it.id == at }
    Page("Packing lists", packedText(packed), go.back) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { Choices(packs.map { it.id }, at, { id -> packs.first { it.id == id }.title }) { at = it } }
            item { Text(p.detail, color = Muted) }
            items(p.items, key = { it.id }) { i ->
                val on = i.id in packed
                Surface(Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox) { Prefs.pack(if (it) packed + i.id else packed - i.id) }, color = Panel, contentColor = Paper, shape = MaterialTheme.shapes.medium) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(on, null); Spacer(Modifier.width(12.dp))
                        Column { Text(i.text, color = if (on) Muted else Paper); if (i.why.isNotBlank()) Text(i.why, color = Muted, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
            if (packed.isNotEmpty()) item { TextButton({ Prefs.pack(emptySet()) }) { Text("Untick everything for a new trek") } }
        }
    }
}
