package app.trailkeeper.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trailkeeper.core.Article
import app.trailkeeper.core.Experience
import app.trailkeeper.data.Outdoors
import app.trailkeeper.data.Prefs
import app.trailkeeper.core.tr
import kotlinx.coroutines.launch

/** Shown once. One question, so the app can explain more to newcomers and stay out of the way of experts. */
@Composable
fun WelcomeScreen(done: (Experience) -> Unit) {
    val o by Prefs.options.collectAsStateWithLifecycle(); var pick by remember { mutableStateOf<Experience?>(null) }
    Page(tr("Welcome to Trailkeeper"), tr("Maps, routes and your position, also without signal"), bare = true) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Head(tr("How much have you hiked?"))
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
            Text(tr("This sets a trail level and walking speed to start with. You can change everything in Settings."), color = Muted)
            Choices(listOf(false, true), o.miles, { if (it) tr("Miles and feet") else tr("Kilometres and metres") }) { v -> Prefs.update { it.copy(miles = v) } }
            Card2 {
                Title(tr("Good to know"))
                Text(tr("No account and no tracking. Your treks stay on this phone and in its own back-up, until you share them."), color = Muted, modifier = Modifier.padding(top = 4.dp))
                Text(tr("Next, Android asks for your location. Choose Precise, so the map can show where you are."), color = Muted, modifier = Modifier.padding(top = 8.dp))
                Text(tr("A phone can break or run empty. On serious routes, also carry a paper map and compass."), color = Muted, modifier = Modifier.padding(top = 8.dp))
            }
        }
        Button({ pick?.let(done) }, Modifier.fillMaxWidth().padding(vertical = 12.dp).heightIn(min = 52.dp).navigationBarsPadding(), enabled = pick != null) { Text(tr("Continue")) }
    }
}

/** What you chose in the guide. It lives outside the page, so it is still there when you come back from reading. */
private object GuideView {
    private var own: Experience? = null; var level by mutableStateOf<Experience?>(null); private var set = false; val list = LazyListState(); val open = mutableStateMapOf<String, Boolean>()
    /** Starts at your own level, and again when you change that in Settings. */
    fun follow(e: Experience?) { if (!set || own != e) { own = e; level = e; set = true } }
}

private fun icon(id: String): ImageVector = when (id) {
    "emergency" -> Icons.Rounded.Call; "lost" -> Icons.Rounded.WrongLocation; "lightning" -> Icons.Rounded.Bolt; "cold" -> Icons.Rounded.AcUnit; "heat" -> Icons.Rounded.WbSunny
    "first" -> Icons.AutoMirrored.Rounded.DirectionsWalk; "choose" -> Icons.Rounded.Route; "grades" -> Icons.Rounded.Signpost; "pack" -> Icons.Rounded.Backpack; "water" -> Icons.Rounded.WaterDrop
    "phone" -> Icons.Rounded.BatteryChargingFull; "navigate" -> Icons.Rounded.Explore; "nature" -> Icons.Rounded.Forest; "ticks" -> Icons.Rounded.BugReport; "sleep" -> Icons.Rounded.NightShelter
    "feet" -> Icons.Rounded.Healing; "altitude" -> Icons.Rounded.Height; "avalanche" -> Icons.Rounded.SevereCold; "ferrata" -> Icons.Rounded.Link; "glacier" -> Icons.Rounded.Landscape
    else -> Icons.AutoMirrored.Rounded.MenuBook
}

@Composable
fun GuideScreen() {
    val go = LocalGo.current; val o by Prefs.options.collectAsStateWithLifecycle(); val packed by Prefs.packed.collectAsStateWithLifecycle(); val scope = rememberCoroutineScope()
    val g = Outdoors.guide; val v = GuideView
    v.follow(o.experience)
    val level = v.level; val shown = g.articles.filter { level == null || level in it.levels }
    val first = level?.let { l -> g.start.getValue(l).mapNotNull { id -> shown.find { it.id == id } } }.orEmpty()
    val rest = shown.filter { !it.urgent && it !in first }
    Page(tr("Guide"), tr("Works offline, checked {0}", g.checked)) {
        // Outside the list, so it stays in reach and you see the pages below it change.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (Experience.entries + null).forEach { e ->
                FilterChip(level == e, { v.level = e; scope.launch { v.list.scrollToItem(0) } }, { Text(when (e) { Experience.NEW -> tr("New"); Experience.REGULAR -> tr("Regular"); Experience.ALPINE -> tr("Mountaineer"); null -> tr("Everything") }) })
            }
        }
        LazyColumn(state = v.list, verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)) {
            // What you need in a hurry always comes first, but small enough to see the rest.
            item(key = "urgent") { Card2 {
                Text(tr("In an emergency"), fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
                FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    g.articles.filter { it.urgent }.forEach { a -> AssistChip({ go.open(Over.Read(a.id)) }, { Text(a.title) }, leadingIcon = { Icon(icon(a.id), null, Modifier.size(18.dp), tint = Danger) }, colors = AssistChipDefaults.assistChipColors(labelColor = Paper)) }
                }
            } }
            if (first.isNotEmpty()) {
                item(key = "start") { Head(when (level!!) { Experience.NEW -> tr("Your first hikes"); Experience.REGULAR -> tr("For longer treks"); Experience.ALPINE -> tr("For rock, snow and ice") }) }
                items(first, key = { it.id }) { a -> PageRow(a, first.indexOf(a) + 1) { go.open(Over.Read(a.id)) } }
            }
            item(key = "tools") { Head(tr("Lists and rules")) }
            item(key = "packing") { Entry(tr("Packing lists"), packedText(packed)) { go.open(Over.Packing) } }
            item(key = "laws") { Entry(tr("Camping rules"), tr("{0} countries, with sources", Outdoors.laws.all.size)) { go.open(Over.Laws(Outdoors.lawsAt(null))) } }
            if (level == null) rest.groupBy { it.group }.forEach { (group, list) ->
                item(key = "g$group") { Head(group) }; items(list, key = { it.id }) { a -> PageRow(a) { go.open(Over.Read(a.id)) } }
            } else if (rest.isNotEmpty()) { item(key = "more") { Head(tr("Also useful")) }; items(rest, key = { it.id }) { a -> PageRow(a) { go.open(Over.Read(a.id)) } } }
            item { Text(tr("Short summaries, not a course or medical advice. Practise the serious parts with people who know them."), color = Muted, modifier = Modifier.padding(top = 8.dp)) }
        }
    }
}
@Composable
private fun PageRow(a: Article, step: Int? = null, open: () -> Unit) = Surface(open, Modifier.fillMaxWidth(), color = Panel, contentColor = Paper, shape = MaterialTheme.shapes.large) {
    Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon(a.id), null, tint = Trail); Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) { Text(if (step != null) "$step. ${a.title}" else a.title, fontWeight = FontWeight.SemiBold); Text(a.intro, color = Muted, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Muted)
    }
}
fun packedText(packed: Set<String>): String {
    val lists = Outdoors.guide.packs.filter { p -> p.id == "day" || p.items.any { it.id in packed } }
    return tr("{0} of {1} packed", lists.sumOf { p -> p.items.count { it.id in packed } }, lists.sumOf { it.items.size })
}

