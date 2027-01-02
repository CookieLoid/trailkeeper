package app.trailkeeper.core

import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import kotlin.math.floor

/** Height data for the relief on the map. It comes in squares of one by one degree. */
object Hills {
    const val SOURCE = 3601
    /** Half the detail is still about 60 metres. It looks the same on a phone, and takes a quarter of the space and work. */
    const val SIDE = 1801
    const val BYTES = 2L * SIDE * SIDE

    fun name(lat: Int, lon: Int) = String.format(Locale.ROOT, "%s%02d%s%03d", if (lat < 0) "S" else "N", Math.abs(lat), if (lon < 0) "W" else "E", Math.abs(lon))
    fun url(name: String) = "https://s3.amazonaws.com/elevation-tiles-prod/skadi/${name.take(3)}/$name.hgt.gz"
    fun at(p: GeoPoint) = name(floor(p.lat).toInt(), floor(p.lon).toInt())
    fun corner(name: String) = GeoPoint(name.substring(1, 3).toInt() * (if (name[0] == 'S') -1.0 else 1.0), name.substring(4, 7).toInt() * (if (name[3] == 'W') -1.0 else 1.0))

    /** The height at [p], from the square it lies in. Between the four nearest points it slopes evenly. */
    fun height(square: java.nio.ShortBuffer, p: GeoPoint): Double {
        val x = (p.lon - floor(p.lon)) * (SIDE - 1); val y = (1 - (p.lat - floor(p.lat))) * (SIDE - 1); val i = x.toInt().coerceAtMost(SIDE - 2); val j = y.toInt().coerceAtMost(SIDE - 2); val u = x - i; val v = y - j
        fun h(r: Int, c: Int) = square.get(r * SIDE + c).toDouble()
        return (1 - v) * ((1 - u) * h(j, i) + u * h(j, i + 1)) + v * ((1 - u) * h(j + 1, i) + u * h(j + 1, i + 1))
    }

    /** Every square a map touches. A sliver along the edge does not count. */
    fun cells(south: Double, west: Double, north: Double, east: Double): List<String> {
        val e = 0.02
        return (floor(south + e).toInt()..floor(north - e).toInt()).flatMap { la -> (floor(west + e).toInt()..floor(east - e).toInt()).map { name(la, it) } }
    }
    /** Nearest first, so the place you look at gets its relief before the far corners. */
    fun nearestFirst(cells: Collection<String>, p: GeoPoint) = cells.sortedBy { c -> corner(c).let { distanceM(p, GeoPoint(it.lat + 0.5, it.lon + 0.5)) } }

    /**
     * Turns slope directions into soft shading, in place. Red points east, green north and blue up. The light comes from the north-west.
     * Seen from further away slopes average out, so zoom [z] makes up for that and every level looks equally strong.
     * Transparency holds the height, and everything from 239 up is sea level or lower. The sea floor should not show.
     */
    fun shade(p: IntArray, z: Int = 9) {
        val strength = when { z <= 7 -> 360; z == 8 -> 275; else -> 210 }
        for (i in p.indices) {
            val c = p[i]; val v = if (c ushr 24 >= 239) 255 else {
                val light = (-0.5f * ((c shr 16 and 255) - 128) + 0.5f * ((c shr 8 and 255) - 128) + 0.7071f * ((c and 255) - 128)) / 127f
                (255 - (0.7f - light) * strength).toInt().coerceIn(150, 255)
            }
            p[i] = (255 shl 24) or (v shl 16) or (v shl 8) or v
        }
    }

    /**
     * Reads a full square and writes the smaller one, softened a little so noise does not show as grain.
     * Edges only use their own row or column, so neighbouring squares still meet without a seam.
     */
    fun shrink(input: InputStream, out: OutputStream) {
        val raw = ByteArray(SOURCE * 2); val keep = Array(3) { IntArray(SIDE) }; val line = ByteArray(SIDE * 2)
        fun read(row: Int) {
            var n = 0; while (n < raw.size) { val r = input.read(raw, n, raw.size - n); if (r < 0) throw EOFException("height data ended early"); n += r }
            val to = keep[row % 3]
            fun h(i: Int) = ((raw[2 * i].toInt() shl 8) or (raw[2 * i + 1].toInt() and 255)).let { if (it == -32768) 0 else it }
            for (j in 0 until SIDE) { val c = 2 * j; to[j] = if (j == 0 || j == SIDE - 1) 4 * h(c) else h(c - 1) + 2 * h(c) + h(c + 1) }
        }
        fun write(mid: Int, edge: Boolean) {
            val m = keep[mid % 3]; val a = keep[(mid + 2) % 3]; val b = keep[(mid + 1) % 3]
            for (j in 0 until SIDE) { val v = Math.floorDiv((if (edge) 4 * m[j] else a[j] + 2 * m[j] + b[j]) + 8, 16); line[2 * j] = (v shr 8).toByte(); line[2 * j + 1] = v.toByte() }
            out.write(line)
        }
        for (row in 0 until SOURCE) {
            read(row)
            if (row == 0 || row == SOURCE - 1) write(row, true) else if (row % 2 == 1 && row > 1) write(row - 1, false)
        }
        // Reading to the very end also checks the checksum of the download.
        if (input.read() >= 0) error("height data too long")
    }
}
