package app.trailkeeper.core

import java.nio.ByteBuffer

/** The landmarks that are worth showing everywhere, the most important first. The order is that of tools/build_marks.py. [from] is the zoom level where it appears. */
enum class MarkKind(val symbol: String, val from: Int, val size: Int = 17) {
    ACCESS("emergency_access_point", 13), PHONE("emergency_phone", 13), WATER("drinking_water", 13), CASTLE("castle", 12, 19), VIEWPOINT("viewpoint", 13), WATERFALL("waterfall", 13), CAVE("cave_entrance", 13),
    SPRING("spring", 14, 13), CHURCH("church", 14), MOSQUE("mosque", 14), SYNAGOGUE("synagogue", 14), WORSHIP("place_of_worship", 14)
}
data class Landmark(val point: GeoPoint, val kind: MarkKind)

/** Almost three million landmarks. The file is not read into memory: [b] is a window on it, and only the squares of one degree that you look at are unpacked. */
class MarkIndex(private val b: ByteBuffer) {
    private val cells = b.getInt(4).also { require(b.getInt(0) == 0x544B4D31) { "not a list of landmarks" } }
    private fun number(i: Int) = b.getShort(8 + 6 * i).toInt() and 0xFFFF
    private class Square(val kinds: Array<IntArray>)
    private val kept = object : LinkedHashMap<Int, Square>(16, 0.75f, true) { override fun removeEldestEntry(e: Map.Entry<Int, Square>) = size > 24 }
    @Synchronized private fun square(id: Int): Square? {
        kept[id]?.let { return it }; var lo = 0; var hi = cells - 1
        while (lo <= hi) { val m = (lo + hi) ushr 1; val n = number(m); if (n < id) lo = m + 1 else if (n > id) hi = m - 1 else {
            var at = b.getInt(8 + 6 * m + 2)
            fun next(): Int { var v = 0; var s = 0; while (true) { val x = b.get(at++).toInt(); v = v or ((x and 127) shl s); if (x >= 0) return v; s += 7 } }
            return Square(Array(MarkKind.entries.size) { var last = 0; IntArray(next()) { last += next(); last } }).also { kept[id] = it } } }
        return null
    }
    private fun half(v: Int): Int { var x = v and 0x55555555; x = (x or (x ushr 1)) and 0x33333333; x = (x or (x ushr 2)) and 0x0F0F0F0F; x = (x or (x ushr 4)) and 0x00FF00FF; return (x or (x ushr 8)) and 0xFFFF }
    private inline fun each(row: Int, col: Int, kinds: Collection<MarkKind>, f: (Double, Double, MarkKind) -> Unit) {
        if (row !in 0..179) return; val c = Math.floorMod(col, 360); val s = square(row * 360 + c) ?: return
        for (k in kinds) for (v in s.kinds[k.ordinal]) f(row - 90 + (half(v ushr 1) + 0.5) / 16384, c - 180 + (half(v) + 0.5) / 16384, k)
    }
    private fun down(v: Double) = Math.floor(v).toInt()
    fun find(south: Double, west: Double, north: Double, east: Double, kinds: Collection<MarkKind>): List<Landmark> {
        val out = ArrayList<Landmark>(); if (kinds.isEmpty() || east - west > 20) return out
        for (r in down(south + 90)..down(north + 90)) for (c in down(west + 180)..down(east + 180)) each(r, c, kinds) { la, lo, k -> if (la in south..north && lo in west..east) out.add(Landmark(GeoPoint(la, lo), k)) }
        return out
    }
    /** Looks in wider and wider squares, and stops when nothing closer can follow. */
    fun closest(p: GeoPoint, k: MarkKind, n: Int): List<Landmark> {
        val row = down(p.lat + 90); val col = down(p.lon + 180); val out = ArrayList<Pair<Double, Landmark>>(); val wide = 111_000 * Math.cos(Math.toRadians(p.lat)).coerceAtLeast(0.05); var r = 0
        while (r <= 8) { for (j in -r..r) for (i in -r..r) if (maxOf(Math.abs(i), Math.abs(j)) == r) each(row + j, col + i, listOf(k)) { la, lo, _ -> val g = GeoPoint(la, lo); out.add(distanceM(p, g) to Landmark(g, k)) }
            // The square you are in may end right beside you, so count from its edge.
            val edge = minOf((p.lon + 180 - col).let { minOf(it, 1 - it) } * wide, (p.lat + 90 - row).let { minOf(it, 1 - it) } * 111_000); if (out.count { it.first <= r * wide + edge } >= n) break; r++ }
        return out.sortedBy { it.first }.take(n).map { it.second }
    }
    companion object {
        /** Leaves out what would cover something more important. Returns the places with their position on the screen. */
        fun fit(all: List<Landmark>, unit: Float, taken: List<Pair<Float, Float>>, at: (GeoPoint) -> Pair<Float, Float>): List<Triple<Landmark, Float, Float>> {
            val gap = 21 * unit; val used = HashMap<Long, ArrayList<FloatArray>>(); val out = ArrayList<Triple<Landmark, Float, Float>>()
            fun cell(x: Int, y: Int) = x.toLong() shl 32 or (y.toLong() and 0xFFFFFFFFL)
            fun on(v: Float) = Math.floor((v / gap).toDouble()).toInt()
            fun put(x: Float, y: Float) = used.getOrPut(cell(on(x), on(y))) { ArrayList() }.add(floatArrayOf(x, y))
            taken.forEach { (x, y) -> put(x, y) }
            for (m in all.sortedBy { it.kind.ordinal }) { val (x, y) = at(m.point); val cx = on(x); val cy = on(y)
                if ((cx - 1..cx + 1).any { i -> (cy - 1..cy + 1).any { j -> used[cell(i, j)]?.any { Math.hypot((it[0] - x).toDouble(), (it[1] - y).toDouble()) < gap } == true } }) continue
                put(x, y); out.add(Triple(m, x, y)) }
            return out
        }
    }
}
