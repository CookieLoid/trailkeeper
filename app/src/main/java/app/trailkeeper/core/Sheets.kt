package app.trailkeeper.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sinh

/** Paper in millimetres, upright. */
enum class PaperSize(val label: String, val w: Double, val h: Double) {
    A5("A5", 148.0, 210.0), A4("A4", 210.0, 297.0), A3("A3", 297.0, 420.0), A2("A2", 420.0, 594.0), A1("A1", 594.0, 841.0), A0("A0", 841.0, 1189.0),
    LETTER("Letter", 215.9, 279.4), LEGAL("Legal", 215.9, 355.6), TABLOID("Tabloid", 279.4, 431.8)
}

/** How many metres on the ground go into a metre of paper, and the zoom level that has the right amount of detail for it. */
enum class MapScale(val n: Int, val zoom: Int, private val about: String) {
    K10(10_000, 16, key("Every building. For a small area.")), K15(15_000, 16, key("Orienteering and finding your way off trail.")), K24(24_000, 15, key("As on American topographic maps.")), K25(25_000, 15, key("The best choice for hiking and mountains.")),
    K48(48_000, 14, key("Twice the American scale.")), K50(50_000, 14, key("Long treks. Shows more country with less detail.")), K100(100_000, 13, key("To plan and see where you are in the region."));
    val use get() = tr(about)
    val label get() = "1:${n / 1000} 000"
}

/** One printed map: its lower left corner and its size on the ground, in metres on the kilometre grid. */
data class Sheet(val zone: Int, val north: Boolean, val e: Double, val n: Double, val w: Double, val h: Double, val col: Int = 0, val row: Int = 0) {
    fun at(right: Double, up: Double) = Utm.back(Utm(zone, north, e + right, n + up))
    val corners get() = listOf(at(0.0, 0.0), at(0.0, h), at(w, h), at(w, 0.0))
    val middle get() = at(w / 2, h / 2)
    fun has(p: GeoPoint, margin: Double = 0.0) = Utm.of(p, zone, north).let { it.e > e - margin && it.e < e + w + margin && it.n > n - margin && it.n < n + h + margin }
}

/** Divides an area over sheets of paper. Neighbours share a centimetre, so you can lay them against each other. */
data class SheetPlan(val paper: PaperSize = PaperSize.A4, val landscape: Boolean = false, val scale: MapScale = MapScale.K25, val cols: Int = 1, val rows: Int = 1) {
    val pageW get() = if (landscape) paper.h else paper.w
    val pageH get() = if (landscape) paper.w else paper.h
    /** The map itself, without the border that printers cannot reach and the text below. */
    val mapW get() = pageW - 2 * SIDE
    val mapH get() = pageH - TOP - BOTTOM
    private val groundW get() = mapW * scale.n / 1000; private val groundH get() = mapH * scale.n / 1000
    private val stepW get() = (mapW - SHARE) * scale.n / 1000; private val stepH get() = (mapH - SHARE) * scale.n / 1000
    val km get() = (groundW + (cols - 1) * stepW) / 1000 to (groundH + (rows - 1) * stepH) / 1000

