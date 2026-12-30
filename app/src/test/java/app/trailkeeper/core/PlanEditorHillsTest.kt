package app.trailkeeper.core

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.util.zip.GZIPInputStream

class PlanEditorHillsTest {
    private val asked = ArrayList<Pair<GeoPoint, GeoPoint>>()
    private fun p(lat: Double, lon: Double) = GeoPoint(lat, lon)
    /** A pretend world where every path lies on whole hundredths of a degree. Beyond latitude 60 there are none, and beyond 70 there is no data. */
    private fun snap(g: GeoPoint) = p(Math.round(g.lat * 100) / 100.0, Math.round(g.lon * 100) / 100.0)
    private val editor = PlanEditor { a, b, l ->
        asked.add(a to b); val top = maxOf(a.lat, b.lat)
        if (top > 70) RouteResult.Missing(listOf("E5_N70")) else if (top > 60) RouteResult.Failed("no path")
        else snap(a).let { s -> snap(b).let { e -> RouteResult.Found(Leg(listOf(s, p((s.lat + e.lat) / 2, (s.lon + e.lon) / 2), e), false, l.sac)) } }
    }
    private fun Edit.plan() = (this as Edit.Done).plan.also { check(it) }
    /** Whatever you do, there is one stretch between each pair of points and the line never jumps. */
    private fun check(x: Plan) {
        assertEquals(maxOf(0, x.stops.size - 1), x.legs.size)
        x.legs.forEachIndexed { i, l -> assertEquals(x.stops[i], l.points.first()); assertEquals(x.stops[i + 1], l.points.last()) }
    }
    private fun route(vararg at: GeoPoint, straight: Boolean = false) = at.fold(Plan()) { r, g -> editor.add(r, g, Level.MOUNTAIN, straight).plan() }
    private val abc get() = route(p(50.001, 5.001), p(50.101, 5.0), p(50.2, 5.0)).also { asked.clear() }

    @Test fun `points go onto the path`() { assertEquals(listOf(p(50.0, 5.0), p(50.1, 5.0), p(50.2, 5.0)), abc.stops) }
    @Test fun `a point in between splits the nearest stretch and leaves the rest alone`() {
        val old = abc; val new = editor.insert(old, p(50.05, 5.031), Level.MOUNTAIN, false).plan()
        assertEquals(listOf(p(50.0, 5.0), p(50.05, 5.03), p(50.1, 5.0), p(50.2, 5.0)), new.stops); assertEquals(2, asked.size); assertSame(old.legs[1], new.legs[2])
        assertEquals(p(50.15, 5.03), editor.insert(old, p(50.15, 5.03), Level.MOUNTAIN, false).plan().stops[2])
    }
    @Test fun `moving a point only changes the stretches next to it`() {
        val old = route(p(50.0, 5.0), p(50.1, 5.0), p(50.2, 5.0), p(50.3, 5.0)); asked.clear()
        val new = editor.move(old, 1, p(50.11, 5.05), Level.MOUNTAIN).plan(); assertEquals(p(50.11, 5.05), new.stops[1]); assertEquals(2, asked.size); assertSame(old.legs[2], new.legs[2])
        asked.clear(); assertEquals(p(49.9, 5.0), editor.move(old, 0, p(49.9, 5.0), Level.MOUNTAIN).plan().stops[0]); assertEquals(1, asked.size)
        asked.clear(); editor.move(old, 3, p(50.4, 5.0), Level.MOUNTAIN).plan(); assertEquals(1, asked.size)
    }
    @Test fun `removing points`() {
        val old = abc
        assertEquals(listOf(p(50.0, 5.0), p(50.2, 5.0)), editor.remove(old, 1, Level.MOUNTAIN).plan().stops); assertEquals(1, asked.size)
        assertEquals(old.stops.drop(1), editor.remove(old, 0, Level.MOUNTAIN).plan().stops); assertEquals(old.stops.dropLast(1), editor.remove(old, 2, Level.MOUNTAIN).plan().stops); assertEquals(1, asked.size)
        assertEquals(Plan(), editor.remove(route(p(50.0, 5.0)), 0, Level.MOUNTAIN).plan())
    }
    @Test fun `straight lines stay straight and meet the paths beside them`() {
        val old = editor.add(route(p(50.0, 5.0), p(50.103, 5.004), straight = true), p(50.2, 5.0), Level.MOUNTAIN, false).plan(); assertEquals(listOf(true, false), old.legs.map { it.straight })
        val new = editor.move(old, 1, p(50.121, 5.013), Level.MOUNTAIN).plan(); assertEquals(listOf(true, false), new.legs.map { it.straight }); assertEquals(p(50.12, 5.01), new.legs[0].points.last())
        asked.clear(); assertTrue(editor.insert(route(p(50.0, 5.0), p(50.1, 5.0), straight = true), p(50.05, 5.0), Level.MOUNTAIN, false).plan().legs.all { it.straight }); assertTrue(asked.isEmpty())
        assertFalse(editor.remove(old, 1, Level.MOUNTAIN).plan().legs.single().straight)
    }
    @Test fun `a failure reports itself instead of half a plan`() {
        assertEquals(Edit.Failed("no path"), editor.insert(abc, p(61.0, 5.0), Level.MOUNTAIN, false)); assertEquals(Edit.Missing(listOf("E5_N70")), editor.move(abc, 1, p(71.0, 5.0), Level.MOUNTAIN))
    }
    @Test fun `a new level applies to every path`() { assertEquals(listOf(1, 1), editor.relevel(abc, Level.EASY).plan().legs.map { it.hardest }) }
    @Test fun `points in between on real trails`() {
        val seg = System.getenv("TREK_SEGMENTS")?.let(::File); assumeTrue(seg != null && File(seg, "E5_N45.rd5").exists())
        val e = PlanEditor(Routing(File("src/main/assets/routing/hiking-mountain.brf"), seg!!)::route); var x = Plan()
        for (g in listOf(p(46.4945, 7.6735), p(46.549, 7.764))) x = (e.add(x, g, Level.MOUNTAIN, false) as Edit.Done).plan
        val tap = x.legs[0].points.let { it[it.size / 2] }.let { p(it.lat + 0.0008, it.lon) }; val t0 = System.nanoTime()
        val via = (e.insert(x, tap, Level.MOUNTAIN, false) as Edit.Done).plan; assertEquals(3, via.stops.size); assertTrue(distanceM(via.stops[1], tap) < Routing.SNAP_M)
        val t1 = System.nanoTime(); val lake = e.insert(x, p(46.4985, 7.7270), Level.MOUNTAIN, false); val t2 = System.nanoTime()
        println("between ${(t1 - t0) / 1000000} ms, in a lake ${(t2 - t1) / 1000000} ms: ${(lake as? Edit.Failed)?.why ?: "found"}")
        via.legs.zipWithNext { a, b -> assertTrue(distanceM(a.points.last(), b.points.first()) < 30) }
        val back = (e.remove(via, 1, Level.MOUNTAIN) as Edit.Done).plan; assertEquals(x.legs[0].points.size.toDouble(), back.legs[0].points.size.toDouble(), 5.0)
    }

