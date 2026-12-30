package app.trailkeeper.core

import java.io.DataInputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.BitSet
import kotlin.math.PI
import kotlin.math.ln
import kotlin.math.sin

/**
 * Where a downloaded map really has something to show. Country maps are cut along a rough border inside a rectangle, and the rest of
 * that rectangle is empty. The index of the file tells how much is stored for each square of about 1.5 km, so no map data is read.
 */
class MapCoverage private constructor(private val zoom: Int, private val x0: Int, private val y0: Int, private val w: Int, private val h: Int, private val empty: BitSet) {
    fun has(lat: Double, lon: Double): Boolean {
        val x = column(lon, zoom) - x0; val y = row(lat, zoom) - y0
        return x in 0 until w && y in 0 until h && !empty.get(y * w + x)
    }

    /** The filled part as a few rectangles, to draw only that. */
    val areas: List<Area> by lazy {
        val out = ArrayList<Area>(); var open = emptyMap<Pair<Int, Int>, Int>() // a stretch of columns, and the row it started in
        fun lon(x: Int) = (x0 + x) * 360.0 / (1 shl zoom) - 180
        fun lat(y: Int) = Math.toDegrees(kotlin.math.atan(kotlin.math.sinh(PI * (1 - 2.0 * (y0 + y) / (1 shl zoom)))))
        for (y in 0..h) {
            val now = HashMap<Pair<Int, Int>, Int>()
            if (y < h) { var x = 0; while (x < w) { if (empty.get(y * w + x)) { x++; continue }; val a = x; while (x < w && !empty.get(y * w + x)) x++; (a to x).let { now[it] = open[it] ?: y } } }
            for ((run, from) in open) if (run !in now) out.add(Area(lat(y), lon(run.first), lat(from), lon(run.second)))
            open = now
        }
        out
    }

    companion object {
        /** Empty squares still hold a few bytes. Real land, even wild land with only contour lines, needs much more. */
        private const val EMPTY_BYTES = 700
        private fun column(lon: Double, z: Int) = ((lon + 180) / 360 * (1 shl z)).toInt().coerceIn(0, (1 shl z) - 1)
        private fun row(lat: Double, z: Int): Int { val s = sin(Math.toRadians(lat.coerceIn(-85.0, 85.0))); return ((0.5 - ln((1 + s) / (1 - s)) / (4 * PI)) * (1 shl z)).toInt().coerceIn(0, (1 shl z) - 1) }

        /** Null when the file is not laid out as expected. Then its whole rectangle counts. */
        fun read(file: File): MapCoverage? = runCatching {
            RandomAccessFile(file, "r").use { f ->
                val magic = ByteArray(20); f.readFully(magic); check(String(magic) == "mapsforge binary OSM")
                val head = ByteArray(f.readInt().also { check(it in 50..1_000_000) }); f.readFully(head); val d = DataInputStream(head.inputStream())
                fun number(): Int { var v = 0; var s = 0; while (true) { val b = d.readUnsignedByte(); v = v or ((b and 127) shl s); if (b < 128) return v; s += 7 } }
                fun text() { d.readFully(ByteArray(number())) }
                d.readInt(); d.readLong(); d.readLong(); val box = DoubleArray(4) { d.readInt() / 1e6 }; d.readUnsignedShort(); text()
                val flags = d.readUnsignedByte(); check(flags and 128 == 0)
                if (flags and 64 != 0) d.readLong(); if (flags and 32 != 0) d.readByte(); for (b in listOf(16, 8, 4)) if (flags and b != 0) text()
                repeat(2) { repeat(d.readUnsignedShort()) { text() } }
                // The most detailed part has the finest squares.
                var zoom = 0; var start = 0L; var size = 0L
                repeat(d.readUnsignedByte()) { val z = d.readUnsignedByte(); d.readShort(); val a = d.readLong(); val n = d.readLong(); if (z >= zoom) { zoom = z; start = a; size = n } }
                val x0 = column(box[1], zoom); val y0 = row(box[2], zoom); val w = column(box[3], zoom) - x0 + 1; val h = row(box[0], zoom) - y0 + 1; check(w > 0 && h > 0 && w.toLong() * h < 5_000_000)
                val index = ByteArray(5 * w * h); f.seek(start); f.readFully(index)
                fun at(i: Int): Long { if (i == w * h) return size; var v = (index[5 * i].toLong() and 127); for (k in 1..4) v = (v shl 8) or (index[5 * i + k].toLong() and 255); return v }
                val thin = BitSet(w * h); for (i in 0 until w * h) if (index[5 * i] >= 0 && at(i + 1) - at(i) < EMPTY_BYTES) thin.set(i) // a set first bit means open sea
                MapCoverage(zoom, x0, y0, w, h, outside(thin, w, h))
            }
        }.getOrNull()

        /** Only empty squares connected to the edge are outside the map. A quiet square in the middle is just quiet. */
        internal fun outside(thin: BitSet, w: Int, h: Int): BitSet {
            val out = BitSet(w * h); val todo = IntArray(w * h); var n = 0
            fun visit(x: Int, y: Int) { if (x < 0 || y < 0 || x >= w || y >= h) return; val i = y * w + x; if (thin.get(i) && !out.get(i)) { out.set(i); todo[n++] = i } }
            for (x in 0 until w) { visit(x, 0); visit(x, h - 1) }; for (y in 0 until h) { visit(0, y); visit(w - 1, y) }
            while (n > 0) { val i = todo[--n]; val x = i % w; val y = i / w; visit(x - 1, y); visit(x + 1, y); visit(x, y - 1); visit(x, y + 1) }
            return out
        }
    }
}