    fun around(p: GeoPoint): List<Sheet> {
        val m = Utm.of(p); val left = m.e - (groundW + (cols - 1) * stepW) / 2; val top = m.n + (groundH + (rows - 1) * stepH) / 2
        return (0 until rows).flatMap { r -> (0 until cols).map { c -> Sheet(m.zone, m.north, left + c * stepW, top - groundH - r * stepH, groundW, groundH, c, r) } }
    }
    /** Only the sheets the route passes through, in reading order. */
    fun along(route: List<GeoPoint>): List<Sheet> {
        if (route.isEmpty()) return emptyList()
        val lons = Globe.along(route); val mid = GeoPoint((route.minOf { it.lat } + route.maxOf { it.lat }) / 2, Globe.lon((lons.min() + lons.max()) / 2)); val zone = Utm.zone(mid); val north = mid.lat >= 0
        val p = ArrayList<Utm>(); var last: Utm? = null; val fine = minOf(groundW, groundH) / 20
        for (g in route) { val u = Utm.of(g, zone, north); last?.let { l -> val k = ceil(maxOf(abs(u.e - l.e), abs(u.n - l.n)) / fine).toInt(); for (i in 1 until k) p.add(l.copy(e = l.e + (u.e - l.e) * i / k, n = l.n + (u.n - l.n) * i / k)) }; p.add(u); last = u }
        val e0 = p.minOf { it.e }; val e1 = p.maxOf { it.e }; val n0 = p.minOf { it.n }; val n1 = p.maxOf { it.n }; val room = 15.0 * scale.n / 1000
        val cols = maxOf(1, ceil((e1 - e0 + 2 * room - groundW) / stepW).toInt() + 1); val rows = maxOf(1, ceil((n1 - n0 + 2 * room - groundH) / stepH).toInt() + 1)
        val left = (e0 + e1 - groundW - (cols - 1) * stepW) / 2; val top = (n0 + n1 + groundH + (rows - 1) * stepH) / 2
        val all = (0 until rows).flatMap { r -> (0 until cols).map { c -> Sheet(zone, north, left + c * stepW, top - groundH - r * stepH, groundW, groundH, c, r) } }
        // A corner of the route that is also on the next sheet does not need one of its own.
        val kept = all.toMutableList(); val inner = 6.0 * scale.n / 1000
        for (s in all.sortedBy { s -> p.count { on(s, it, inner) } }) if (kept.size > 1 && p.none { u -> on(s, u, 0.0) && kept.none { it !== s && on(it, u, inner) } }) kept.remove(s)
        return kept
    }
    private fun on(s: Sheet, u: Utm, inner: Double) = u.e > s.e + inner && u.e < s.e + s.w - inner && u.n > s.n + inner && u.n < s.n + s.h - inner

    companion object { const val SIDE = 10.0; const val TOP = 12.0; const val BOTTOM = 27.0; const val SHARE = 10.0; const val MOST = 60 }
}

/** Squares of the web map projection, which both the map engine and Garmin pictures use. */
object Merc {
    fun x(lon: Double, z: Int) = (lon + 180) / 360 * (1 shl z)
    fun y(lat: Double, z: Int): Double { val s = sin(Math.toRadians(lat.coerceIn(-85.05, 85.05))); return (0.5 - ln((1 + s) / (1 - s)) / (4 * PI)) * (1 shl z) }
    fun lon(x: Double, z: Int) = x / (1 shl z) * 360 - 180
    fun lat(y: Double, z: Int) = Math.toDegrees(atan(sinh(PI * (1 - 2 * y / (1 shl z)))))
    /** Width of one square on the ground, in metres. */
    fun metres(lat: Double, z: Int) = 40_075_016.7 * cos(Math.toRadians(lat)) / (1 shl z)
}

/** One picture of a Garmin map: a block of four by four map squares. */
data class GarminPicture(val x: Int, val y: Int, val z: Int) {
    val north get() = Merc.lat(4.0 * y, z); val south get() = Merc.lat(4.0 * y + 4, z); val west get() = Merc.lon(4.0 * x, z); val east get() = Merc.lon(4.0 * x + 4, z)
}

enum class GarminDetail(private val text: String, val zoom: Int) { FINE(key("Most detail"), 16), NORMAL(key("Normal"), 15), WIDE(key("Large area"), 14); val label get() = tr(text) }

