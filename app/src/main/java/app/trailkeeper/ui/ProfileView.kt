package app.trailkeeper.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.TrendingDown
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.trailkeeper.core.Format
import app.trailkeeper.core.Profile
import app.trailkeeper.core.Steep
import app.trailkeeper.core.tr
import kotlinx.coroutines.delay
import kotlin.math.abs

val Steep.color get() = when (this) { Steep.GENTLE -> Good; Steep.MEDIUM -> Warn; Steep.STEEP -> Trail; Steep.VERY -> Danger }

/**
 * The ups and downs of a route, as high as they are long allows. The colour says how steep it is. A finger on it shows the height and steepness there,
 * and [onMark] gets that place for the map. [here] is how far along you are: what you walked already turns grey.
 */
@Composable
fun ProfileView(p: Profile, height: Dp, modifier: Modifier = Modifier, here: Double? = null, upM: Double? = null, onMark: (Profile.At?) -> Unit = {}) {
    var at by remember(p) { mutableStateOf<Profile.At?>(null) }; var held by remember(p) { mutableStateOf(false) }; val mark by rememberUpdatedState(onMark)
    // It stays a moment after you let go, as your finger was covering it.
    LaunchedEffect(at, held) { if (at != null && !held) { delay(6000); at = null } }
    LaunchedEffect(at) { mark(at) }; DisposableEffect(p) { onDispose { mark(null) } }
    val words = tr("Height profile. Lowest {0}, highest {1}.", Format.height(p.low), Format.height(p.high)) + (upM?.let { " " + tr("{0} up in total.", Format.height(it)) } ?: "")
    Column(modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = words }) {
        val a = at
        Row(Modifier.fillMaxWidth().height(20.dp), verticalAlignment = Alignment.CenterVertically) {
            val small = MaterialTheme.typography.bodySmall
            if (a != null) {
                Box(Modifier.size(10.dp).background(Steep.of(a.slope).color, RoundedCornerShape(3.dp))); Spacer(Modifier.width(6.dp))
                Text(listOf(tr("At {0}", Format.distance(a.m)), Format.height(a.height), if (abs(a.slope) < 2) tr("flat") else if (a.slope > 0) tr("{0}% up", a.slope) else tr("{0}% down", -a.slope)).joinToString(" · "), style = small, fontWeight = FontWeight.SemiBold, maxLines = 1)
            } else Text(tr("Lowest {0} · highest {1}", Format.height(p.low), Format.height(p.high)), style = small, color = Muted, maxLines = 1)
        }
        Chart(p, here, a, Modifier.fillMaxWidth().height(height).pointerInput(p) {
            awaitEachGesture {
                val d = awaitFirstDown(requireUnconsumed = false); fun to(x: Float) { at = p.at((x - LEFT.toPx()) / (size.width - LEFT.toPx()) * p.lengthM) }; held = true; to(d.position.x); var mine = false
                try {
                    while (true) {
                        val c = awaitPointerEvent().changes.firstOrNull { it.id == d.id } ?: break; if (!c.pressed || (c.isConsumed && !mine)) break
                        // Sideways is for the profile, up and down scrolls the page.
                        if (!mine && abs(c.position.x - d.position.x) > viewConfiguration.touchSlop) mine = true
                        if (mine) { c.consume(); to(c.position.x) }
                    }
                } finally { held = false }
            }
        })
    }
}
private val LEFT = 40.dp

