package app.trailkeeper.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.sin

class SheetsTest {
    private val ardennes = GeoPoint(50.133, 5.789)
    private val walk = (0..400).map { GeoPoint(50.13 + it * 0.0002, 5.79 + sin(it / 25.0) * 0.03) }

    @Test fun `a sheet has the size its scale says`() {
        val s = SheetPlan().around(ardennes).single(); assertEquals(190.0 * 25, s.w, 0.01); assertEquals((297 - 39) * 25.0, s.h, 0.01)
        // On the real, slightly flattened earth. The round earth of distanceM is 0.3 % off from east to west.
        val (a, b) = s.at(0.0, 0.0) to s.at(s.w, 0.0); val f = Math.toRadians((a.lat + b.lat) / 2); val k = 1 - 0.00669438 * sin(f) * sin(f); val ns = 6378137 * (1 - 0.00669438) / Math.pow(k, 1.5) * Math.toRadians(b.lat - a.lat); val ew = 6378137 / Math.sqrt(k) * Math.cos(f) * Math.toRadians(b.lon - a.lon)
        assertEquals(s.w, Math.hypot(ns, ew), 3.0); assertTrue(distanceM(s.middle, ardennes) < 1)
        for (p in PaperSize.entries) for (k in MapScale.entries) for (l in listOf(false, true)) { val q = SheetPlan(p, l, k).around(ardennes).single(); assertEquals(SheetPlan(p, l, k).mapW * k.n / 1000, q.w, 0.01); assertTrue(q.w > 0 && q.h > 0) }
        assertEquals("1:25 000", MapScale.K25.label)
    }
    @Test fun `neighbours share a centimetre of paper`() {
        val a = SheetPlan(cols = 2, rows = 2).around(ardennes); assertEquals(4, a.size); assertEquals(a[0].e + a[0].w - 250, a[1].e, 0.01); assertEquals(a[0].n + 250, a[2].n + a[2].h, 0.01); assertTrue(a[0].n > a[2].n)
    }
    @Test fun `every part of the route is on a sheet, and no sheet is empty`() {
        for (k in listOf(MapScale.K10, MapScale.K25, MapScale.K50)) for (p in listOf(PaperSize.A5, PaperSize.A4, PaperSize.A3)) {
            val s = SheetPlan(p, scale = k).along(walk); assertTrue(walk.all { w -> s.any { it.has(w) } }); assertTrue("$k $p", s.all { q -> walk.any { q.has(it, 300.0) } })
        }
        assertEquals(1, SheetPlan(scale = MapScale.K50).along(walk).size); assertTrue(SheetPlan(scale = MapScale.K10).along(walk).size in 3..12); assertEquals(1, SheetPlan().along(listOf(ardennes)).size)
    }
    @Test fun `Garmin pictures cover the area and join up`() {
        val g = GarminMap.around(ardennes, 20, GarminDetail.NORMAL); assertTrue("${g.size}", g.size in 49..100); assertTrue(g.any { ardennes.lat in it.south..it.north && ardennes.lon in it.west..it.east })
        val a = g[0]; val right = g.first { it.x == a.x + 1 && it.y == a.y }; assertEquals(a.east, right.west, 1e-12); val down = g.first { it.x == a.x && it.y == a.y + 1 }; assertEquals(a.south, down.north, 1e-12)
        val w = GarminMap.along(walk, GarminDetail.FINE); assertEquals(w.size, w.toSet().size); assertTrue(walk.all { p -> w.any { p.lat in it.south..it.north && p.lon in it.west..it.east } }); assertTrue(w.size < 60)
        val k = GarminMap.kml("A & B", w, "c"); assertTrue("A &amp; B" in k); assertEquals(w.size, Regex("<GroundOverlay>").findAll(k).count()); javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(k.byteInputStream())
    }
    @Test fun `a thinned route keeps its shape`() {
        val t = GarminMap.thin(walk); assertEquals(200, t.size); assertEquals(walk.first(), t.first()); assertEquals(walk.last(), t.last()); assertEquals(t, t.sortedBy { walk.indexOf(it) })
        val whole = RouteFollower(walk).lengthM; assertEquals(whole, RouteFollower(t).lengthM, whole * 0.002); assertEquals(walk.take(5), GarminMap.thin(walk.take(5))); assertEquals(12, GarminMap.thin(walk, 12).size)
        assertEquals(2, GarminMap.thin(listOf(ardennes, ardennes, ardennes), 2).size)
    }
    /** Every number in the table must point at the object it names, or readers reject the file. */
    @Test fun `the PDF is put together correctly`() {
        val o = ByteArrayOutputStream(); Pdf(o).use { p -> val i = p.image(byteArrayOf(-1, -40, -1, -39), 1, 1); repeat(2) { p.page(210.0, 297.0) { image(i, 10.0, 10.0, 100.0, 50.0); text("Château (T3) \u4e2d", 10.0, 20.0, 3.0, true, halo = true); line(0.0, 0.0, 50.0, 0.0, 0x161616, 0.2) } } }
        val s = o.toString("ISO-8859-1"); val x = s.substringAfterLast("startxref\n").substringBefore('\n').toInt(); assertTrue(s.startsWith("%PDF-1.5")); assertTrue(s.substring(x).startsWith("xref")); val rows = Regex("(\\d{10}) 00000 n").findAll(s).map { it.groupValues[1].toInt() }.toList()
        rows.forEachIndexed { i, at -> assertTrue("${i + 1}", s.substring(at).startsWith("${i + 1} 0 obj")) }; assertTrue("/Count 2" in s); assertTrue("Ch\u00e2teau \\(T3\\) ?" in s); assertTrue("[0 0 595.276 841.89]" in s)
        Regex("/Length (\\d+)>>\nstream\n").findAll(s).forEach { m -> assertTrue(s.substring(m.range.last + 1 + m.groupValues[1].toInt()).startsWith("\nendstream")) }
        assertEquals(50 * 72 / 25.4, Regex("0 841.89 m (\\S+) 841.89 l").find(s)!!.groupValues[1].toDouble(), 0.001)
    }
    @Test fun `grid and map squares agree`() { val s = SheetPlan().around(ardennes).single(); val c = s.corners; assertTrue(abs(Merc.lat(Merc.y(c[0].lat, 15), 15) - c[0].lat) < 1e-9); assertEquals(786.0, Merc.metres(50.0, 15), 1.0) }
}
