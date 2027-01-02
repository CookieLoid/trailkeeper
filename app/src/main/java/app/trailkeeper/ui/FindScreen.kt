package app.trailkeeper.ui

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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import app.trailkeeper.core.Fix
import app.trailkeeper.core.Format
import app.trailkeeper.core.GeoPoint
import app.trailkeeper.core.Kind
import app.trailkeeper.core.Kinds
import app.trailkeeper.core.Place
import app.trailkeeper.core.PlaceKind
import app.trailkeeper.core.bearing
import app.trailkeeper.core.distanceM
import app.trailkeeper.core.tr
import app.trailkeeper.data.Nearby
import app.trailkeeper.data.Search
import app.trailkeeper.data.WhatIs
import kotlinx.coroutines.delay

/** Search by name, also without signal. What is close to where you look comes first. */
@Composable
fun FindScreen(around: GeoPoint, fix: Fix?, chosen: (Place) -> Unit) {
    val go = LocalGo.current; var q by remember { mutableStateOf("") }; var found by remember { mutableStateOf<List<Place>?>(null) }; var onMap by remember { mutableStateOf<List<Place>>(emptyList()) }; val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus(); Search.warm() }
    LaunchedEffect(q) {
        if (q.isBlank()) { found = null; onMap = emptyList(); return@LaunchedEffect }
        delay(120); found = Search.places(q, around); if (q.trim().length > 2) { delay(200); onMap = Search.onMap(q, around) } else onMap = emptyList()
    }
    val symbols = WhatIs.symbols; val all = remember(symbols) { Kinds.all(symbols.all) }; val kinds = remember(q, all) { Kinds.find(q, all).take(8) }; var pick by remember(q) { mutableStateOf<Kind?>(null) }; val kind = pick ?: kinds.firstOrNull()
    // Closest to you, unless you are looking at another part of the world.
    val here = remember { fix?.point?.takeIf { distanceM(it, around) < 50_000 } }; val from = here ?: around
    val near by produceState<Nearby.Found?>(null, kind?.name) { value = null; if (kind != null) { delay(350); Nearby.find(kind, from).collect { value = it } } }
    Page(tr("Search"), null, go.back) {
        OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().focusRequester(focus), placeholder = { Text(tr("Village, mountain or drinking water")) }, singleLine = true, leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = if (q.isNotEmpty()) ({ IconButton({ q = "" }) { Icon(Icons.Rounded.Close, tr("Clear search")) } }) else null, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search))
        LazyColumn(Modifier.imePadding(), verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp)) {
            val list = found; val seen = list.orEmpty().map { it.name.lowercase() to it.point }; val extra = onMap.filter { m -> seen.none { (n, p) -> n == m.name.lowercase() && distanceM(p, m.point) < 1500 } }
            if (list == null) item { Text(tr("Works without signal. You can search villages, mountains, passes and huts all over the world. On your downloaded maps it also finds hamlets, springs and rocks close to where you look."), color = Muted); Text(tr("You can also search for a kind of place, such as drinking water, a bus stop or a castle. The closest comes first."), Modifier.padding(top = 10.dp), color = Muted) }
            if (kind != null) {
                if (kinds.size > 1) item(key = "kinds") { Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { kinds.forEach { k -> FilterChip(k.name == kind.name, { pick = k }, { Text(k.name) }, leadingIcon = k.symbol?.let { s -> { SymbolPicture(s, 24) } }) } } }
                item(key = "kind") { Head(if (here != null) tr("{0}, closest to you", kind.name) else tr("{0}, closest to the middle of the map", kind.name)) }
                val n = near; items(n?.places.orEmpty().take(if (q.isBlank()) 0 else 15)) { p -> Result(p, kind, from, here != null, chosen) }
                item(key = "how far") { Text(when {
                    n == null || !n.done -> tr("Searching…")
                    !n.maps && !n.world -> tr("Download the map of this area to find this here. The online map is only a picture, so it cannot be searched.")
                    !n.maps -> tr("From the list in the app. Places that are missing there are not shown.")
                    n.places.isEmpty() -> tr("None within {0} on your downloaded maps.", Format.distance(n.withinM))
                    else -> tr("Your downloaded maps were searched up to {0} away.", Format.distance(n.withinM)) }, color = Muted, style = MaterialTheme.typography.bodyMedium) }
                if (!list.isNullOrEmpty() || extra.isNotEmpty()) item(key = "names") { Head(tr("Places with this name")) }
            }
            else if (list != null && list.isEmpty() && extra.isEmpty()) item { Text(tr("Nothing found. Check the spelling, or move the map closer to the place first."), color = Muted) }
            val near = list.orEmpty().take(5); val rest = list.orEmpty().drop(5)
            items(near) { Row(it, fix, chosen) }
            if (extra.isNotEmpty()) { item { Head(tr("On your map, nearby")) }; items(extra) { Row(it, fix, chosen) } }
            if (rest.isNotEmpty()) { if (extra.isNotEmpty()) item { Head(tr("More places")) }; items(rest) { Row(it, fix, chosen) } }
        }
    }
}
@Composable
private fun Result(p: Place, k: Kind, from: GeoPoint, you: Boolean, chosen: (Place) -> Unit) = Surface({ chosen(p) }, Modifier.fillMaxWidth(), color = Panel, contentColor = Paper, shape = MaterialTheme.shapes.large) {
    Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (k.symbol != null) SymbolPicture(k.symbol, 40) else Icon(Icons.Rounded.Cabin, null, Modifier.size(40.dp), tint = Trail); Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(p.name, fontWeight = FontWeight.SemiBold); if (p.detail.isNotEmpty()) Text(p.detail, color = Muted, style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.width(10.dp)); Column(horizontalAlignment = Alignment.End) { Text(Format.distance(distanceM(from, p.point)), fontWeight = FontWeight.SemiBold); if (you) Text(Format.wind(bearing(from, p.point)), color = Muted, style = MaterialTheme.typography.bodyMedium) }
    }
}
@Composable
private fun Row(p: Place, fix: Fix?, chosen: (Place) -> Unit) = Surface({ chosen(p) }, Modifier.fillMaxWidth(), color = Panel, contentColor = Paper, shape = MaterialTheme.shapes.large) {
    Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(when (p.kind) { PlaceKind.TOWN -> Icons.Rounded.LocationCity; PlaceKind.PEAK -> Icons.Rounded.Landscape; PlaceKind.PASS -> Icons.Rounded.Terrain; PlaceKind.SPOT -> Icons.Rounded.Cabin; PlaceKind.MAP -> Icons.Rounded.Place }, null, tint = Trail); Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(if (p.alias != null) "${p.alias} (${p.name})" else p.name, fontWeight = FontWeight.SemiBold)
            Text(listOfNotNull(Search.about(p).ifEmpty { null }, fix?.let { f -> tr("{0} {1} of you", Format.distance(distanceM(f.point, p.point)), Format.wind(bearing(f.point, p.point))) }).joinToString(" · "), color = Muted, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
