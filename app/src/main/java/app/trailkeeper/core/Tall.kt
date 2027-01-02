package app.trailkeeper.core

import java.nio.ByteBuffer

/** Things you see from far away. [symbol] is the id in symbols.json, [size] its height on the map. The order is that of tools/build_tall.py. */
enum class TallKind(val symbol: String, val size: Int) { MAST("mast", 24), TOWER("tower", 21), LOOKOUT("tower_observation", 19), WATER("water_tower", 19), LIGHT("lighthouse", 20), COOLING("cooling_tower", 19), CHIMNEY("chimney", 21) }

/** [height] is in metres, or 0 when nobody has measured it. */
data class Tall(val point: GeoPoint, val kind: TallKind, val height: Int) {
    /** The zoom level where it appears. The higher it is, the further away you can see it. */
    val from get() = from(height)
    val facts get() = listOf(if (height > 0) tr("Height: {0}", Format.height(height.toDouble())) else tr("Height not known"))
    /** A place on a picture or screen, and whether there is room for its height below it. */
    class Mark(val it: Tall, val x: Float, val y: Float, val label: Boolean)
    companion object {
        const val FIRST = 11
        fun from(height: Int) = when { height >= 150 -> FIRST; height >= 80 -> 12; height >= 40 -> 13; height > 0 -> 14; else -> 15 }
        /** Chooses what fits, the tallest first. Two symbols may touch a little, but never hide each other. [unit] is the size of one point. */
        fun fit(all: List<Tall>, unit: Float, at: (GeoPoint) -> Pair<Float, Float>): List<Mark> {
            // A coarse grid keeps this quick in a city full of chimneys.
            val cell = 60 * unit; val used = HashMap<Long, ArrayList<FloatArray>>(); val out = ArrayList<Mark>()
            fun cells(b: FloatArray) = (Math.floor((b[0] / cell).toDouble()).toInt()..Math.floor((b[2] / cell).toDouble()).toInt()).flatMap { x -> (Math.floor((b[1] / cell).toDouble()).toInt()..Math.floor((b[3] / cell).toDouble()).toInt()).map { y -> x.toLong() shl 32 or (y.toLong() and 0xffffffffL) } }
            fun free(b: FloatArray) = cells(b).none { c -> used[c]?.any { u -> u[0] < b[2] && b[0] < u[2] && u[1] < b[3] && b[1] < u[3] } == true }
            fun take(b: FloatArray) = cells(b).forEach { used.getOrPut(it) { ArrayList() }.add(b) }
            for (t in all.sortedByDescending { it.height }) {
                val (x, y) = at(t.point); val w = 6 * unit; val h = t.kind.size * unit / 2; val body = floatArrayOf(x - w, y - h * 0.8f, x + w, y + h * 0.8f); if (!free(body)) continue
                val text = floatArrayOf(x - 17 * unit, y + h * 0.8f, x + 17 * unit, y + h + 11 * unit); val label = t.height > 0 && free(text); take(body); if (label) take(text); out.add(Mark(t, x, y, label))
            }
            return out
        }
    }
}

/** Masts, towers and chimneys of the whole world, sorted by longitude and read straight from bytes to save memory. */
class TallIndex(bytes: ByteArray) {
    private val b = ByteBuffer.wrap(bytes)
    val size: Int; private val lat: Int; private val high: Int; private val kind: Int
    init { require(b.getInt(0) == 0x544B5431) { "not a list of towers" }; size = b.getInt(4); lat = LON + 4 * size; high = lat + 4 * size; kind = high + 2 * size }
    private fun lon(i: Int) = b.getInt(LON + 4 * i) / 1e5
    private fun firstFrom(v: Double): Int { var lo = 0; var hi = size; while (lo < hi) { val m = (lo + hi) ushr 1; if (lon(m) < v) lo = m + 1 else hi = m }; return lo }
    fun closest(p: GeoPoint, k: TallKind, n: Int): List<Tall> = Kinds.closest(p, n, size, { b.getInt(lat + 4 * it) / 1e5 }, { lon(it) }) { b.get(kind + it).toInt() == k.ordinal }.map { Tall(GeoPoint(b.getInt(lat + 4 * it) / 1e5, lon(it)), k, b.getShort(high + 2 * it).toInt()) }
    /** Everything in this box that shows at [zoom]. */
    fun find(south: Double, west: Double, north: Double, east: Double, zoom: Int): List<Tall> {
        val out = ArrayList<Tall>(); if (zoom < Tall.FIRST) return out; val s = (south * 1e5).toInt(); val n = (north * 1e5).toInt(); var i = firstFrom(west)
        while (i < size && lon(i) <= east) { val la = b.getInt(lat + 4 * i)
            if (la in s..n) { val h = b.getShort(high + 2 * i).toInt(); if (zoom >= Tall.from(h)) out.add(Tall(GeoPoint(la / 1e5, lon(i)), TallKind.entries[b.get(kind + i).toInt()], h)) }; i++ }
        return out
    }
    private companion object { const val LON = 8 }
}
