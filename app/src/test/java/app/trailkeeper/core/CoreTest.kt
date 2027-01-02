package app.trailkeeper.core

import org.junit.Assert.*
import org.junit.Test
import org.kxml2.io.KXmlParser
import java.io.File
import java.io.StringWriter

class CoreTest {
    private fun gpx(s: String) = GpxIo.read(s.byteInputStream(), KXmlParser().apply { setFeature(org.xmlpull.v1.XmlPullParser.FEATURE_PROCESS_NAMESPACES, true) })
    /** A point [north] and [east] metres from a spot in the Ardennes. */
    private fun at(north: Double, east: Double = 0.0, ele: Double? = null) =
        GeoPoint(50.2 + north / 111195.0, 5.6 + east / (111195.0 * Math.cos(Math.toRadians(50.2))), ele)

    @Test fun `distance is right`() =
        assertEquals(111195.0, distanceM(GeoPoint(50.0, 5.0), GeoPoint(51.0, 5.0)), 5.0)

    @Test fun `coordinates never show sixty seconds`() {
        assertEquals("51° 00' 00.0\" N", Format.dmsLat(50.999999))
        assertEquals("5° 30' 00.0\" W", Format.dmsLon(-5.5))
    }

    @Test fun `gpx survives writing and reading`() {
        val w = StringWriter()
        GpxIo.write(w, "Hautes <Fagnes> & co", listOf(GeoPoint(50.5, 6.0, 600.0, 1_700_000_000_000), GeoPoint(50.6, 6.1)))
        val g = gpx(w.toString())
        assertEquals("Hautes <Fagnes> & co", g.name); assertEquals(2, g.points.size)
        assertEquals(1_700_000_000_000, g.points[0].time); assertNull(g.points[1].ele)
    }
    @Test fun `gpx route points and waypoints`() {
        val g = gpx("""<gpx><metadata><name>M</name></metadata><wpt lat="1" lon="2"><name>Hut</name></wpt><rte><rtept lat="1" lon="2"/><rtept lat="1" lon="3"/></rte></gpx>""")
        assertEquals("M", g.name); assertEquals("Hut", g.waypoints[0].name); assertEquals(2, g.points.size)
    }
    @Test fun `bad files give a clear error`() {
        for (s in listOf("", "hello", "<gpx></gpx>", "<gpx><trk><trkseg><trkpt lat=\"1\""))
            assertThrows(GpxException::class.java) { gpx(s) }
    }

    @Test fun `progress along a simple route`() {
        val f = RouteFollower(listOf(at(0.0, ele = 100.0), at(1000.0, ele = 200.0), at(2000.0, ele = 150.0)))
        val p = f.update(at(500.0, 30.0))
        assertEquals(30.0, p.offsetM, 1.0); assertEquals(1500.0, p.remainingM, 3.0); assertEquals(50.0, p.remainingAscentM!!, 1.0)
    }
    @Test fun `out and back keeps counting down`() {
        val f = RouteFollower((0..20).map { at(it * 100.0) } + (19 downTo 0).map { at(it * 100.0) })
        var last = Double.MAX_VALUE
        for (n in (0..2000 step 20) + (1980 downTo 0 step 20)) {
            val r = f.update(at(n.toDouble(), 4.0)).remainingM
            assertTrue("remaining rose at $n: $last -> $r", r <= last + 1); last = r
        }
        assertEquals(0.0, last, 5.0)
    }
    @Test fun `loop starts at the beginning, not the end`() {
        val f = RouteFollower(listOf(at(0.0), at(1000.0), at(1000.0, 1000.0), at(0.0, 1000.0), at(0.0)))
        assertEquals(4000.0, f.update(at(2.0, 2.0)).remainingM, 30.0)
    }
    @Test fun `one gps jump does not raise the alarm`() {
        val d = OffRouteDetector(50.0)
        assertEquals(OffRouteDetector.Event.NONE, d.update(200.0, 10f))
        assertEquals(OffRouteDetector.Event.NONE, d.update(5.0, 10f))
        assertEquals(OffRouteDetector.Event.NONE, d.update(200.0, 10f))
        assertEquals(OffRouteDetector.Event.LEFT, d.update(200.0, 10f))
        assertEquals(OffRouteDetector.Event.BACK, d.update(10.0, 10f))
    }

    @Test fun `you cannot leave a route you have not reached yet`() {
        val d = OffRouteDetector(50.0); repeat(5) { assertEquals(OffRouteDetector.Event.NONE, d.update(900.0, 10f)) }; assertFalse(d.reached); d.update(20.0, 10f); assertTrue(d.reached); d.update(200.0, 10f); assertEquals(OffRouteDetector.Event.LEFT, d.update(200.0, 10f))
        val again = OffRouteDetector(50.0, true); again.update(900.0, 10f); assertEquals(OffRouteDetector.Event.LEFT, again.update(900.0, 10f))
    }

