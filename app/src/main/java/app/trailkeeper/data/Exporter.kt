package app.trailkeeper.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.hardware.GeomagneticField
import app.trailkeeper.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

enum class ExportKind { PAPER, GARMIN }
/** Your choices. They stay until the app closes. */
data class ExportChoice(val kind: ExportKind = ExportKind.PAPER, val sheets: SheetPlan = SheetPlan(), val alongRoute: Boolean = false, val legend: Boolean = true, val detail: GarminDetail = GarminDetail.NORMAL, val km: Int = 20)
sealed interface ExportState {
    data object Off : ExportState
    /** Choosing an area on the map. */
    data object Choosing : ExportState
    data class Busy(val done: Int, val of: Int) : ExportState
    data class Ready(val file: File, val kind: ExportKind, val parts: Int, val plan: SheetPlan) : ExportState
    data class Failed(val why: String) : ExportState
}

/** Makes paper maps and Garmin maps from the maps on this phone. Nothing leaves the phone. */
object Exporter {
    private lateinit var ctx: Context; private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); private var job: Job? = null
    val choice = MutableStateFlow(ExportChoice()); val state = MutableStateFlow<ExportState>(ExportState.Off)
    private val dir get() = File(ctx.cacheDir, "share").apply { mkdirs() }
    const val CREDIT = "Map data © OpenStreetMap contributors (ODbL), maps by OpenAndroMaps. Style based on Elevate by Tobias Kühn (CC BY-NC-SA 4.0). Relief: Terrain Tiles on AWS."

    fun init(c: Context) { ctx = c.applicationContext }
    fun open(route: Boolean) { choice.update { it.copy(alongRoute = route) }; state.value = ExportState.Choosing }
    fun close() { job?.cancel(); job = null; state.value = ExportState.Off }
    fun back() { job?.cancel(); job = null; state.value = ExportState.Choosing }

    /** What one piece of the result covers, to show on the map before you make it. */
    fun frames(c: ExportChoice, center: GeoPoint, route: List<GeoPoint>?): List<List<GeoPoint>> = when (c.kind) {
        ExportKind.PAPER -> sheets(c, center, route).map { it.corners }
        ExportKind.GARMIN -> pictures(c, center, route).map { listOf(GeoPoint(it.south, it.west), GeoPoint(it.north, it.west), GeoPoint(it.north, it.east), GeoPoint(it.south, it.east)) }
    }
    fun sheets(c: ExportChoice, center: GeoPoint, route: List<GeoPoint>?) = if (c.alongRoute && route != null) c.sheets.along(route) else c.sheets.around(center)
    fun pictures(c: ExportChoice, center: GeoPoint, route: List<GeoPoint>?) = if (c.alongRoute && route != null) GarminMap.along(route, c.detail) else GarminMap.around(center, c.km, c.detail)

    fun start(center: GeoPoint, route: Gpx?) {
        val c = choice.value; val o = Prefs.options.value; val maps = Maps.installed.value; job?.cancel(); state.value = ExportState.Busy(0, 1)
        job = scope.launch {
            // Old results are only copies: whatever you wanted to keep was saved or shared.
            dir.listFiles { f -> f.extension in setOf("pdf", "kmz", "part") }?.forEach { it.delete() }
            val part = File(dir, "map.part"); val me = coroutineContext
            try {
                check(maps.isNotEmpty()) { tr("Download a map first. Prints and Garmin maps are made from your offline maps.") }
                val name = (route?.name?.takeIf { c.alongRoute } ?: (tr("Map") + " " + Utm.of(center).mgrs(2))).replace(Regex("[^\\p{L}\\p{N} ._-]"), "").trim().take(40).ifBlank { tr("Map") }
                val alive = { if (!me.isActive) throw CancellationException() }
                if (c.kind == ExportKind.PAPER) {
                    val s = sheets(c, center, route?.points); check(s.size <= SheetPlan.MOST) { tr("That would be {0} sheets. Choose a larger scale number or bigger paper.", s.size) }
                    paper(part, name, s, c, o, maps, route, alive); done(part, File(dir, "$name.pdf"), c, s.size)
                } else {
                    val p = pictures(c, center, route?.points); check(p.size <= GarminMap.MOST) { tr("That is too much for a Garmin. Choose a smaller area or less detail.") }
                    garmin(part, name, p, c, o, maps, route, alive); done(part, File(dir, "$name.kmz"), c, p.size)
                }
            } catch (e: CancellationException) { part.delete(); throw e }
            catch (e: IllegalStateException) { part.delete(); state.value = ExportState.Failed(e.message ?: tr("Could not make the map.")) }
            catch (e: OutOfMemoryError) { part.delete(); state.value = ExportState.Failed(tr("This phone has too little memory for that. Choose fewer or smaller sheets.")) }
            catch (e: Exception) { part.delete(); state.value = ExportState.Failed(if (ctx.cacheDir.usableSpace < 50L shl 20) tr("Not enough free space.") else tr("Could not make the map.")) }
        }
    }
    private fun done(part: File, f: File, c: ExportChoice, n: Int) { f.delete(); check(part.renameTo(f)) { tr("Could not save the map.") }; state.value = ExportState.Ready(f, c.kind, n, c.sheets) }

    private fun jpeg(b: Bitmap, q: Int) = ByteArrayOutputStream(1 shl 18).also { b.compress(Bitmap.CompressFormat.JPEG, q, it) }.toByteArray()
    private const val PURPLE = 0xFF7A1FA2.toInt()

    // ------------------------------------------------------------------------------------------------ paper
    private fun paper(out: File, name: String, sheets: List<Sheet>, c: ExportChoice, o: Options, maps: List<InstalledMap>, route: Gpx?, alive: () -> Unit) {
        val plan = c.sheets; val z = plan.scale.zoom; val dpi = if (plan.paper in listOf(PaperSize.A2, PaperSize.A1, PaperSize.A0)) 200 else 300; val perMm = dpi / 25.4
        val w = (plan.mapW * perMm).roundToInt(); val h = (plan.mapH * perMm).roundToInt(); val nx = ceil(w / BLOCK.toDouble()).toInt(); val ny = ceil(h / BLOCK.toDouble()).toInt()
        val dots = (Merc.metres(sheets[0].middle.lat, z) / plan.scale.n * 1000 * perMm).roundToInt().coerceIn(64, 1024)
        // Blocks are made row by row, so the squares of one row of blocks have to stay in memory.
        val memory = ((w / dots + 4) * (BLOCK / dots + 4) * dots.toLong() * dots * 4).coerceIn(16L shl 20, Runtime.getRuntime().maxMemory() / 3).toInt()
        val total = sheets.size * nx * ny; var n = 0; state.value = ExportState.Busy(0, total)
        MapPainter(ctx, maps, o.style, o.layers, o.hidden, o.relief, z, dots, (perMm * UNIT_MM).toFloat(), memory).use { painter ->
            Pdf(out.outputStream().buffered(1 shl 17)).use { pdf ->
                val paint = Paint(Paint.FILTER_BITMAP_FLAG); val ground = if (o.style == MapStyle.LANDMARKS) 0xFFF3F2EF.toInt() else 0xFFF8F8F8.toInt()
                for ((i, s) in sheets.withIndex()) {
                    val parts = ArrayList<DoubleArray>(); val perM = w / s.w
                    val edge = listOf(s.at(0.0, 0.0), s.at(s.w, 0.0), s.at(0.0, s.h), s.at(s.w, s.h)); val pen = TallPen((perMm * UNIT_MM).toFloat(), o.style)
                    val tall = towers(o, edge.minOf { it.lat }, edge.minOf { it.lon }, edge.maxOf { it.lat }, edge.maxOf { it.lon }, z, (perMm * UNIT_MM).toFloat()) { p -> Utm.of(p, s.zone, s.north).let { u -> ((u.e - s.e) * perM).toFloat() to ((s.n + s.h - u.n) * perM).toFloat() } }
                    for (by in 0 until ny) for (bx in 0 until nx) {
                        alive(); val x0 = bx * BLOCK; val y0 = by * BLOCK; val bw = minOf(BLOCK + 2, w - x0); val bh = minOf(BLOCK + 2, h - y0); val b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
                        val cv = Canvas(b); cv.drawColor(ground)
                        fun place(px: Double, py: Double) = s.at(px / perM, s.h - py / perM)
                        val cs = listOf(place(x0.toDouble(), y0.toDouble()), place((x0 + bw).toDouble(), y0.toDouble()), place(x0.toDouble(), (y0 + bh).toDouble()), place((x0 + bw).toDouble(), (y0 + bh).toDouble()))
                        val tx = cs.map { Merc.x(it.lon, z) }; val ty = cs.map { Merc.y(it.lat, z) }
                        for (y in floor(ty.min()).toInt()..floor(ty.max()).toInt()) for (x in floor(tx.min()).toInt()..floor(tx.max()).toInt()) {
                            val sq = painter.square(Tile(z, x, y)) ?: continue
                            // Each square is laid exactly where the kilometre grid says, so a ruler gives the right distance anywhere on the sheet.
                            val to = FloatArray(8); listOf(x to y, x + 1 to y, x + 1 to y + 1, x to y + 1).forEachIndexed { k, (cx, cy) ->
                                val u = Utm.of(GeoPoint(Merc.lat(cy.toDouble(), z), Merc.lon(cx.toDouble(), z)), s.zone, s.north); to[2 * k] = ((u.e - s.e) * perM - x0).toFloat(); to[2 * k + 1] = ((s.n + s.h - u.n) * perM - y0).toFloat()
                            }
                            val d = sq.width.toFloat(); val m = Matrix(); m.setPolyToPoly(floatArrayOf(0.25f, 0.25f, d - 0.25f, 0.25f, d - 0.25f, d - 0.25f, 0.25f, d - 0.25f), 0, to, 0, 4); cv.drawBitmap(sq, m, paint)
                        }
                        pen.draw(cv, tall, x0.toFloat(), y0.toFloat())
                        val data = jpeg(b, 88); b.recycle(); parts.add(doubleArrayOf(pdf.image(data, bw, bh).toDouble(), x0 / perMm, y0 / perMm, bw / perMm, bh / perMm)); n++; state.value = ExportState.Busy(n, total)
                    }
                    pdf.page(plan.pageW, plan.pageH) { sheet(this, name, s, i, sheets, plan, parts, o, route) }
                }
                if (c.legend) legend(pdf, plan, o)
            }
        }
    }

    /** Masts and towers on one sheet or picture, placed once so the pieces it is made of agree. */
    private fun towers(o: Options, south: Double, west: Double, north: Double, east: Double, z: Int, unit: Float, at: (GeoPoint) -> Pair<Float, Float>) =
        if (MapLayer.TALL !in o.layers) emptyList() else { Outdoors.load(); Tall.fit((Outdoors.tall.value?.find(south, west, north, east, z)).orEmpty().filter { it.kind.symbol !in o.hidden }, unit, at) }

    private fun sheet(ink: Pdf.Ink, name: String, s: Sheet, index: Int, all: List<Sheet>, plan: SheetPlan, parts: List<DoubleArray>, o: Options, route: Gpx?) = with(ink) {
        val left = SheetPlan.SIDE; val top = SheetPlan.TOP; val mw = plan.mapW; val mh = plan.mapH; val mm = 1000.0 / plan.scale.n
        fun x(e: Double) = left + (e - s.e) * mm
        fun y(n: Double) = top + mh - (n - s.n) * mm
        clip(left, top, mw, mh) {
            parts.forEach { p -> image(p[0].toInt(), left + p[1], top + p[2], p[3], p[4]) }
            if (route != null) { val line = route.points.map { Utm.of(it, s.zone, s.north).let { u -> x(u.e) to y(u.n) } }; path(line, 0xFFFFFF, 1.1, true); path(line, 0x7A1FA2, 0.7, true) }
        }
        // ---- the kilometre grid
        val ticks = plan.scale.n <= 25_000; var e = ceil(s.e / 1000) * 1000
        fun km(v: Double) = String.format(Locale.ROOT, "%02d", (v / 1000).roundToInt() % 100)
        while (e < s.e + s.w) { val gx = x(e); line(gx, top, gx, top + mh, 0x161616, 0.12); for (yy in listOf(top - 1.2, top + mh + 3.6)) text(km(e), gx, yy, 3.0, true, align = Pdf.Align.CENTER)
            if (ticks) { var n = ceil(s.n / 100) * 100; while (n < s.n + s.h) { val l = if ((n / 100).roundToInt() % 5 == 0) 1.1 else 0.6; line(gx - l, y(n), gx + l, y(n), 0x161616, 0.1); n += 100 } }; e += 1000 }
        var n = ceil(s.n / 1000) * 1000
        while (n < s.n + s.h) { val gy = y(n); line(left, gy, left + mw, gy, 0x161616, 0.12); text(km(n), left - 1.0, gy + 1.0, 3.0, true, align = Pdf.Align.RIGHT); text(km(n), left + mw + 1.0, gy + 1.0, 3.0, true)
            if (ticks) { var g = ceil(s.e / 100) * 100; while (g < s.e + s.w) { val l = if ((g / 100).roundToInt() % 5 == 0) 1.1 else 0.6; line(x(g), gy - l, x(g), gy + l, 0x161616, 0.1); g += 100 } }; n += 1000 }
        box(left, top, mw, mh, 0x161616, 0.35)
        // ---- above the map
        val narrow = plan.pageW < 170; text(name, left, 6.2, 3.6, true); text(plan.scale.label + if (all.size > 1) "   " + tr("Sheet {0} of {1}", index + 1, all.size) else "", left + mw, 6.2, 3.6, true, align = Pdf.Align.RIGHT)
        // ---- below the map
        val mid = s.middle; val y0 = top + mh + 8.5; val grid = Utm.of(mid, s.zone, s.north).mgrs(0); val small = if (narrow) 1.9 else 2.2; val col = mw / 3
        val lean = Utm.convergence(mid, s.zone); val needle = GeomagneticField(mid.lat.toFloat(), mid.lon.toFloat(), (mid.ele ?: 300.0).toFloat(), System.currentTimeMillis()).declination.toDouble(); val turn = needle - lean
        // Left: how to give a position
        text(tr("Grid {0}, UTM zone {1}, WGS 84", grid, s.zone), left, y0, small, true); val mine = Utm.of(s.at(s.w / 2, s.h / 2), s.zone, s.north)
        val t = block(tr("Read right, then up. The middle of this sheet is {0}.", mine.mgrs(3)), left, y0 + small * 1.3, small, col - 4)
        block(tr("In an emergency: {0}. Read out the grid reference.", o.sosNumber), left, t, small, col - 4, true, 0xB3121F)
        // Middle: scale bar, and a line to check the print
        val check = if (narrow) 30.0 else 50.0; val bar = listOf(5000, 4000, 2000, 1000, 500, 200).first { it * mm <= check + 1 }; val bl = bar * mm; val bx = left + col + 3
        for (k in 0 until 4) fill(bx + k * bl / 4, y0 - 1.6, bl / 4, 1.3, if (k % 2 == 0) 0x161616 else 0xD8D8D8); box(bx, y0 - 1.6, bl, 1.3, 0x161616, 0.12)
        text("0", bx, y0 + small, small, align = Pdf.Align.CENTER); text(if (bar >= 1000) "${bar / 1000} km" else "$bar m", bx + bl, y0 + small, small, align = Pdf.Align.CENTER)
        val cy = y0 + 7.0; line(bx, cy, bx + check, cy, 0x161616, 0.2); for (k in 0..(check / 10).toInt()) line(bx + k * 10, cy - 1.0, bx + k * 10, cy + if (k * 10 == check.toInt() || k == 0) 1.0 else 0.0, 0x161616, 0.2)
        text(if (narrow) tr("Exactly 3 cm if the print is right") else tr("Exactly 5 cm. If not, print again at 100 %."), bx, cy + small * 1.7, small)
        // Right: compass
        val rx = bx + check + 8
        text(tr("Compass") + " (${LocalDate.now().year})", rx, y0, small, true); text(if (abs(turn) < 0.05) tr("Magnetic north is grid north.") else String.format(Words.lang.locale, "%.1f", abs(turn)).let { if (turn > 0) tr("Map to compass: subtract {0}°", it) else tr("Map to compass: add {0}°", it) }, rx, y0 + small * 1.3, small)
        text(tr("Magnetic north: {0} of grid", Utm.angle(turn)), rx, y0 + small * 2.6, small); text(tr("Grid north: {0} of true north", Utm.angle(lean)), rx, y0 + small * 3.9, small)
        // Which sheet lies where
        if (all.size > 1) { val cols = all.maxOf { it.col } + 1; val rows = all.maxOf { it.row } + 1; val k = if (narrow) minOf(8.0 / cols, 5.0 / rows, 2.5) else minOf(14.0 / cols, 11.0 / rows, 4.0); val ox = left + mw - cols * k; all.forEachIndexed { i, a -> if (i == index) fill(ox + a.col * k, y0 - 2 + a.row * k, k, k, 0x161616); box(ox + a.col * k, y0 - 2 + a.row * k, k, k, 0x161616, 0.15) } }
        block(CREDIT + " " + tr("Made with Trailkeeper on {0}. Maps can be wrong or out of date.", LocalDate.now().format(DateTimeFormatter.ofPattern("d MMMM yyyy", Words.lang.locale))), left, plan.pageH - 5.6, if (narrow) 1.5 else 1.75, mw, color = 0x555555)
    }

    /** One or more pages that explain the symbols, for the back of the map. */
    private fun legend(pdf: Pdf, plan: SheetPlan, o: Options) {
        val w = if (plan.pageW > 300) PaperSize.A4.w else plan.pageW; val h = if (plan.pageW > 300) PaperSize.A4.h else plan.pageH; val all = WhatIs.symbols
        val list = all.used(o.style.name).filter { Switches.on(it, all, o.style, o) && it.id != "pylon" }; val cols = (w / 62).toInt().coerceAtLeast(2); val cw = (w - 20) / cols; val rows = ((h - 32) / 5.6).toInt()
        // Trails first, then the symbols by subject. Empty strings are headings.
        val cells = ArrayList<Any>(); val trails = if (o.style == MapStyle.LANDMARKS) listOf(Triple(0x1E8F3E, null, tr("Marked route, such as a GR")), Triple(0xD9690D, 1.6, tr("Path T1, easy")), Triple(0x1F49D6, 1.6, tr("Path T2, mountain hiking")), Triple(0xD2142F, 1.6, tr("Path T3, demanding")), Triple(0xC2007A, 0.6, tr("T4 to T6, via ferrata")), Triple(0x161616, 1.6, tr("Path, difficulty not known")), Triple(0x161616, 3.4, tr("Track")), Triple(0xE0501E, 3.0, tr("Power line")), Triple(0xB4763A, null, tr("Contour line"))) else emptyList()
        if (trails.isNotEmpty()) { cells.add(tr("Lines")); cells.addAll(trails) }; cells.add(tr("Lines")).let { if (trails.isEmpty()) cells.clear() }; if (trails.isNotEmpty()) cells.removeAt(cells.size - 1)
        all.groups.forEach { g -> val s = list.filter { it.group == g }; if (s.isNotEmpty()) { if (cells.size % rows == rows - 1) cells.add(Unit); cells.add(g); cells.addAll(s) } }
        val icons = HashMap<String, Int>(); for (s in cells.filterIsInstance<MapSymbol>()) WhatIs.picture(s, 72, o.style)?.let { p -> val b = Bitmap.createBitmap(p.width, p.height, Bitmap.Config.ARGB_8888); Canvas(b).apply { drawColor(Color.WHITE); drawBitmap(p, 0f, 0f, null) }; icons[s.id] = pdf.image(jpeg(b, 90), b.width, b.height); b.recycle() }
        cells.chunked(rows * cols).forEach { page -> pdf.page(w, h) {
            text(tr("What the map shows"), 10.0, 12.0, 5.0, true)
            page.forEachIndexed { i, cell ->
                val x = 10 + (i / rows) * cw; val y = 20 + (i % rows) * 5.6
                when (cell) {
                    is String -> text(cell, x, y + 3.6, 3.1, true, 0x176B2C)
                    is Triple<*, *, *> -> { val dash = cell.second as Double?; var at = 0.0; if (dash == null) line(x, y + 2.6, x + 7, y + 2.6, cell.first as Int, if (cell.first == 0xB4763A) 0.3 else 1.1) else while (at < 7) { line(x + at, y + 2.6, x + minOf(7.0, at + dash), y + 2.6, cell.first as Int, 0.45); at += dash + 0.9 }; text(cell.third as String, x + 9, y + 3.5, 2.5) }
                    is MapSymbol -> { icons[cell.id]?.let { image(it, x + 1.5, y + 0.4, 4.4, 4.4) } ?: if (cell.id == "junction") { box(x + 2, y + 0.8, 3.6, 3.6, 0x1E8F3E, 0.4) } else Unit; text(cell.name, x + 9, y + 3.5, 2.5) }
                }
            }
            text(tr("Made with Trailkeeper. Symbols based on Elevate by Tobias Kühn (CC BY-NC-SA 4.0)."), 10.0, h - 5.0, 1.8, color = 0x555555)
        } }
    }

    // ------------------------------------------------------------------------------------------------ Garmin
    private fun garmin(out: File, name: String, pictures: List<GarminPicture>, c: ExportChoice, o: Options, maps: List<InstalledMap>, route: Gpx?, alive: () -> Unit) {
        state.value = ExportState.Busy(0, pictures.size); val z = c.detail.zoom; val quarter = GarminMap.SIDE / 4
        MapPainter(ctx, maps, o.style, o.layers, o.hidden, o.relief, z, quarter, 1.15f, 24 shl 20).use { painter ->
            ZipOutputStream(out.outputStream().buffered(1 shl 17)).use { zip ->
                zip.putNextEntry(ZipEntry("doc.kml")); zip.write(GarminMap.kml(name, pictures, CREDIT).toByteArray()); zip.closeEntry(); zip.setLevel(Deflater.NO_COMPRESSION)
                val b = Bitmap.createBitmap(GarminMap.SIDE, GarminMap.SIDE, Bitmap.Config.ARGB_8888); val cv = Canvas(b)
                val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }; val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0x80161616.toInt(); strokeWidth = 1f }
                for ((i, p) in pictures.withIndex()) {
                    alive(); cv.drawColor(if (o.style == MapStyle.LANDMARKS) 0xFFF3F2EF.toInt() else 0xFFF8F8F8.toInt())
                    for (y in 0..3) for (x in 0..3) painter.square(Tile(z, 4 * p.x + x, 4 * p.y + y))?.let { cv.drawBitmap(it, (x * quarter).toFloat(), (y * quarter).toFloat(), null) }
                    fun at(g: GeoPoint) = ((Merc.x(g.lon, z) - 4 * p.x) * quarter).toFloat() to ((Merc.y(g.lat, z) - 4 * p.y) * quarter).toFloat()
                    TallPen(1.15f * quarter / 256f, o.style).draw(cv, towers(o, p.south - 0.01, p.west - 0.01, p.north + 0.01, p.east + 0.01, z, 1.15f * quarter / 256f, ::at))
                    fun draw(pts: List<GeoPoint>, paint: Paint) { val path = Path(); pts.forEachIndexed { k, g -> at(g).let { (x, y) -> if (k == 0) path.moveTo(x, y) else path.lineTo(x, y) } }; cv.drawPath(path, paint) }
                    if (o.grid) { val a = Utm.of(GeoPoint(p.south, p.west)); val d = Utm.of(GeoPoint(p.north, p.east), a.zone, a.north); val u = Utm.of(GeoPoint(p.north, p.west), a.zone, a.north); val r = Utm.of(GeoPoint(p.south, p.east), a.zone, a.north)
                        val e0 = minOf(a.e, u.e); val e1 = maxOf(d.e, r.e); val n0 = minOf(a.n, r.n); val n1 = maxOf(d.n, u.n); var e = ceil(e0 / 1000) * 1000; while (e < e1) { draw((0..4).map { Utm.back(a.copy(e = e, n = n0 + (n1 - n0) * it / 4)) }, grid); e += 1000 }; var n = ceil(n0 / 1000) * 1000; while (n < n1) { draw((0..4).map { Utm.back(a.copy(e = e0 + (e1 - e0) * it / 4, n = n)) }, grid); n += 1000 } }
                    route?.points?.let { line.color = Color.WHITE; line.strokeWidth = 7f; draw(it, line); line.color = PURPLE; line.strokeWidth = 4.5f; draw(it, line) }
                    zip.putNextEntry(ZipEntry("files/$i.jpg")); zip.write(jpeg(b, 85)); zip.closeEntry(); state.value = ExportState.Busy(i + 1, pictures.size)
                }
                b.recycle()
            }
        }
    }
    /** The active route in a form that an inReach without a map screen can keep. */
    fun inReach(route: Gpx): File = File(dir, (route.name ?: "route").replace(Regex("[^\\p{L}\\p{N} ._-]"), "").trim().take(40).ifBlank { "route" } + " inReach.gpx").also { f -> f.bufferedWriter().use { GpxIo.writeRoute(it, route.name ?: "Route", GarminMap.thin(route.points)) } }

    private const val BLOCK = 900
    /** One unit of the map style on paper, in millimetres. Small letters are ten units. */
    private const val UNIT_MM = 0.18
}
