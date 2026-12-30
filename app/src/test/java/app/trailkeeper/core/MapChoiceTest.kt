package app.trailkeeper.core

import app.trailkeeper.core.MapChoice.Show.ONLINE
import app.trailkeeper.core.MapChoice.Show.OWN
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

class MapChoiceTest {
    private var t = 100_000L
    private fun MapChoice.at(share: Double, full: Boolean, online: Boolean = true, middle: Boolean = share > 0.4, own: Boolean = true, close: Boolean = false, wait: Long = 0) = pick(share, middle, online, own, close, full, run { t += wait; t })

    @Test fun `your own map shows when it covers the screen`() { val c = MapChoice(); assertEquals(OWN, c.at(1.0, false)); assertEquals(OWN, c.at(1.0, true)); assertEquals(OWN, c.at(1.0, true, online = false)) }
    @Test fun `near its edge everything switches together, once the online map is complete`() {
        val c = MapChoice(); c.at(1.0, false); assertEquals(OWN, c.at(0.8, false)); assertEquals(OWN, c.at(0.8, false, wait = 9000)); assertEquals(ONLINE, c.at(0.8, true)); assertEquals(OWN, c.at(1.0, true))
    }
    @Test fun `where you are on your own map, it does not wait for ever`() {
        val c = MapChoice(); assertEquals(ONLINE, c.at(0.4, false, middle = true)); assertEquals(t + MapChoice.PATIENCE_MS, c.checkAt); assertEquals(ONLINE, c.at(0.4, false, middle = true, wait = 2000))
        assertEquals(OWN, c.at(0.4, false, middle = true, wait = 2500)); assertEquals(OWN, c.at(0.4, false, middle = true, wait = 100)); assertEquals(ONLINE, c.at(0.4, true, middle = true)); assertEquals(ONLINE, c.at(0.4, false, middle = true, wait = 1000))
    }
    @Test fun `a strip of your own map never shows up while you look somewhere else`() { val c = MapChoice(); c.at(1.0, false); for (i in 1..9) assertEquals(ONLINE, c.at(0.3, false, middle = false, wait = 2000)) }
    @Test fun `without internet your own map wins`() {
        val c = MapChoice(); c.at(0.6, true); assertEquals(OWN, c.at(0.6, true, online = false)); assertEquals(OWN, c.at(0.1, false, online = false, middle = false)); assertEquals(ONLINE, c.at(0.1, true, online = false, middle = false)); assertEquals(ONLINE, c.at(0.0, false, online = false))
    }
    @Test fun `close in, and OpenTopoMap first`() {
        val c = MapChoice(); assertEquals(OWN, c.at(0.9, true, close = true)); assertEquals(OWN, c.at(1.0, true, own = false, close = true)); assertEquals(ONLINE, c.at(1.0, true, own = false))
    }
    @Test fun `share of the screen`() {
        val v = Area(0.0, 0.0, 10.0, 10.0); assertEquals(0.0, MapChoice.share(v) { _, _ -> false }, 0.0); assertEquals(1.0, MapChoice.share(v) { _, _ -> true }, 0.0)
        assertEquals(0.5, MapChoice.share(v) { la, lo -> la + lo < 10 }, 0.03); assertTrue(MapChoice.share(v) { la, _ -> la < 9.99 } < 0.999)
    }