/** Garmin devices take pictures of at most 1024 by 1024 dots, and only so many of them. */
object GarminMap {
    const val SIDE = 1024
    /** Older devices stop here. */
    const val SMALL = 100
    const val MOST = 500
    fun around(p: GeoPoint, km: Int, d: GarminDetail): List<GarminPicture> {
        val half = km * 500 / (Merc.metres(p.lat, d.zoom) * 4); val x = Merc.x(p.lon, d.zoom) / 4; val y = Merc.y(p.lat, d.zoom) / 4
        return (floor(y - half).toInt()..floor(y + half).toInt()).flatMap { r -> (floor(x - half).toInt()..floor(x + half).toInt()).map { GarminPicture(it, r, d.zoom) } }
    }
    /** Every picture within [room] metres of the route. */
    fun along(route: List<GeoPoint>, d: GarminDetail, room: Double = 1000.0): List<GarminPicture> {
        val out = HashSet<GarminPicture>(); var last: GeoPoint? = null
        fun add(p: GeoPoint) { val w = Merc.metres(p.lat, d.zoom) * 4; val k = room / w; val x = Merc.x(p.lon, d.zoom) / 4; val y = Merc.y(p.lat, d.zoom) / 4; for (r in floor(y - k).toInt()..floor(y + k).toInt()) for (c in floor(x - k).toInt()..floor(x + k).toInt()) out.add(GarminPicture(c, r, d.zoom)) }
        for (p in route) { last?.let { l -> val n = (distanceM(l, p) / 300).toInt(); for (i in 1..n) add(Globe.between(l, p, i / (n + 1.0))) }; add(p); last = p }
        return out.sortedWith(compareBy({ it.y }, { it.x }))
    }
    /** The list of pictures and where each one lies, as Garmin reads it from doc.kml. */
    fun kml(name: String, pictures: List<GarminPicture>, credit: String): String {
        fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        fun d(v: Double) = String.format(java.util.Locale.ROOT, "%.8f", v)
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<kml xmlns=\"http://www.opengis.net/kml/2.2\">\n<Document>\n<name>${esc(name)}</name>\n<description>${esc(credit)}</description>\n")
            pictures.forEachIndexed { i, p -> append("<GroundOverlay><name>${i + 1}</name><drawOrder>60</drawOrder><Icon><href>files/$i.jpg</href></Icon><LatLonBox><north>${d(p.north)}</north><south>${d(p.south)}</south><east>${d(p.east)}</east><west>${d(p.west)}</west><rotation>0</rotation></LatLonBox></GroundOverlay>\n") }
            append("</Document>\n</kml>\n")
        }
    }
    /** Garmin keeps about this many points of a route on an inReach without a map screen. */
    const val POINTS = 200
    /** The points that matter most for the shape of the route, at most [max]. Garmin would otherwise leave points out by itself. */
    fun thin(p: List<GeoPoint>, max: Int = POINTS): List<GeoPoint> {
        if (p.size <= max) return p
        val k = cos(Math.toRadians(p[0].lat)); val x = DoubleArray(p.size) { p[it].lon * k }; val y = DoubleArray(p.size) { p[it].lat }; val keep = sortedSetOf(0, p.size - 1)
        class Part(val a: Int, val b: Int) {
            val far: Int; val off: Double
            init { var f = -1; var o = -1.0; val dx = x[b] - x[a]; val dy = y[b] - y[a]; val n = dx * dx + dy * dy
                for (i in a + 1 until b) { val t = if (n == 0.0) 0.0 else (((x[i] - x[a]) * dx + (y[i] - y[a]) * dy) / n).coerceIn(0.0, 1.0); val q = Math.hypot(x[i] - x[a] - t * dx, y[i] - y[a] - t * dy); if (q > o) { o = q; f = i } }; far = f; off = o }
        }
        val parts = java.util.PriorityQueue<Part>(compareByDescending { it.off }); parts.add(Part(0, p.size - 1))
        while (keep.size < max) { val w = parts.poll() ?: break; if (w.far < 0) continue; keep.add(w.far); parts.add(Part(w.a, w.far)); parts.add(Part(w.far, w.b)) }
        return keep.map { p[it] }
    }
}
