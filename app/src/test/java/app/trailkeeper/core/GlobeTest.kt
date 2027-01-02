package app.trailkeeper.core

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class GlobeTest {
    @Test fun `the world repeats to both sides`() {
        assertEquals(0..0, Globe.copies(100.0, 800, 1000.0)); assertEquals(0..0, Globe.copies(0.0, 1000, 1000.0)); assertEquals(-1..0, Globe.copies(-1.0, 800, 1000.0)); assertEquals(0..1, Globe.copies(900.0, 800, 1000.0)); assertEquals(-1..1, Globe.copies(-500.0, 2000, 1000.0))
    }
    @Test fun `a meridian has one name`() { assertEquals(-179.0, Globe.lon(181.0), 1e-9); assertEquals(179.0, Globe.lon(-181.0), 1e-9); assertEquals(5.6, Globe.lon(5.6), 0.0); assertEquals(180.0, Globe.lon(180.0), 0.0); assertEquals(5.0, Globe.lon(725.0), 1e-9) }
    @Test fun `a line over the date line stays short`() {
        val l = Globe.along(listOf(179.5, 179.9, -179.8, -179.0, 179.9).map { GeoPoint(-16.8, it) }); listOf(179.5, 179.9, 180.2, 181.0, 179.9).zip(l).forEach { (a, b) -> assertEquals(a, b, 1e-9) }
        assertEquals(listOf(181.0), Globe.along(listOf(GeoPoint(0.0, -179.0)), 179.0)); assertEquals(listOf(5.0, 6.0), Globe.along(listOf(GeoPoint(50.0, 5.0), GeoPoint(50.0, 6.0))))
    }
    @Test fun `a route over the date line needs the two areas next to it`() {
        val a = GeoPoint(-16.8, 179.98); val b = GeoPoint(-16.7, -179.97)
        assertEquals(setOf("E175_S20", "W180_S20"), Routing.needed(a, b).toSet()); assertEquals(Routing.needed(a, b).toSet(), Routing.needed(b, a).toSet())
        val m = Globe.between(a, b, 0.5); assertEquals(-179.995, m.lon, 1e-9); assertTrue(distanceM(a, m) < distanceM(a, b))
        // A whole country from edge to edge is still seen as that wide.
        assertEquals(72, Routing.tiles(GeoPoint(61.0, -180.0), GeoPoint(61.0, 180.0), -0.02).distinct().size)
    }
    private val tall by lazy { TallIndex(File("src/main/assets/tall.bin").readBytes()) }
    @Test fun `known towers are in the list with their height`() {
        assertTrue(tall.size > 200_000)
        // Eiffel Tower, and the television tower of Berlin.
        fun near(la: Double, lo: Double) = tall.find(la - 0.002, lo - 0.002, la + 0.002, lo + 0.002, 15).maxOf { it.height }
        assertTrue(near(48.8583, 2.2945) in 300..335); assertTrue(near(52.5208, 13.4094) in 360..370)
        assertTrue(tall.find(-90.0, -180.0, 90.0, 180.0, 15).all { it.height in 0..830 })
    }
    @Test fun `zoomed out only the tallest show`() {
        fun n(z: Int) = tall.find(50.0, 4.0, 51.0, 5.0, z)
        assertTrue(n(10).isEmpty()); assertTrue(n(11).all { it.height >= 150 }); val (a, b, c) = listOf(n(11).size, n(13).size, n(15).size); assertTrue(b > a); assertTrue(c > b)
    }
    @Test fun `symbols never hide each other and the tallest wins`() {
        val p = GeoPoint(50.0, 5.0); val all = listOf(Tall(p, TallKind.CHIMNEY, 0), Tall(p, TallKind.MAST, 120), Tall(GeoPoint(50.0, 5.1), TallKind.TOWER, 40))
        val m = Tall.fit(all, 2f) { (((it.lon - 5) * 1000).toFloat()) to 0f }; assertEquals(listOf(120, 40), m.map { it.it.height }); assertTrue(m.all { it.label })
    }
}
