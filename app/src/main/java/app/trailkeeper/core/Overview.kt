package app.trailkeeper.core

/** The calm world map for when you are zoomed out: borders, main roads, rivers, lakes and towns. Everything is in the app, so it looks the same with and without internet. */
class Overview(data: ByteArray) {
    enum class Kind { BORDER, MAIN, ROAD, RIVER, LAKE }
    /** Points are x and y in turn, as parts of the world's width in the usual web map projection. */
    class Shape(val kind: Kind, val from: Float, val points: FloatArray) {
        val left: Float; val right: Float; val top: Float; val bottom: Float
        init {
            var l = 1f; var r = 0f; var t = 1f; var b = 0f; var i = 0
            while (i < points.size) { val x = points[i]; val y = points[i + 1]; if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > b) b = y; i += 2 }
            left = l; right = r; top = t; bottom = b
        }
        fun touches(x0: Double, y0: Double, x1: Double, y1: Double) = left <= x1 && right >= x0 && top <= y1 && bottom >= y0
    }
    class Place(val name: String, val x: Float, val y: Float, val from: Float, val capital: Boolean)

    private val levels: List<List<Shape>>
    /** Biggest first, so those get their name on a crowded map. */
    val countries: List<Place>; val towns: List<Place>

    init {
        var at = 0
        fun byte() = data[at++].toInt() and 255
        fun number(): Int { var v = 0; var s = 0; while (true) { val b = byte(); v = v or ((b and 127) shl s); if (b < 128) return v; s += 7 } }
        fun signed() = number().let { if (it and 1 == 0) it / 2 else -(it + 1) / 2 }
        fun text(): String { val n = number(); return String(data, at, n, Charsets.UTF_8).also { at += n } }
        val kinds = Kind.entries; val fine = (1 shl 21).toFloat()
        levels = List(byte()) {
            val grid = (1 shl byte()).toFloat()
            List(number()) {
                val k = kinds[byte()]; val z = byte() / 10f; val p = FloatArray(2 * number()); var x = 0; var y = 0
                for (i in p.indices step 2) { x += signed(); y += signed(); p[i] = x / grid; p[i + 1] = y / grid }
                Shape(k, z, p)
            }
        }
        countries = List(number()) { Place(text(), number() / fine, number() / fine, 0f, false) }
        towns = List(number()) { Place(text(), number() / fine, number() / fine, byte() / 10f, byte() == 1) }
        check(at == data.size) { "overview does not end where it should" }
    }

    /** What to draw at map zoom [z], with less detail the further out. */
    fun shapes(z: Int) = levels[if (z <= 4) 0 else if (z <= 6) 1 else 2]

    companion object {
        /** The last zoom level with the overview. Closer in, the hiking maps take over. */
        const val LAST = 9
        /** The source counts zoom for small map squares. Ours are about two and a half times as big. */
        fun shows(from: Float, z: Int) = from <= z + 0.9f
    }
}