    @Test fun `height squares are named after their south-west corner`() {
        assertEquals("N49E006", Hills.at(p(49.9, 6.2))); assertEquals("S34W071", Hills.at(p(-33.4, -70.6)))
        assertEquals(listOf("N49E005", "N49E006", "N50E005", "N50E006"), Hills.cells(49.44, 5.73, 50.19, 6.54)); assertEquals(listOf("N50E005"), Hills.cells(49.99, 5.0, 51.01, 6.0))
        assertEquals("N49E006", Hills.nearestFirst(Hills.cells(49.44, 5.73, 50.19, 6.54), p(49.6, 6.4)).first()); assertTrue(Hills.url("N49E006").endsWith("/N49/N49E006.hgt.gz"))
    }
    private fun square(h: (Int, Int) -> Int) = ByteArray(2 * Hills.SOURCE * Hills.SOURCE).also { b -> var i = 0; for (r in 0 until Hills.SOURCE) for (c in 0 until Hills.SOURCE) { val v = h(r, c); b[i++] = (v shr 8).toByte(); b[i++] = v.toByte() } }
    private fun small(b: ByteArray) = ByteArrayOutputStream().also { Hills.shrink(ByteArrayInputStream(b), it) }.toByteArray()
    private fun ByteArray.h(r: Int, c: Int) = (this[2 * (r * Hills.SIDE + c)].toInt() shl 8) or (this[2 * (r * Hills.SIDE + c) + 1].toInt() and 255)
    @Test fun `smaller height squares keep the shape of the land`() {
        val s = small(square { r, c -> r - c / 2 - 200 }); assertEquals(Hills.BYTES, s.size.toLong())
        for ((r, c) in listOf(0 to 0, 0 to 1800, 1800 to 0, 1800 to 1800, 900 to 900, 1 to 1, 1799 to 1799, 2 to 1500)) assertEquals("$r $c", (2 * r - c - 200).toDouble(), s.h(r, c).toDouble(), 1.0)
    }
    @Test fun `slopes facing away from the light are darker, and the sea stays plain`() {
        fun one(alpha: Int, east: Int, north: Int, up: Int) = intArrayOf((alpha shl 24) or (128 + east shl 16) or (128 + north shl 8) or 128 + up).also { Hills.shade(it) }[0].let { assertEquals(255, it ushr 24); it and 255 }
        val flat = one(200, 0, 0, 127); assertTrue("$flat", flat >= 254); assertTrue(one(200, -60, 60, 95) == 255) // towards the light
        val away = one(200, 60, -60, 95); assertTrue("$away", away in 150..200); assertTrue(one(200, 60, 60, 95) in away + 1..254); assertEquals(255, one(240, 60, -60, 95))
    }
    @Test fun `half a download is refused`() { val b = square { _, _ -> 5 }; assertThrows(EOFException::class.java) { small(b.copyOf(b.size / 2)) }; assertThrows(IllegalStateException::class.java) { small(b + 1) } }
    @Test fun `neighbouring squares meet without a seam`() {
        val f = { x: Int, y: Int -> (300 * Math.sin(x / 40.0) * Math.cos(y / 55.0)).toInt() }
        val west = small(square { r, c -> f(c, r) }); val east = small(square { r, c -> f(c + 3600, r) }); for (r in 0 until Hills.SIDE) assertEquals(west.h(r, 1800), east.h(r, 0))
    }
    @Test fun `real height data`() {
        val f = System.getenv("TREK_DEM")?.let { File(it, "N45E006.hgt.gz") }; assumeTrue(f != null && f.exists())
        val s = ByteArrayOutputStream().also { o -> GZIPInputStream(f!!.inputStream()).buffered(1 shl 16).use { Hills.shrink(it, o) } }.toByteArray(); var top = 0
        for (r in 0 until Hills.SIDE) for (c in 0 until Hills.SIDE) top = maxOf(top, s.h(r, c)); assertEquals(4797.0, top.toDouble(), 40.0) // Mont Blanc
    }
}
