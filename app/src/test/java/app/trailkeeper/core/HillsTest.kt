package app.trailkeeper.core

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.util.zip.GZIPInputStream

class HillsTest {
    private fun p(lat: Double, lon: Double) = GeoPoint(lat, lon)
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
    @Test fun `a height between four measured places`() {
        val s = java.nio.ByteBuffer.wrap(small(square { r, c -> 1000 + c / 2 - r / 4 })).asShortBuffer()
        assertEquals(100.0, Hills.height(s, p(50.0, 5.0)), 1.5); assertEquals(1000 + 900 - 450.0, Hills.height(s, p(50.5, 5.5)), 1.5); assertEquals(1000 + 450 - 675.0, Hills.height(s, p(50.25, 5.25)), 1.5)
    }
}
