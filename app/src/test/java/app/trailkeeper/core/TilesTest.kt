package app.trailkeeper.core

import org.junit.Assert.*
import org.junit.Test

class TilesTest {
    @Test fun `a square knows its place on earth`() {
        val t = Tile(14, 8474, 5557)
        assertTrue(6.200 in t.west..t.east); assertEquals(180.0, Tile(1, 1, 0).east, 1e-9)
        assertEquals(85.0511, Tile(0, 0, 0).north, 1e-3); assertEquals(0.0, Tile(1, 0, 0).south, 1e-9); assertEquals(Tile(13, 4237, 2778), t.parent)
    }
    @Test fun `only squares on screen are asked for, middle first`() {
        val v = Tiles.visible(10, 1000.0, 1000.0, 600, 900, 300.0)
        assertEquals((3..5).flatMap { x -> (3..6).map { Tile(10, x, it) } }.toSet(), v.map { it.first }.toSet()); assertEquals(4, v.first().second); assertTrue(v.all { (t, x) -> t.x == x })
        // Past the date line the squares start again, above and below the world there are none.
        val round = Tiles.visible(1, -200.0, -200.0, 1000, 5000, 300.0)
        assertEquals(setOf(-1 to 1, 0 to 0, 1 to 1, 2 to 0), round.map { (t, x) -> x to t.x }.toSet()); assertEquals(setOf(0, 1), round.map { it.first.y }.toSet())
    }
    @Test fun `never zooms past what the server has`() { assertEquals(13, Tiles.zoomFor(12)); assertEquals(17, Tiles.zoomFor(20)) }
    @org.junit.Test fun `loading squares only borrow from the same kind of map`() {
        org.junit.Assert.assertTrue(Tiles.alike(12, 11)); org.junit.Assert.assertTrue(Tiles.alike(10, 7)); org.junit.Assert.assertFalse(Tiles.alike(11, 10)); org.junit.Assert.assertFalse(Tiles.alike(10, 11))
        val t = Tile(5, 9, 14); org.junit.Assert.assertTrue(t.children.all { it.parent == t }); org.junit.Assert.assertEquals(4, t.children.toSet().size)
    }
}
