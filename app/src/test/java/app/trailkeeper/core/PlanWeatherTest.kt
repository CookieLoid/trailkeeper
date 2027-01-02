package app.trailkeeper.core

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class PlanWeatherTest {
    @Test fun `tiles are named after their south-west corner`() {
        val g = { a: Double, b: Double -> GeoPoint(a, b) }
        assertEquals(listOf("E5_N45"), Routing.tiles(g(46.5, 7.7), g(46.6, 7.8)))
        assertEquals(listOf("E5_N45", "E5_N50"), Routing.tiles(g(49.99, 6.0), g(49.9, 6.0)))
        assertEquals(listOf("W75_S55"), Routing.tiles(g(-51.0, -73.0), g(-51.1, -73.1)))
        assertEquals("45°N to 50°N, 5°E to 10°E", Routing.describe("E5_N45")); assertEquals("55°S to 50°S, 75°W to 70°W", Routing.describe("W75_S55"))
    }
    @Test fun `trail grades`() {
        assertEquals(0, Routing.grade("x\thighway=path\t")); assertEquals(1, Routing.grade("highway=path sac_scale=hiking\t"))
        assertEquals(3, Routing.grade("sac_scale=demanding_mountain_hiking surface=rock")); assertEquals(7, Routing.grade("highway=via_ferrata"))
    }
    @Test fun `walking time follows the standard rule`() {
        val flat = listOf(GeoPoint(50.0, 5.0, 100.0), GeoPoint(50.0 + 8000 / 111195.0, 5.0, 100.0))
        assertEquals(2.0, Routing.walkMs(flat) / 3.6e6, 0.01)
        assertEquals(3.0, Routing.walkMs(listOf(flat[0], flat[1].copy(ele = 700.0))) / 3.6e6, 0.01)
    }
    @Test fun `forecast asks for start, top and finish, rounded`() {
        val a = Forecast.places(listOf(GeoPoint(46.49451, 7.67351, 1200.0), GeoPoint(46.5, 7.72, 2700.0), GeoPoint(46.549, 7.764, 1400.0)))
        assertEquals(listOf("Start", "Highest point", "Finish"), a.map { it.name })
        val u = Forecast.url(a); assertTrue(u, "latitude=46.49,46.50,46.55&" in u && "elevation=1200,2700,1400" in u); assertFalse("46.4945" in u)
        assertEquals(1, Forecast.places(listOf(GeoPoint(50.0, 5.0), GeoPoint(50.01, 5.0))).size)
    }
    @Test fun `forecast is read and dangers are found`() {
        val body = """{"elevation":2700.0,"timezone":"Europe/Zurich","hourly":{"time":[1000000800,1000004400,1000008000],"temperature_2m":[5.0,4.0,null],
          "apparent_temperature":[1.0,-11.0,0],"precipitation_probability":[10,null,0],"precipitation":[0.0,6.2,0],"snowfall":[0,0,0],"weather_code":[1,95,0],
          "wind_speed_10m":[10,30,0],"wind_gusts_10m":[20,75.5,0],"freezing_level_height":[3000.0,null,0]},"daily":{"sunrise":[1000000000],"sunset":[1000040000]}}"""
        val s = Forecast.parse(Forecast.wrap(body, listOf(Forecast.Ask("Top", GeoPoint(46.5, 7.7))), 1000000800000)); val p = s.places.single()
        assertEquals(2, p.hours.size); assertNull(p.hours[1].rainChance)
        val r = p.risks(1000000800000, 24); assertEquals(4, r.size); assertTrue(r.all { it.at == 1000004400000 }); assertTrue(r.first().text == "Thunderstorms")
        assertTrue(p.risks(1000000800000, 0).isEmpty())
        assertTrue(s.covers(listOf(Forecast.Ask("a", GeoPoint(46.52, 7.7, 2600.0))))); assertFalse(s.covers(listOf(Forecast.Ask("a", GeoPoint(47.5, 7.7)))))
        assertFalse(s.covers(listOf(Forecast.Ask("a", GeoPoint(46.5, 7.7, 1200.0)))))
    }
    /** Runs only where real routing data is available: set TREK_SEGMENTS to a folder with E5_N45.rd5. */
    @Test fun `real alpine routes respect the difficulty`() {
        val seg = System.getenv("TREK_SEGMENTS")?.let(::File); assumeTrue(seg != null && File(seg, "E5_N45.rd5").exists())
        val r = Routing(File("src/main/assets/routing/hiking-mountain.brf"), seg!!); val a = GeoPoint(46.4945, 7.6735); val b = GeoPoint(46.549, 7.764)
        fun len(l: Level) = (r.route(a, b, l) as RouteResult.Found).leg.let { g -> assertTrue(g.points.all { it.ele != null }); g.hardest to g.points.zipWithNext { x, y -> distanceM(x, y) }.sum() }
        val easy = len(Level.EASY); val mid = len(Level.MOUNTAIN)
        println("easy $easy mountain $mid"); assertEquals(1, easy.first); assertEquals(2, mid.first); assertTrue(easy.second > mid.second + 3000)
        assertEquals(RouteResult.Missing(listOf("E5_S55")), r.route(GeoPoint(-50.2, 5.6), GeoPoint(-50.21, 5.61), Level.EASY))
        // A summit only reached by harder paths must be refused or flagged, never passed off as easy.
        val top = r.route(a, GeoPoint(46.4958, 7.7718), Level.EASY); println("high target: ${(top as? RouteResult.Found)?.leg?.hardest ?: top}")
        assertTrue(top == RouteResult.NoPath || (top as RouteResult.Found).leg.hardest > 1)
    }
}