    @Test fun `only empty squares at the edge are outside a map`() {
        val thin = java.util.BitSet(); listOf(0, 1, 5, 12, 24).forEach(thin::set) // 5 by 5: a corner, a lake in the middle, and the last square
        assertEquals("{0, 1, 5, 24}", MapCoverage.outside(thin, 5, 5).toString())
    }
    @Test fun `the outline map covers the world and other files are refused`() {
        val w = MapCoverage.read(File("src/main/assets/world.map")); if (w != null) assertTrue(w.has(50.8, 4.4))
        assertEquals(null, MapCoverage.read(File("src/main/assets/style.zip")))
    }
    /** Runs only where the real map is available: set TREK_MAPS to a folder with Belgium_oam.osm.map. */
    @Test fun `Belgium ends where its border does`() {
        val f = System.getenv("TREK_MAPS")?.let { File(it, "Belgium_oam.osm.map") }; org.junit.Assume.assumeTrue(f != null && f.exists()); val m = MapCoverage.read(f!!)!!
        for ((la, lo) in listOf(51.05 to 3.72, 50.85 to 4.35, 50.25 to 5.35, 51.23 to 2.92, 49.69 to 5.82, 51.48 to 4.76, 50.5 to 6.25, 51.4 to 2.5)) assertTrue("$la $lo", m.has(la, lo))
        for ((la, lo) in listOf(49.6 to 2.5, 50.0 to 3.0, 49.5 to 4.0, 52.0 to 4.0)) assertFalse("$la $lo", m.has(la, lo))
        // Drawing goes by rectangles, which must say the same as the squares.
        val r = java.util.Random(1); repeat(3000) { val la = 49.42 + r.nextDouble() * 2.15; val lo = 2.12 + r.nextDouble() * 4.45; assertEquals("$la $lo", m.has(la, lo), m.areas.any { la > it.south && la <= it.north && lo >= it.west && lo < it.east }) }
        assertTrue("${m.areas.size}", m.areas.size < 600)
    }

    @Test fun `overview has the world in it`() {
        val o = Overview(File("src/main/assets/overview.bin").readBytes()); val far = o.shapes(3).sumOf { it.points.size }; val near = o.shapes(9).sumOf { it.points.size }; assertTrue("$far $near", far * 5 < near)
        assertTrue(o.countries.size > 180); assertTrue(o.countries.any { it.name == "Belgium" }); assertEquals(o.countries.size, o.countries.map { it.name }.toSet().size)
        val b = o.towns.first { it.name == "Brussels" }; assertTrue(b.capital); assertEquals((4.35 + 180) / 360, b.x.toDouble(), 0.0003); assertEquals(0.3354, b.y.toDouble(), 0.0005)
        for (z in 2..9) o.shapes(z).forEach { s -> assertTrue(s.left >= 0 && s.right <= 1.0001f && s.top >= 0 && s.bottom <= 1.0001f && s.points.size >= 4) }
        assertTrue(o.shapes(9).any { it.kind == Overview.Kind.MAIN && it.touches(0.5120, 0.3350, 0.5123, 0.3356) }) // the roads around Brussels
        assertTrue(Overview.shows(6f, 6)); assertFalse(Overview.shows(9f, 6))
    }

    /** Marked routes: one colour at every zoom level, never thicker when you zoom out, and none on the overview. */
    @Test fun `map style draws routes the same way at every zoom level`() {
        val x = ZipFile(File("src/main/assets/style.zip")).use { z -> DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(z.getInputStream(z.getEntry("Elevate.xml"))).documentElement }
        val rules = x.getElementsByTagName("rule").let { l -> (0 until l.length).map { l.item(it) as Element } }
        val routes = rules.single { it.getAttribute("cat") == "h_routes" }.getElementsByTagName("line").let { l -> (0 until l.length).map { l.item(it) as Element } }
        assertEquals(1, routes.map { it.getAttribute("stroke").takeLast(6) }.toSet().size)
        val width = (10..20).map { z -> routes.filter { l -> (l.parentNode as Element).let { r -> z >= r.getAttribute("zoom-min").toInt() && z <= (r.getAttribute("zoom-max").toIntOrNull() ?: 99) } }.also { assertEquals("zoom $z", 1, it.size) }.single().getAttribute("stroke-width").toDouble() * Math.pow(1.5, maxOf(0, z - 12).toDouble()) }
        width.zipWithNext { a, b -> assertTrue("$width", b >= a - 0.01) }; assertTrue(routes.all { (it.parentNode as Element).getAttribute("zoom-min").toInt() >= 10 })
        val wood = rules.single { it.getAttribute("v") == "forest|wood" && it.getAttribute("closed") == "yes" }; assertEquals("8", wood.getAttribute("zoom-min")); assertEquals(0, wood.getElementsByTagName("rule").length)
        assertFalse("frame around each map", rules.any { it.getAttribute("v") == "map_inner" })
        assertFalse(rules.any { it.getAttribute("cat") == "waymarks" && it.getElementsByTagName("line").length > 0 })
    }
}
