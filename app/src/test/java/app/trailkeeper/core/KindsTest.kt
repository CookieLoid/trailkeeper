package app.trailkeeper.core

import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer

class KindsTest {
    @After fun english() { Words.use(Lang.EN) { "{}" } }
    private fun symbols() = Symbols(File("src/main/assets/symbols.json").readText())
    private fun first(q: String, all: List<Kind>) = Kinds.find(q, all).firstOrNull()?.symbol?.id
    @Test fun `a kind of place, however you type it`() {
        val all = Kinds.all(symbols().all)
        for (q in listOf("drinking water", "drink water", "Water drinking", "drinkingwater", "drinking_water", "drinki")) assertEquals(q, "drinking_water", first(q, all))
        assertEquals("pt_bus", first("bus stop", all)); assertEquals("castle", first("castle", all)); assertEquals("church", first("church", all)); assertEquals("spring", first("spring", all)); assertEquals(SpotKind.BIVOUAC, Kinds.find("bivouac", all).first().spot)
        assertNull(first("la roche", all)); assertNull(first("wa", all)); assertNull(first("Houffalize", all)); assertEquals("water" , 1, Kinds.find("water", all).count { it.symbol?.id == "drinking_water" })
    }
    @Test fun `in your language and in English`() {
        Words.use(Lang.NL) { File("src/main/assets/lang/$it").readText() }; val all = Kinds.all(symbols().all)
        for (q in listOf("drinkwater", "drink water", "drinking water")) assertEquals(q, "drinking_water", first(q, all)); assertEquals("pt_bus", first("bushalte", all)); assertEquals("castle", first("kasteel", all))
    }
    @Test fun `the closest of a list, also over the date line`() {
        val lat = doubleArrayOf(0.0, 0.0, 1.0, 0.0); val lon = doubleArrayOf(179.0, -179.9, 179.9, 100.0)
        assertEquals(listOf(1, 0, 2), Kinds.closest(GeoPoint(0.0, 179.8), 3, 4, { lat[it] }, { lon[it] }) { true }); assertEquals(listOf(3), Kinds.closest(GeoPoint(0.0, 179.8), 3, 4, { lat[it] }, { lon[it] }) { it == 3 })
    }
    private val marks by lazy { MarkIndex(ByteBuffer.wrap(File("src/main/assets/landmarks.pack").readBytes())) }
    @Test fun `landmarks all over the world`() {
        for (p in listOf(GeoPoint(50.13, 5.79), GeoPoint(45.92, 6.87), GeoPoint(-33.87, 151.2), GeoPoint(35.68, 139.7), GeoPoint(40.01, -105.3), GeoPoint(-41.29, 174.8))) for (k in listOf(MarkKind.WATER, MarkKind.VIEWPOINT, MarkKind.CHURCH)) {
            val l = marks.closest(p, k, 15); assertEquals("$p $k", 15, l.size); val far = l.map { distanceM(p, it.point) }; assertEquals(far.sorted(), far); assertTrue(l.all { it.kind == k })
            // Nothing closer was missed.
            val d = far.last() / 111_000; val w = d / Math.cos(Math.toRadians(p.lat)); val box = marks.find(p.lat - d, p.lon - w, p.lat + d, p.lon + w, listOf(k)).map { distanceM(p, it.point) }.sorted().take(15); assertEquals(box, far)
        }
    }
    @Test fun `landmarks are where they should be`() {
        // The castle of Bouillon and the cathedral of Brussels are well known, so this also checks that north and east were not swapped.
        assertTrue(distanceM(GeoPoint(49.7925, 5.0655), marks.closest(GeoPoint(49.7925, 5.0655), MarkKind.CASTLE, 1).single().point) < 250)
        assertTrue(distanceM(GeoPoint(50.8476, 4.3600), marks.closest(GeoPoint(50.8476, 4.3600), MarkKind.CHURCH, 1).single().point) < 100)
    }
    @Test fun `the important ones win when there is no room`() {
        val a = Landmark(GeoPoint(0.0, 0.0), MarkKind.CHURCH); val b = Landmark(GeoPoint(0.0, 5.0), MarkKind.WATER); val c = Landmark(GeoPoint(0.0, 60.0), MarkKind.SPRING)
        assertEquals(listOf(b, c), MarkIndex.fit(listOf(a, b, c), 1f, emptyList()) { it.lon.toFloat() to it.lat.toFloat() }.map { it.first })
    }
}
