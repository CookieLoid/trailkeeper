package app.trailkeeper.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UtmTest {
    private fun p(lat: Double, lon: Double) = GeoPoint(lat, lon)
    /** Worked out separately with the USGS series, which shares no formula with the app. */
    @Test fun `known places`() {
        val eiffel = Utm.of(p(48.8583701, 2.2944813)); assertEquals(31, eiffel.zone); assertEquals(448250.6, eiffel.e, 0.1); assertEquals(5411951.6, eiffel.n, 0.1); assertEquals("31U DQ 48250 11951", eiffel.mgrs(5))
        val cn = Utm.of(p(43.642567, -79.387139)); assertEquals(17, cn.zone); assertEquals(630084.3, cn.e, 1.0); assertEquals(4833438.5, cn.n, 1.0); assertEquals("17T PJ 3008 3343", cn.mgrs())
        val south = Utm.of(p(-33.857, 151.215)); assertEquals(56, south.zone); assertEquals("56H", south.mgrs(0).take(3)); assertTrue(south.n in 6_200_000.0..6_300_000.0)
        val middle = Utm.of(p(0.0, 3.0)); assertEquals(500_000.0, middle.e, 1e-6); assertEquals(0.0, middle.n, 1e-6)
    }
    @Test fun `there and back again, anywhere`() {
        for (la in listOf(-79.0, -45.5, -0.1, 0.1, 27.9, 46.5, 58.2, 70.0, 83.0)) for (lo in listOf(-179.5, -71.2, -0.3, 5.8, 8.45, 86.9, 179.2)) {
            val u = Utm.of(p(la, lo)); val b = Utm.back(u); assertTrue("$la $lo", distanceM(p(la, lo), b) < 0.01); val next = Utm.of(p(la, lo), (u.zone % 60) + 1); if (la < 70) assertTrue(distanceM(p(la, lo), Utm.back(next)) < 0.05 || u.zone == 60)
        }
    }
    @Test fun `odd zones of the north`() { assertEquals(32, Utm.zone(p(60.4, 5.3))); assertEquals(33, Utm.zone(p(78.2, 15.6))); assertEquals(31, Utm.zone(p(50.1, 5.8))); assertEquals(1, Utm.zone(p(0.0, -180.0))) }
    @Test fun `grid north leans the right way`() { assertEquals(2.14, Utm.convergence(p(50.133, 5.789)), 0.02); assertEquals("2.1° E", Utm.angle(2.14)); assertEquals("0.4° W", Utm.angle(-0.42)) }
    @Test fun `a kilometre is a kilometre`() { val a = Utm.of(p(50.1, 5.8)); val d = distanceM(Utm.back(a), Utm.back(a.copy(e = a.e + 1000))); assertEquals(1000.0, d, 4.0) }
}
