package app.trailkeeper.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trailkeeper.core.MapSymbol
import app.trailkeeper.core.OnlineSymbols
import app.trailkeeper.core.Symbols
import app.trailkeeper.data.Prefs
import app.trailkeeper.data.Switches
import app.trailkeeper.data.WhatIs
import app.trailkeeper.core.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The symbol as the map draws it, on the colour of the map so dark ones stay visible. */
@Composable
fun SymbolPicture(s: MapSymbol, box: Int = 44) {
    val size = with(LocalDensity.current) { (box * 0.6f).dp.roundToPx() }
    val style = Prefs.options.collectAsStateWithLifecycle().value.style
    val picture by produceState<Bitmap?>(null, s.icon, size, style) { value = withContext(Dispatchers.IO) { WhatIs.picture(s, size, style) } }
    Surface(Modifier.size(box.dp), color = Color(0xFFF8F8F8), shape = RoundedCornerShape((box / 4).dp)) { Box(contentAlignment = Alignment.Center) { picture?.let { Image(it.asImageBitmap(), null) } } }
}

/** A symbol of the online map, enlarged without blur. */
@Composable
private fun OnlinePicture(file: String) {
    val ctx = LocalContext.current; val b = remember(file) { ctx.assets.open("otm/$file.png").use { BitmapFactory.decodeStream(it) }.asImageBitmap() }
    val k = minOf(2f, 56f / b.width, 40f / b.height)
    Surface(Modifier.size(64.dp, 44.dp), color = Color.White, shape = RoundedCornerShape(10.dp)) { Box(contentAlignment = Alignment.Center) { Image(b, null, Modifier.size((b.width * k).dp, (b.height * k).dp), filterQuality = FilterQuality.None) } }
}

@Composable
fun SymbolsScreen() {
    val go = LocalGo.current; val o by Prefs.options.collectAsStateWithLifecycle(); var search by remember { mutableStateOf("") }; var web by rememberSaveable { mutableStateOf(false) }
    val symbols by produceState<Symbols?>(null) { value = withContext(Dispatchers.IO) { WhatIs.symbols } }
    Page(tr("Map symbols"), tr("Tap a symbol or a trail on your downloaded map to see what it is"), go.back) {
        val all = symbols ?: return@Page; val on = remember(all, o.layers, o.hidden, o.style) { all.used(o.style.name).filter { Switches.on(it, all, o.style, o) }.map { it.id }.toSet() }
        fun set(ids: Set<String>, show: Boolean) = Prefs.update { Switches.set(ids, show, all, it) }
        val found = remember(all, search, o.style) { val q = search.trim(); all.used(o.style.name).filter { it.name.contains(q, true) || it.about.contains(q, true) }.groupBy { it.group } }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), placeholder = { Text(tr("Search, for example water")) }, singleLine = true, leadingIcon = { Icon(Icons.Rounded.Search, null) }) }
            item { Choices(listOf(false, true), web, { if (it) tr("Online map") else tr("Downloaded maps") }) { web = it } }
            if (web) {
                item { Text(tr("OpenTopoMap draws its own symbols, and they cannot be changed or tapped. Only masts and towers with their height come from this app."), color = Muted) }
                OnlineSymbols.all.forEach { (g, l) ->
                    val list = l.filter { it.name.contains(search.trim(), true) }; if (list.isEmpty()) return@forEach
                    item(key = "o$g") { Head(tr(g)) }
                    items(list, key = { "o" + it.file }) { s -> Surface(Modifier.fillMaxWidth(), color = Panel, contentColor = Paper, shape = MaterialTheme.shapes.medium) { Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) { OnlinePicture(s.file); Spacer(Modifier.width(14.dp)); Text(s.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold) } } }
                }
                item { Text(tr("Symbols: OpenTopoMap (CC-BY-SA)"), color = Muted, modifier = Modifier.padding(top = 8.dp)) }
                return@LazyColumn
            }
            item { Text(tr("Turn off what you do not want to see on your maps and prints. Names go with their symbol. What is in the picture of the online map itself always stays."), color = Muted) }
            val off = all.used(o.style.name).size - on.size
            if (off > 0) item(key = "off") { Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text(tr("Symbols you turned off: {0}", off), Modifier.weight(1f)); OutlinedButton({ Prefs.update(Switches::everything) }) { Text(tr("Turn all on")) } } }
            all.groups.forEach { g ->
                val list = found[g].orEmpty(); if (list.isEmpty()) return@forEach
                item(key = "g$g") { val some = list.any { it.id in on }; Row(Modifier.fillMaxWidth().toggleable(some, role = Role.Switch) { v -> set(list.map { it.id }.toSet(), v) }.padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { Head(g) }; Switch(some, null) } }
                items(list, key = { it.id }) { s ->
                    Surface(Modifier.fillMaxWidth(), color = Panel, contentColor = Paper, shape = MaterialTheme.shapes.medium) {
                        val seen = s.id in on
                        Row(Modifier.toggleable(seen, role = Role.Switch) { v -> set(setOf(s.id), v) }.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.alpha(if (seen) 1f else 0.4f)) { if (s.icon.isNotEmpty()) SymbolPicture(s) else Surface(Modifier.size(44.dp), color = Color(0xFFF8F8F8), shape = RoundedCornerShape(10.dp)) { Box(contentAlignment = Alignment.Center) { Surface(Modifier.size(14.dp), color = if (s.id == "spring") Color(0xFF3B8FD6) else Color(0xFF176B2C), shape = RoundedCornerShape(50)) {} } } }
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(s.name, fontWeight = FontWeight.SemiBold)
                                if (s.about.isNotEmpty()) Text(s.about, color = Muted, style = MaterialTheme.typography.bodyMedium)
                            }
                            Spacer(Modifier.width(12.dp)); Switch(seen, null)
                        }
                    }
                }
            }
            if (found.isEmpty()) item { Text(tr("No symbol found."), color = Muted) }
        }
    }
}
