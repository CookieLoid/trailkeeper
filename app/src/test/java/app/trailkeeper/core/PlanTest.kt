package app.trailkeeper.core

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class PlanTest {
    private fun p(lat: Double, lon: Double, ele: Double? = null) = GeoPoint(lat, lon, ele)
    private val asked = ArrayList<Leg>()
    /** A pretend world where every path lies on whole hundredths of a degree. Beyond latitude 60 there are none, and beyond 70 there is no data. */
    private fun snap(g: GeoPoint) = p(Math.round(g.lat * 100) / 100.0, Math.round(g.lon * 100) / 100.0)
    private fun find(l: Leg, level: Level): RouteResult {
        val a = l.points.first(); val b = l.points.last(); val top = maxOf(a.lat, b.lat)
        return if (top > 70) RouteResult.Missing(listOf("E5_N70")) else if (top > 60) RouteResult.NoPath else snap(a).let { s -> snap(b).let { e -> RouteResult.Found(Leg(listOf(s, p((s.lat + e.lat) / 2, (s.lon + e.lon) / 2), e), false, level.sac)) } }
    }
    /** Looks up everything that waits, as the worker does. */
    private fun Plan.done(level: Level = Level.MOUNTAIN): Plan { var x = this; while (true) { val l = x.legs.firstOrNull { it.state == Search.WAITING } ?: return check(x); asked.add(l); x = check(Edits.settle(x, l, find(l, level))) } }
    /** Whatever you do, there is one stretch between each pair of points and the line never jumps. */
    private fun check(x: Plan): Plan {
        assertEquals(maxOf(0, x.stops.size - 1), x.legs.size)
        x.legs.forEachIndexed { i, l -> assertTrue("$i", distanceM(x.stops[i], l.points.first()) < 0.01); assertTrue("$i", distanceM(x.stops[i + 1], l.points.last()) < 0.01) }; return x
    }
    private fun draw(vararg at: GeoPoint, straight: Boolean = false) = check(at.fold(Plan()) { r, g -> Edits.add(r, g, straight) })
    private val abc get() = draw(p(50.001, 5.001), p(50.101, 5.0), p(50.2, 5.0)).done().also { asked.clear() }

    @Test fun `a tap shows at once and goes onto the path later`() {
        val x = draw(p(50.001, 5.001), p(50.101, 5.0)); assertEquals(Search.WAITING, x.legs.single().state); assertEquals(2, x.line.size)
        assertEquals(listOf(p(50.0, 5.0), p(50.1, 5.0)), x.done().stops); assertEquals(Search.FOUND, x.done().legs.single().state)
    }
    @Test fun `an answer that nobody waits for is dropped`() {
        val x = draw(p(50.0, 5.0), p(50.1, 5.0)); val old = x.legs[0]; val moved = Edits.move(x, 1, p(50.3, 5.0)); assertSame(moved, Edits.settle(moved, old, find(old, Level.EASY)))
    }
    @Test fun `bending a stretch leaves the rest alone`() {
        val old = abc; val new = Edits.insert(old, 0, p(50.05, 5.031)).done()
        assertEquals(listOf(p(50.0, 5.0), p(50.05, 5.03), p(50.1, 5.0), p(50.2, 5.0)), new.stops); assertEquals(2, asked.size); assertSame(old.legs[1], new.legs[2])
    }
    @Test fun `moving a point only changes the stretches next to it`() {
        val old = draw(p(50.0, 5.0), p(50.1, 5.0), p(50.2, 5.0), p(50.3, 5.0)).done(); asked.clear()
        val new = Edits.move(old, 1, p(50.11, 5.05)).done(); assertEquals(p(50.11, 5.05), new.stops[1]); assertEquals(2, asked.size); assertSame(old.legs[2], new.legs[2])
        asked.clear(); assertEquals(p(49.9, 5.0), Edits.move(old, 0, p(49.9, 5.0)).done().stops[0]); assertEquals(1, asked.size)
        asked.clear(); Edits.move(old, 3, p(50.4, 5.0)).done(); assertEquals(1, asked.size)
    }
    @Test fun `removing points`() {
        val old = abc; assertEquals(listOf(p(50.0, 5.0), p(50.2, 5.0)), Edits.remove(old, 1).done().stops); assertEquals(1, asked.size)
        assertEquals(old.stops.drop(1), Edits.remove(old, 0).done().stops); assertEquals(old.stops.dropLast(1), Edits.remove(old, 2).done().stops); assertEquals(1, asked.size)
        assertEquals(Plan(), Edits.remove(draw(p(50.0, 5.0)), 0))
    }
    @Test fun `straight lines stay straight and meet the paths beside them`() {
        val old = Edits.add(draw(p(50.0, 5.0), p(50.103, 5.004), straight = true), p(50.2, 5.0)).done(); assertEquals(listOf(true, false), old.legs.map { it.straight }); assertEquals(p(50.1, 5.0), old.stops[1])
        val new = Edits.move(old, 1, p(50.121, 5.013)).done(); assertEquals(listOf(true, false), new.legs.map { it.straight }); assertEquals(p(50.12, 5.01), new.legs[0].points.last())
        assertFalse(Edits.remove(old, 1).legs.single().straight); assertTrue(Edits.insert(draw(p(50.0, 5.0), p(50.1, 5.0), straight = true), 0, p(50.05, 5.0)).legs.all { it.straight })
    }
    @Test fun `where there is no path the line stays and says why`() {
        val x = Edits.add(Edits.add(abc, p(61.0, 5.0)), p(71.0, 5.0)).done(); assertEquals(listOf(Search.FOUND, Search.FOUND, Search.NO_PATH, Search.NO_DATA), x.legs.map { it.state }); assertEquals(p(71.0, 5.0), x.line.last())
        assertEquals(listOf(Search.FOUND, Search.FOUND, Search.NO_PATH, Search.WAITING), Edits.retry(x).legs.map { it.state })
    }
    @Test fun `a new level looks up every path again`() { assertEquals(listOf(1, 1), Edits.relevel(abc).done(Level.EASY).legs.map { it.hardest }) }
    @Test fun `a round walk keeps its start and end together`() {
        val x = Edits.close(abc, false).done(); assertTrue(x.loop); assertEquals(4, x.stops.size); assertTrue(x.legs.last().other); assertEquals(x.stops.first(), x.stops.last())
        for (i in listOf(0, 3)) { val m = Edits.move(x, i, p(49.95, 5.02)).done(); assertEquals(p(49.95, 5.02), m.stops.first()); assertEquals(m.stops.first(), m.stops.last()); assertTrue(m.loop) }
        assertSame(x, Edits.close(x, false)); assertFalse(Edits.remove(x, 3).loop)
    }
    @Test fun `the same way back doubles the walk`() { val x = abc; val b = x.copy(back = true); assertEquals(2 * x.line.size - 1, b.line.size); assertEquals(b.line.first(), b.line.last()); assertEquals(x.stops, b.stops) }
    @Test fun `reverse twice changes nothing`() { val x = abc; assertEquals(x.line.reversed(), Edits.reverse(x).line); assertEquals(x, Edits.reverse(Edits.reverse(x))); check(Edits.reverse(x)) }
    @Test fun `the nearest stretch and its middle`() {
        val x = abc; assertEquals(0, Edits.nearest(x, p(50.04, 5.01))!!.first); val (i, m) = Edits.nearest(x, p(50.15, 5.01))!!; assertEquals(1, i); assertEquals(713.0, m, 5.0); assertEquals(50.05, Edits.middle(x.legs[0]).lat, 1e-6); assertNull(Edits.nearest(Plan(), p(50.0, 5.0)))
    }
    @Test fun `heights fill a straight line so a hill in between shows`() {
        val x = draw(p(50.0, 5.0), p(50.1, 5.0), straight = true); val hill = { g: GeoPoint -> 100 + 400 * Math.sin((g.lat - 50) * 10 * Math.PI) }; val m = Edits.measure(x, x.legs[0], hill); check(m)
        assertTrue(m.legs[0].measured && m.line.size > 100 && m.line.all { it.ele != null }); assertEquals(500.0, m.line.maxOf { it.ele!! }, 2.0); assertEquals(2, Edits.measure(x, x.legs[0]) { null }.line.size)
    }
    @Test fun `a finished line can be changed again`() {
        val line = (0..300).map { p(50.0 + it * 0.0003, 5.0 + Math.sin(it / 20.0) / 100, 200.0 + it) }; val x = check(Edits.of(line)); assertEquals(line, x.line); assertTrue("${x.stops.size}", x.stops.size in 5..14); check(Edits.of(line.take(2)))
    }
    @Test fun `a plan survives being saved`() {
        val x = Edits.close(Edits.add(abc, p(61.0, 5.0)), false).done(); val (y, l) = PlanFile.read(PlanFile.write(x, Level.ALPINE))!!; assertEquals(x, y); assertEquals(Level.ALPINE, l)
        for (bad in listOf("", "{}", "nonsense", PlanFile.write(x, Level.EASY).dropLast(40))) assertNull(PlanFile.read(bad))
    }
    @Test fun `bending and walking back on real trails`() {
        val seg = System.getenv("TREK_SEGMENTS")?.let(::File); assumeTrue(seg != null && File(seg, "E5_N45.rd5").exists())
        val r = Routing(File("src/main/assets/routing/hiking-mountain.brf"), seg!!); fun Plan.real(): Plan { var x = this; while (true) { val l = x.legs.firstOrNull { it.state == Search.WAITING } ?: return check(x); val avoid = if (l.other) Routing.avoid(x.legs.filter { it !== l }.flatMap { it.points }, listOf(l.points.first(), l.points.last())) else emptyList(); x = Edits.settle(x, l, r.route(l.points.first(), l.points.last(), Level.MOUNTAIN, avoid)) } }
        val x = draw(p(46.4945, 7.6735), p(46.549, 7.764)).real(); assertEquals(Search.FOUND, x.legs[0].state)
        val at = x.line[x.line.size / 2]; val via = Edits.insert(x, 0, p(at.lat + 0.0008, at.lon)).real(); assertEquals(3, via.stops.size); assertEquals(0, via.count(Search.NO_PATH)); assertEquals(x.line.size.toDouble(), Edits.remove(via, 1).real().line.size.toDouble(), 5.0)
        // The way back along other paths shares little with the way there.
        val a = draw(p(46.4945, 7.6735), p(46.5060, 7.6860)).real(); val t = System.nanoTime(); val round = Edits.close(a, false).real(); val there = round.legs[0].points; val shared = round.legs[1].points.count { b -> there.any { distanceM(it, b) < 15 } }.toDouble() / round.legs[1].points.size
        println("round walk in ${(System.nanoTime() - t) / 1000000} ms, ${(shared * 100).toInt()}% the same"); assertEquals(Search.FOUND, round.legs[1].state); assertTrue("$shared", shared < 0.7)
        assertEquals(RouteResult.Stopped, r.route(p(46.4945, 7.6735), p(46.549, 7.764), Level.EASY) { false })
    }
}
