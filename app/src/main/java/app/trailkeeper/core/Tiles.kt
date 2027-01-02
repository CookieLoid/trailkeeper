package app.trailkeeper.core

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.floor
import kotlin.math.sinh

/** One square of the online map. */
data class Tile(val z: Int, val x: Int, val y: Int) {
    val parent get() = Tile(z - 1, x shr 1, y shr 1)
    val children get() = listOf(Tile(z + 1, 2 * x, 2 * y), Tile(z + 1, 2 * x + 1, 2 * y), Tile(z + 1, 2 * x, 2 * y + 1), Tile(z + 1, 2 * x + 1, 2 * y + 1))
    val area get() = Area(south, west, north, east)
    val west get() = x * 360.0 / (1 shl z) - 180
    val east get() = (x + 1) * 360.0 / (1 shl z) - 180
    val north get() = lat(y)
    val south get() = lat(y + 1)
    private fun lat(row: Int) = Math.toDegrees(atan(sinh(PI * (1 - 2.0 * row / (1 shl z)))))
}

object Tiles {
    const val MAX_ZOOM = 17
    /** The closest map zoom at which online pictures still look sharp. */
    const val SHARPEST = MAX_ZOOM - 1
    /** Up to here OpenTopoMap draws a green and brown overview, and deeper a white hiking map. */
    private const val OVERVIEW = 10
    /** True when a square of zoom [b] may stand in for one of zoom [a] that is still loading. */
    fun alike(a: Int, b: Int) = (a <= OVERVIEW) == (b <= OVERVIEW)
    /** Squares are 256 pixels, so a sharp phone screen needs those of one zoom level deeper. */
    fun zoomFor(mapZoom: Int) = (mapZoom + 1).coerceAtMost(MAX_ZOOM)

    /** Squares on screen with the column to draw them in, nearest the middle first. Past the date line the columns go on, and the squares start again. [left] and [top] are map pixels, [size] is one square on screen. */
    fun visible(z: Int, left: Double, top: Double, width: Int, height: Int, size: Double): List<Pair<Tile, Int>> {
        val last = (1 shl z) - 1
        val xs = floor(left / size).toInt()..floor((left + width - 1) / size).toInt()
        val ys = floor(top / size).toInt().coerceAtLeast(0)..floor((top + height - 1) / size).toInt().coerceAtMost(last)
        val cx = (left + width / 2.0) / size - 0.5; val cy = (top + height / 2.0) / size - 0.5
        return xs.flatMap { x -> ys.map { y -> Tile(z, x and last, y) to x } }.sortedBy { (t, x) -> (x - cx) * (x - cx) + (t.y - cy) * (t.y - cy) }
    }
}