@Composable
private fun Chart(p: Profile, here: Double?, at: Profile.At?, modifier: Modifier) {
    val pen = rememberTextMeasurer(); val style = TextStyle(color = Muted, fontSize = 10.sp); val tint = Color(0xFF55635C)
    Box(modifier) {
        Spacer(Modifier.fillMaxSize().drawWithCache {
            val left = LEFT.toPx(); val foot = 16.dp.toPx(); val w = size.width - left; val h = size.height - foot; val top = 4.dp.toPx()
            // A flat walk must look flat, so there are always at least 80 metres from bottom to top.
            val span = maxOf(80.0, (p.high - p.low) * 1.12); val floor = p.low - (span - (p.high - p.low)) * 0.45
            fun x(m: Double) = left + (m / p.lengthM * w).toFloat()
            fun y(e: Double) = top + ((1 - (e - floor) / span) * (h - top)).toFloat()
            val n = (w / 2.dp.toPx()).toInt().coerceIn(20, 600); val fill = Steep.entries.associateWith { Path() }; val line = Path()
            for (i in 0 until n) {
                val a = p.lengthM * i / n; val b = p.lengthM * (i + 1) / n; val ya = y(p.height(a)); val yb = y(p.height(b)); if (i == 0) line.moveTo(x(a), ya); line.lineTo(x(b), yb)
                fill.getValue(Steep.of(p.slope((a + b) / 2))).apply { moveTo(x(a), ya); lineTo(x(b) + 0.6f, yb); lineTo(x(b) + 0.6f, h); lineTo(x(a), h); close() }
            }
            // The lines are at round numbers in the units you chose.
            val ft = if (Format.imperial) 3.28084 else 1.0; val mi = if (Format.imperial) 1609.344 else 1000.0
            val rows = Profile.ticks(floor * ft, (floor + span) * ft, if (h > 110.dp.toPx()) 5 else 4).map { y(it / ft) to pen.measure(Math.round(it).toString(), style) }.filter { (y, t) -> y - t.size.height / 2 >= 0 && y < h - 4 }
            val all = p.lengthM / mi; val cols = Profile.ticks(0.0, all, 5).filter { it > 0 && it < all * 0.97 }.map { x(it * mi) to pen.measure(Format.number(it, if (all < 5) 1 else 0) + if (Format.imperial) " mi" else " km", style) }
            val edge = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            onDrawBehind {
                fill.forEach { (s, path) -> drawPath(path, s.color.copy(alpha = 0.62f)) }
                rows.forEach { (y, t) -> drawLine(Paper.copy(alpha = 0.14f), Offset(left, y), Offset(size.width, y)); drawText(t, topLeft = Offset(left - t.size.width - 6.dp.toPx(), y - t.size.height / 2)) }
                drawPath(line, Paper, style = edge); drawLine(Paper.copy(alpha = 0.3f), Offset(left, h), Offset(size.width, h))
                cols.forEach { (x, t) -> drawLine(Paper.copy(alpha = 0.3f), Offset(x, h), Offset(x, h + 3.dp.toPx())); val l = (x - t.size.width / 2).coerceAtMost(size.width - t.size.width); drawText(t, topLeft = Offset(l, h + 3.dp.toPx())) }
                if (here != null) {
                    val m = here.coerceIn(0.0, p.lengthM); val hx = x(m); drawRect(Panel.copy(alpha = 0.72f), Offset(left, 0f), Size(hx - left, h)); drawLine(Trail, Offset(hx, 0f), Offset(hx, h), 2.dp.toPx())
                    drawCircle(Paper, 6.dp.toPx(), Offset(hx, y(p.height(m)))); drawCircle(Trail, 4.dp.toPx(), Offset(hx, y(p.height(m))))
                }
            }
        })
        // On its own layer, so a moving finger does not draw the whole profile again.
        if (at != null) Canvas(Modifier.fillMaxSize()) {
            val left = LEFT.toPx(); val h = size.height - 16.dp.toPx(); val span = maxOf(80.0, (p.high - p.low) * 1.12); val floor = p.low - (span - (p.high - p.low)) * 0.45; val top = 4.dp.toPx()
            val x = left + (at.m / p.lengthM * (size.width - left)).toFloat(); val y = top + ((1 - (at.height - floor) / span) * (h - top)).toFloat()
            drawLine(Paper, Offset(x, 0f), Offset(x, h), 1.5.dp.toPx()); drawCircle(Ink, 7.dp.toPx(), Offset(x, y)); drawCircle(Steep.of(at.slope).color, 5.dp.toPx(), Offset(x, y)); drawCircle(tint, 7.dp.toPx(), Offset(x, y), style = Stroke(1.dp.toPx()))
        }
    }
}

/** The colours with how much of the route each one is, so it is a legend and an answer at once. */
@Composable
fun SteepList(p: Profile) {
    val parts = remember(p) { val n = 200; (0 until n).groupingBy { Steep.of(p.slope(p.lengthM * (it + 0.5) / n)) }.eachCount().mapValues { it.value.toDouble() / n * p.lengthM } }
    Column {
        Row(Modifier.fillMaxWidth().height(10.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) { Steep.entries.forEach { s -> parts[s]?.let { Box(Modifier.weight(it.toFloat()).fillMaxHeight().background(s.color, RoundedCornerShape(3.dp))) } } }
        FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Steep.entries.filter { it in parts }.forEach { s -> Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(10.dp).background(s.color, RoundedCornerShape(3.dp))); Spacer(Modifier.width(6.dp)); Text(s.label + " " + Format.distance(parts[s] ?: 0.0), style = MaterialTheme.typography.bodyMedium) } }
        }
    }
}

/** What is to come, in words: every long way up or down, and where it starts. */
@Composable
fun ClimbList(p: Profile) {
    val list = p.climbs; if (list.isEmpty()) { Text(tr("No long climbs or descents. It goes up and down a little."), color = Muted); return }
    list.take(12).forEach { c ->
        val steep = Steep.of(c.percent)
        Row(Modifier.padding(vertical = 6.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
            Icon(if (c.up) Icons.AutoMirrored.Rounded.TrendingUp else Icons.AutoMirrored.Rounded.TrendingDown, null, tint = steep.color); Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(if (c.up) tr("{0} up over {1}", Format.height(c.riseM), Format.distance(c.lengthM)) else tr("{0} down over {1}", Format.height(-c.riseM), Format.distance(c.lengthM)), fontWeight = FontWeight.SemiBold)
                Text(tr("Starts at {0}. About {1}% on average.", Format.distance(c.fromM), abs(c.percent)), color = Muted, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
/** One line about the next climb while you walk. */
fun nextClimb(p: Profile, m: Double): String? = p.next(m)?.let { c ->
    if (m >= c.fromM) tr("On a climb: {0} up to go, over {1}", Format.height((p.height(c.toM) - p.height(m)).coerceAtLeast(0.0)), Format.distance(c.toM - m))
    else tr("Next climb in {0}: {1} up over {2}", Format.distance(c.fromM - m), Format.height(c.riseM), Format.distance(c.lengthM))
}

/** A small drawing of the heights, for in a list. */
@Composable
fun MiniProfile(shape: List<Float>, modifier: Modifier) { if (shape.size > 1) Spacer(modifier.drawWithCache {
    val line = Path(); shape.forEachIndexed { i, v -> val x = size.width * i / (shape.size - 1); val y = size.height * (0.94f - 0.88f * v); if (i == 0) line.moveTo(x, y) else line.lineTo(x, y) }
    val area = Path().apply { addPath(line); lineTo(size.width, size.height); lineTo(0f, size.height); close() }; val s = Stroke(1.8.dp.toPx(), join = StrokeJoin.Round)
    onDrawBehind { drawPath(area, Good.copy(alpha = 0.22f)); drawPath(line, Good, style = s) }
}) }
