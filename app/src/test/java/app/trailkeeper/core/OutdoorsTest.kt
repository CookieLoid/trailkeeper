package app.trailkeeper.core

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class OutdoorsTest {
    private val spots = SpotIndex(File("src/main/assets/spots.bin").readBytes())
    @Test fun `known Belgian bivouac zones are there`() {
        assertTrue(spots.size > 70_000)
        val z = spots.near(GeoPoint(50.843, 5.4721), 200.0, setOf(SpotKind.BIVOUAC))!!; assertEquals("Bivakzone Hooilingen", z.name)
        assertNull(spots.near(GeoPoint(50.843, 5.4721), 200.0, setOf(SpotKind.HUT)))
        assertNotNull(spots.near(GeoPoint(50.5607, 6.0589), 200.0, setOf(SpotKind.BIVOUAC)))
        assertTrue(spots.find(49.5, 2.5, 51.5, 6.4, setOf(SpotKind.BIVOUAC)).size > 60)
    }
    @Test fun `search matches a plain scan`() {
        val all = spots.find(-90.0, -180.0, 90.0, 180.0, SpotKind.entries.toSet()); assertEquals(spots.size, all.size)
        val want = all.filter { it.point.lat in 45.0..46.0 && it.point.lon in 6.0..8.0 && it.kind == SpotKind.HUT }
        assertEquals(want, spots.find(45.0, 6.0, 46.0, 8.0, setOf(SpotKind.HUT))); assertTrue(want.size > 50)
    }
    @Test fun `camping rules are complete and match the maps`() {
        val laws = Laws(File("src/main/assets/laws.json").readText())
        assertTrue(laws.all.size >= 70); assertEquals(laws.all.size, laws.all.map { it.code }.toSet().size)
        for (l in laws.all) { assertTrue(l.code, l.short.length in 10..200 && l.sources.isNotEmpty() && l.can.size + l.cannot.size > 0); assertTrue(l.code, l.sources.all { it.url.startsWith("http") }) }
        fun c(m: String) = laws.of(laws.codes(m)).map { it.code }
        assertEquals(listOf("BE"), c("Belgium")); assertEquals(listOf("CZ"), c("Czech-Republic")); assertEquals(listOf("GB"), c("UK-Scotland")); assertEquals(listOf("DE"), c("Bayern"))
        assertEquals(listOf("US"), c("California")); assertEquals(listOf("NP"), c("Nepal")); assertEquals(listOf("FR", "ES", "AD"), c("Pyrenees")); assertTrue("CH" in c("Alps-West")); assertEquals(emptyList<String>(), c("UK-Ascension"))
        assertEquals(listOf("SK"), c("Slovakia")); assertEquals(listOf("LU"), c("Luxembourg")); assertEquals(listOf("KG"), c("Kyrgyzstan"))
    }
}