    @Test fun `track survives a write cut off halfway`() {
        val f = File.createTempFile("track", ".csv")
        TrackJournal(f).use { it.append(at(0.0).copy(time = 1), 5f, 1); it.append(at(10.0).copy(time = 2), 5f, 2) }
        f.writeBytes(f.readBytes().let { it.copyOf(it.size - 9) })
        assertEquals(1, TrackJournal.read(f).size)
        TrackJournal(f).use { it.append(at(20.0).copy(time = 3), 5f, 3) }
        assertEquals(listOf(1L, 3L), TrackJournal.read(f).map { it.first.time }); f.delete()
    }
    @Test fun `standing still adds no distance`() {
        val s = TrackStats(); val r = java.util.Random(1)
        repeat(500) { s.add(at(r.nextGaussian() * 1.2, r.nextGaussian() * 1.2, 100 + r.nextGaussian()), 12f) }
        assertTrue("was ${s.distanceM}", s.distanceM < 20); assertEquals(0.0, s.ascentM, 0.1)
    }
    @Test fun `walking adds the right distance`() {
        val s = TrackStats(); for (i in 0..1000 step 4) s.add(at(i.toDouble(), ele = i / 10.0), 8f)
        assertEquals(1000.0, s.distanceM, 10.0); assertEquals(100.0, s.ascentM, 11.0)
    }

    // --- screen awareness ---
    private fun ScreenAttention.hold(from: Long, to: Long, x: Float, y: Float, z: Float, shake: Float) {
        var s = 1; for (t in from..to step 60) { accelerometer(x, y + shake * s, z, t); s = -s }
    }
    @Test fun `stays on while held and read`() {
        val a = ScreenAttention(true); a.touch(0); a.hold(0, 40_000, 0f, 6f, 7.5f, 0.3f); a.tick(40_000); assertTrue(a.looking)
    }
    @Test fun `pocket dims within seconds and taking it out wakes`() {
        val a = ScreenAttention(true); a.touch(0); a.hold(0, 1000, 0f, 6f, 7.5f, 0.3f)
        a.proximity(true, 1000)
        a.hold(1000, 5000, 0f, -9f, 1f, 1f); assertFalse(a.looking); a.proximity(false, 5000); a.hold(5000, 8000, 0f, 6f, 7.5f, 0.5f); assertTrue(a.looking)
    }
    @Test fun `face down dims`() {
        val a = ScreenAttention(true); a.touch(0); a.hold(0, 5000, 0f, 0f, -9.8f, 0.01f)
        assertFalse(a.looking); assertEquals(ScreenAttention.Reason.FACE_DOWN, a.reason)
    }
    @Test fun `put on a table dims and stays dim until picked up`() {
        val a = ScreenAttention(true); a.touch(0); a.hold(0, 25_000, 0f, 0f, 9.8f, 0.01f); assertTrue(a.looking); a.hold(25_000, 32_000, 0f, 0f, 9.8f, 0.01f); assertFalse(a.looking)
        a.hold(32_000, 60_000, 0f, 0f, 9.8f, 0.01f); assertFalse(a.looking)
        a.hold(60_000, 62_000, 0f, 6f, 7.5f, 0.8f); assertTrue(a.looking)
    }
    @Test fun `idle dims and does not flicker back`() {
        val a = ScreenAttention(true); a.touch(0); a.hold(0, 61_000, 0f, 6f, 7.5f, 0.3f); a.tick(61_000); assertTrue(a.looking)
        a.hold(61_000, 181_000, 0f, 6f, 7.5f, 0.3f); a.tick(181_000); assertFalse(a.looking)
        a.hold(181_000, 190_000, 0f, 6f, 7.5f, 0.3f); assertFalse(a.looking); a.touch(190_000); assertTrue(a.looking)
    }
    @Test fun `a steady hand does not count as putting it down`() {
        val a = ScreenAttention(true); a.touch(0); a.hold(0, 55_000, 0f, 6f, 7.5f, 0.01f); a.tick(55_000); assertTrue(a.looking)
    }
    @Test fun `a hand over the sensor does not dim while you use it`() {
        val a = ScreenAttention(true); a.touch(0); a.hold(0, 1000, 0f, 6f, 7.5f, 0.3f); a.proximity(true, 1000)
        for (t in 2000L..30_000L step 2000) { a.touch(t); a.hold(t, t + 1900, 0f, 6f, 7.5f, 0.3f); a.tick(t + 1900); assertTrue(a.looking) }
        a.proximity(false, 32_000); a.proximity(true, 40_000); a.hold(40_000, 45_000, 0f, 6f, 7.5f, 0.3f); assertTrue(a.looking)
    }
    @Test fun `upright in a pocket dims`() {
        val a = ScreenAttention(true); a.touch(0); a.hold(0, 4000, 0f, 6f, 7.5f, 0.3f); a.proximity(true, 4000); a.hold(4000, 7500, 0f, 9.7f, 0.5f, 1f); assertFalse(a.looking)
        assertEquals(ScreenAttention.Reason.COVERED, a.reason)
    }
    @Test fun `reading while lying on your back stays on`() {
        val a = ScreenAttention(true); a.touch(0); a.hold(0, 40_000, 0f, 3f, -9f, 0.3f); a.tick(40_000); assertTrue(a.looking)
    }
    @Test fun `switched off it ignores every sensor`() {
        val a = ScreenAttention(false); a.touch(0); a.proximity(true, 1); a.hold(0, 90_000, 0f, 0f, -9.8f, 0f); a.tick(90_000)
        assertTrue(a.looking)
    }

    @Test fun `map list is read from the server page`() {
        val e = MapCatalog.parse("europe", """<tr><td valign="top"><img src="/icons/compressed.gif" alt="[   ]"></td><td><a href="Alps-West.zip">Alps-West.zip</a></td><td align="right">2026-12-02 04:56  </td><td align="right">1.4G</td><td>&nbsp;</td></tr>""").single()
        assertEquals("Alps West", e.title); assertEquals("2026-12-02", e.date); assertTrue(e.bytes > 1_400_000_000)
    }
}