@Composable
fun Entry(title: String, detail: String, urgent: Boolean = false, open: () -> Unit) = Card2(Modifier.clickable(role = Role.Button, onClick = open)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (urgent) { Icon(Icons.Rounded.MedicalServices, null, tint = Danger); Spacer(Modifier.width(12.dp)) }
        Column(Modifier.weight(1f)) { Text(title, fontWeight = FontWeight.SemiBold); Text(detail, color = Muted) }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = Muted)
    }
}

/** The short version first. The rest folds open, except in an emergency: then every step is there at once. */
@Composable
fun ArticleScreen(a: Article) {
    val go = LocalGo.current; val ctx = LocalContext.current; val open = GuideView.open
    Page(a.title, a.intro, go.back) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (a.urgent) Button({ go.back(); go.to(Tab.SOS) }, Modifier.fillMaxWidth().heightIn(min = 52.dp), colors = ButtonDefaults.buttonColors(Danger, Paper)) { Text(tr("My position and emergency number")) }
            if (a.keys.isNotEmpty()) Card2 {
                a.keys.forEachIndexed { i, k -> Row(Modifier.padding(top = if (i == 0) 0.dp else 12.dp)) {
                    Icon(if (a.urgent) Icons.Rounded.PriorityHigh else Icons.Rounded.CheckCircle, null, Modifier.size(22.dp), tint = if (a.urgent) Danger else Good); Spacer(Modifier.width(12.dp)); Text(k, style = MaterialTheme.typography.bodyLarge)
                } }
            }
            if (a.id == "grades") Card2 { Title(tr("Colours on downloaded maps")); Legend() }
            if (a.id == "pack") Entry(tr("Open the packing lists"), packedText(Prefs.packed.collectAsStateWithLifecycle().value)) { go.open(Over.Packing) }
            if (!a.urgent) Text(tr("More about it"), style = MaterialTheme.typography.titleMedium, color = Muted, modifier = Modifier.padding(top = 4.dp).semantics { heading() })
            a.parts.forEach { p ->
                if (a.urgent) Card2 { Title(p.title); Points(p.points) }
                else { val id = "${a.id}/${p.title}"; Fold(p.title, open[id] == true, { open[id] = it }) { Points(p.points) } }
            }
            val next = Prefs.options.collectAsStateWithLifecycle().value.experience.let { e -> GuideView.level ?: e }?.let { Outdoors.guide.start.getValue(it) }?.let { l -> l.getOrNull(l.indexOf(a.id) + 1).takeIf { a.id in l } }?.let(Outdoors.guide::article)
            if (next != null) OutlinedButton({ go.back(); go.open(Over.Read(next.id)) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Next: ${next.title}") }
            if (a.sources.isNotEmpty()) Fold(tr("Sources, checked {0}", Outdoors.guide.checked), open["${a.id}/sources"] == true, { open["${a.id}/sources"] = it }) {
                a.sources.forEach { s -> TextButton({ open(ctx, s.url) }, contentPadding = PaddingValues(0.dp)) { Text(s.title) } }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
@Composable private fun Points(points: List<String>) = points.forEach { Row(Modifier.padding(top = 8.dp)) { Text("•", Modifier.width(16.dp), color = Trail); Text(it) } }
@Composable
private fun Fold(title: String, open: Boolean, set: (Boolean) -> Unit, content: @Composable ColumnScope.() -> Unit) = Surface(Modifier.fillMaxWidth(), color = Panel, contentColor = Paper, shape = MaterialTheme.shapes.large) {
    Column {
        Row(Modifier.fillMaxWidth().toggleable(open, role = Role.Button, onValueChange = set).semantics { stateDescription = if (open) tr("Expanded") else tr("Collapsed") }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold); Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = Muted)
        }
        if (open) Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), content = content)
    }
}

@Composable
fun PackingScreen() {
    val go = LocalGo.current; val packed by Prefs.packed.collectAsStateWithLifecycle(); val packs = Outdoors.guide.packs
    var at by remember { mutableStateOf("day") }; val p = packs.first { it.id == at }
    Page(tr("Packing lists"), packedText(packed), go.back) {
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
            if (packed.isNotEmpty()) item { TextButton({ Prefs.pack(emptySet()) }) { Text(tr("Untick everything for a new trek")) } }
        }
    }
}
