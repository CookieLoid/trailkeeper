package app.trailkeeper.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class GuideDaylightTest {
    @After fun metric() { Format.imperial = false }
    private val brussels = GeoPoint(50.85, 4.35)
    private fun minutes(ms: Long, zone: String) = Instant.ofEpochMilli(ms).atZone(ZoneId.of(zone)).toLocalTime().let { it.hour * 60 + it.minute }

    /** Published times for these places, which round to a minute and use slightly different refraction. */
    @Test fun sunMatchesPublishedTimes() {
        val summer = Daylight.of(brussels, LocalDate.of(2026, 6, 21)); assertEquals(5 * 60 + 29.0, minutes(summer.rise!!, "Europe/Brussels").toDouble(), 3.0); assertEquals(22 * 60 + 0.0, minutes(summer.set!!, "Europe/Brussels").toDouble(), 3.0)
        val winter = Daylight.of(brussels, LocalDate.of(2026, 12, 21)); assertEquals(8 * 60 + 42.0, minutes(winter.rise!!, "Europe/Brussels").toDouble(), 3.0); assertEquals(16 * 60 + 39.0, minutes(winter.set!!, "Europe/Brussels").toDouble(), 3.0)
    }
    @Test fun sunFarFromGreenwichStaysOnTheRightDay() {
        for ((p, z) in listOf(GeoPoint(-43.5, 172.6) to "Pacific/Auckland", GeoPoint(37.7, -119.6) to "America/Los_Angeles")) {
            val d = LocalDate.of(2026, 3, 20); val s = Daylight.of(p, d); val zone = ZoneId.of(z)
            assertEquals(d, Instant.ofEpochMilli(s.rise!!).atZone(zone).toLocalDate()); assertEquals(d, Instant.ofEpochMilli(s.set!!).atZone(zone).toLocalDate())
            assertEquals(12.1, (s.set!! - s.rise!!) / 3_600_000.0, 0.2) // the equinox, so about half a day anywhere
        }
    }
    @Test fun noSunriseNearThePoles() {
        val north = GeoPoint(78.2, 15.6)
        assertNull(Daylight.of(north, LocalDate.of(2026, 12, 21)).rise); assertNull(Daylight.of(north, LocalDate.of(2026, 6, 21)).set)
    }

    private val guide by lazy { Guide(File("src/main/assets/guide.json").readText()) }
    @Test fun guideIsCompleteForEveryone() {
        for (e in Experience.entries) assertTrue("${e.name} has too little", guide.articles.count { e in it.levels } >= 12)
        // Emergencies are for everyone, and every safety page names its source.
        val urgent = guide.articles.filter { it.urgent }; assertEquals(5, urgent.size); urgent.forEach { assertEquals(Experience.entries.toSet(), it.levels) }
        guide.articles.forEach { a -> assertTrue(a.id, a.parts.isNotEmpty() && a.parts.all { it.points.isNotEmpty() }); a.sources.forEach { assertTrue(it.url.startsWith("https://")) } }
        guide.articles.filter { it.id !in setOf("phone", "navigate") }.forEach { assertTrue("${it.id} has no source", it.sources.isNotEmpty()) }
        // Short first: a few lines you can take in at a glance, and every kind of hiker starts somewhere else.
        guide.articles.forEach { a -> assertTrue(a.id, a.keys.size in 2..4 && a.keys.all { it.length <= 90 }) }
        for (e in Experience.entries) { val l = guide.start.getValue(e); assertTrue(l.size in 4..8); l.forEach { id -> assertTrue("$id for $e", e in guide.article(id)!!.levels && !guide.article(id)!!.urgent) } }
        assertEquals(3, guide.start.values.map { it.first() }.toSet().size)
        // Pages the app links to by name.
        for (id in listOf("first", "choose", "grades", "emergency", "lost", "lightning", "cold", "heat", "avalanche")) assertNotNull(id, guide.article(id))
    }
    @Test fun packingItemsCanBeTickedOneByOne() {
        val ids = guide.packs.flatMap { p -> p.items.map { it.id } }
        assertEquals(ids.size, ids.toSet().size); assertEquals("day", guide.packs.first().id)
        assertEquals("Test it in flight mode at home.", guide.packs.first().items.first().why)
    }

    @Test fun unitsForEveryone() {
        assertEquals("574\u00a0m", Format.distance(574.0)); assertEquals("4.4\u00a0km", Format.distance(4400.0)); assertEquals("-10\u00a0°C", Format.temp(-10.0))
        Format.imperial = true
        assertEquals("328\u00a0ft", Format.distance(100.0)); assertEquals("2.7\u00a0mi", Format.distance(4400.0)); assertEquals("696\u00a0ft", Format.height(212.0))
        assertEquals("14\u00a0°F", Format.temp(-10.0)); assertEquals("37\u00a0mph", Format.speed(60.0))
    }
    @Test fun directionsInWords() {
        val a = GeoPoint(50.0, 5.0)
        assertEquals("north", Format.wind(bearing(a, GeoPoint(50.1, 5.0)))); assertEquals("east", Format.wind(bearing(a, GeoPoint(50.0, 5.1))))
        assertEquals("south-west", Format.wind(bearing(a, GeoPoint(49.9, 4.845)))); assertEquals("north", Format.wind(359.0))
    }
    @Test fun arrivalTimeUsesHeightBothWays() {
        val up = (0..100).map { GeoPoint(50.0 + it * 0.0009, 5.0, it * 6.0) } // about 10 km and 600 m up
        val f = RouteFollower(up); assertEquals(600.0, f.ascentM!!, 1.0); assertEquals(0.0, f.descentM!!, 0.1)
        assertEquals(600.0, RouteFollower(up.reversed()).descentM!!, 1.0)
        assertEquals(Routing.walkMs(up, 4).toDouble(), Routing.walkMs(f.lengthM, f.ascentM!!, f.descentM!!, 4).toDouble(), 60_000.0)
        val half = f.update(up[50])!!; assertEquals(300.0, half.remainingAscentM!!, 8.0); assertEquals(0.0, half.remainingDescentM!!, 0.1)
        assertEquals(Effort.HALF, Effort.of(3 * 3_600_000L)); assertEquals(Effort.LONG, Effort.of(9 * 3_600_000L)); assertEquals(75 * 60_000L, Routing.withBreaks(3_600_000))
    }
}
