package app.trailkeeper.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.trailkeeper.core.Forecast
import app.trailkeeper.core.Format
import app.trailkeeper.data.Weather
import app.trailkeeper.track.LocationEngine
import app.trailkeeper.track.Session
import app.trailkeeper.core.key
import app.trailkeeper.core.tr
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun WeatherScreen() {
    val go = LocalGo.current
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val w by Weather.saved.collectAsStateWithLifecycle(); val s by Session.state.collectAsStateWithLifecycle(); val fix by LocationEngine.fix.collectAsStateWithLifecycle()
    var busy by remember { mutableStateOf(false) }; var failed by remember { mutableStateOf(false) }; var at by remember { mutableIntStateOf(0) }
    val now = System.currentTimeMillis(); val f = fix
    val asks = s.route?.let { Forecast.places(it.points) } ?: f?.let { listOf(Forecast.Ask(key("My position"), it.point.copy(ele = if (it.eleIsSeaLevel) it.ele else null))) }
    val hm = remember { DateTimeFormatter.ofPattern("HH:mm", app.trailkeeper.core.Words.lang.locale) }; val dayName = remember { DateTimeFormatter.ofPattern("EEEE d MMM", app.trailkeeper.core.Words.lang.locale) }
    fun time(ms: Long, z: ZoneId) = Instant.ofEpochMilli(ms).atZone(z).format(hm)
    Page(tr("Weather"), if (s.route != null) tr("Along {0}", s.route?.name ?: tr("your route")) else tr("At your position"), go.back) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Button({ busy = true; failed = false; scope.launch { failed = !Weather.update(asks!!); at = 0; busy = false } }, Modifier.fillMaxWidth().height(52.dp), enabled = asks != null && !busy) {
                    Text(if (busy) tr("Getting the forecast") else if (w == null) tr("Get the forecast") else tr("Update the forecast"))
                }
            }
            if (asks == null) item { Text(tr("Choose a route or wait for GPS first."), color = Muted) }
            if (w != null && asks != null && !w!!.covers(asks)) item { Text(tr("The saved forecast is for another place. Update it for this one."), color = Danger, fontWeight = FontWeight.SemiBold) }
            if (failed) item { Text(tr("Could not get a new forecast. Check your connection.") + if (w != null) " " + tr("You still have the saved one.") else "", color = Warn) }
            val saved = w
            if (saved == null) item { Text(tr("Get it while you have signal. It covers 7 days and stays on your phone."), color = Muted) }
            else {
                val p = saved.places[at.coerceAtMost(saved.places.size - 1)]; val age = now - saved.fetchedAt; val days = p.days(now)
                item { Text(tr("Saved {0} ago", Format.age(age.coerceAtLeast(0))) + if (age > 24 * 3_600_000L) ". " + tr("Too old to rely on.") else "", color = if (age > 24 * 3_600_000L) Danger else if (age > 12 * 3_600_000L) Warn else Good, fontWeight = FontWeight.SemiBold) }
                if (saved.places.size > 1) item { Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { saved.places.forEachIndexed { i, x -> FilterChip(i == at, { at = i }, { Text(tr(x.name) + (x.ele?.let { ", ${Format.height(it)}" } ?: "")) }) } } }
                val risks = p.risks(now, 48)
                if (risks.isNotEmpty()) item {
                    Card2 {
                        Text(tr("Watch out in the next 48 hours"), color = Warn, fontWeight = FontWeight.SemiBold)
                        risks.forEach { r -> Text(tr("{0}, from {1}", r.text, Instant.ofEpochMilli(r.at).atZone(p.zone).format(DateTimeFormatter.ofPattern("EEE HH:mm", app.trailkeeper.core.Words.lang.locale))), modifier = Modifier.padding(top = 4.dp)) }
                    }
                }
                if (days.isEmpty()) item { Text(tr("This forecast has run out. Get a new one."), color = Danger) }
                days.forEach { (d, hours) ->
                    item(key = "d$d") {
                        Column(Modifier.padding(top = 8.dp)) {
                            Text(d.format(dayName), style = MaterialTheme.typography.titleLarge)
                            Text(tr("{0} to {1}, {2}, gusts to {3}", Format.degrees(hours.minOf { it.temp }), Format.temp(hours.maxOf { it.temp }), Format.rain(hours.sumOf { it.rainMm }), Format.speed(hours.maxOf { it.gustKmh })), color = Muted)
                            p.sun(d)?.let { Text(tr("Light from {0} to {1}", time(it.rise, p.zone), time(it.set, p.zone)), color = Muted) }
                        }
                    }
                    // Hourly for the first two days, then every three hours: later detail is guesswork.
                    val first = days.keys.first()
                    items(if (d <= first.plusDays(1)) hours else hours.filter { Instant.ofEpochMilli(it.at).atZone(p.zone).hour % 3 == 0 }, key = { it.at }) { h ->
                        Surface(color = Panel, contentColor = Paper, shape = MaterialTheme.shapes.medium) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(time(h.at, p.zone), Modifier.width(56.dp), color = Muted)
                                Text("${Format.degrees(h.temp)}°", Modifier.width(48.dp), fontWeight = FontWeight.SemiBold)
                                Column(Modifier.weight(1f)) {
                                    Text(Forecast.describe(h.code), color = if (h.code >= 95) Danger else Paper)
                                    Text(listOfNotNull(h.rainChance?.let { "$it% rain" }, if (h.rainMm > 0) Format.rain(h.rainMm) else null, if (h.snowCm > 0) "${Format.snow(h.snowCm)} snow" else null).joinToString(), color = Muted, style = MaterialTheme.typography.bodySmall)
                                }
                                Column(horizontalAlignment = Alignment.End) { Text(Format.speed(h.windKmh)); Text("gusts ${Format.speed(h.gustKmh)}", color = if (h.gustKmh >= 60) Danger else Muted, style = MaterialTheme.typography.bodySmall) }
                            }
                        }
                    }
                }
                item { Text(tr("Mountain weather changes fast. Check official warnings and avalanche bulletins too."), color = Muted) }
                item { TextButton({ go.open(Over.Read("lightning")) }, contentPadding = PaddingValues(0.dp)) { Text(tr("What to do in a thunderstorm")) } }
                item { TextButton({ open(ctx, "https://open-meteo.com/") }) { Text(tr("Weather data by Open-Meteo.com")) } }
            }
        }
    }
}
