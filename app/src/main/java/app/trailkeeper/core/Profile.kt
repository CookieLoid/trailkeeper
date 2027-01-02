package app.trailkeeper.core

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

/** How steep a piece is, up or down. The limits are for walking with a pack. */
enum class Steep(private val text: String, val from: Int) {
    GENTLE(key("Gentle"), 0), MEDIUM(key("Moderate"), 7), STEEP(key("Steep"), 14), VERY(key("Very steep"), 24);
    val label get() = tr(text)
    companion object { fun of(percent: Int) = entries.last { abs(percent) >= it.from } }
}

/** The heights along a route, at even steps, so a drawing and a finger on it can ask for any place. */
class Profile private constructor(private val points: List<GeoPoint>, private val cum: DoubleArray, private val step: Double, val heights: FloatArray, private val smooth: FloatArray) {
    val lengthM get() = cum.last()
    val low = heights.min().toDouble(); val high = heights.max().toDouble()
    val highAt get() = heights.indices.maxBy { heights[it] } * step

    data class At(val m: Double, val height: Double, val slope: Int, val point: GeoPoint)
    /** One long way up or down. [riseM] is negative for a descent. */
    data class Climb(val fromM: Double, val toM: Double, val riseM: Double) {
        val lengthM get() = toM - fromM; val percent get() = (riseM / lengthM * 100).roundToInt(); val up get() = riseM > 0
    }

    private fun mix(a: FloatArray, m: Double): Double { val x = (m / step).coerceIn(0.0, (a.size - 1).toDouble()); val i = x.toInt().coerceAtMost(a.size - 2); return a[i] + (x - i) * (a[i + 1] - a[i]) }
    fun height(m: Double) = mix(heights, m)
    /** Steepness in percent around this place. Measured over about 100 metres, as the height data is too rough for less. */
    fun slope(m: Double): Int { val a = (m - 50).coerceAtLeast(0.0); val b = (m + 50).coerceAtMost(lengthM); return if (b - a < 1) 0 else ((mix(smooth, b) - mix(smooth, a)) / (b - a) * 100).roundToInt() }
    fun point(m: Double): GeoPoint {
        val i = cum.binarySearch(m.coerceIn(0.0, lengthM)).let { if (it >= 0) it else -it - 1 }.coerceIn(1, points.size - 1); val d = cum[i] - cum[i - 1]; val t = if (d == 0.0) 0.0 else (m.coerceIn(0.0, lengthM) - cum[i - 1]) / d
        val a = points[i - 1]; val b = points[i]; return Globe.between(a, b, t)
    }
    fun at(m: Double) = m.coerceIn(0.0, lengthM).let { At(it, height(it), slope(it), point(it)) }

    /** The long ways up and down, in order. A dip in a climb does not end it, unless it is big for this route. */
    val climbs: List<Climb> by lazy {
        val limit = maxOf(15.0, (high - low) * 0.08); val turns = arrayListOf(0); var hi = 0; var lo = 0; var way = 0
        for (i in heights.indices) {
            if (heights[i] > heights[hi]) hi = i; if (heights[i] < heights[lo]) lo = i
            if (way >= 0 && heights[hi] - heights[i] >= limit) { if (hi > turns.last()) turns.add(hi); way = -1; lo = i; hi = i }
            else if (way <= 0 && heights[i] - heights[lo] >= limit) { if (lo > turns.last()) turns.add(lo); way = 1; hi = i; lo = i }
        }
        turns.add(if (way > 0) hi else if (way < 0) lo else heights.size - 1)
        turns.distinct().zipWithNext { a, b -> Climb(a * step, b * step, (heights[b] - heights[a]).toDouble()) }.filter { abs(it.riseM) >= maxOf(30.0, limit) && it.lengthM > 0 }
    }
    /** The climb you are on, or else the next one. Descents do not count. */
    fun next(m: Double) = climbs.firstOrNull { it.up && it.toM > m + 20 }

    companion object {
        /** Null when too little of the route has a height to draw anything honest. */
        fun of(points: List<GeoPoint>): Profile? {
            if (points.size < 2 || points.count { it.ele != null } < maxOf(2, points.size * 9 / 10)) return null
            val cum = DoubleArray(points.size); for (i in 1 until points.size) cum[i] = cum[i - 1] + distanceM(points[i - 1], points[i]); if (cum.last() < 20) return null
            val n = (cum.last() / 25).toInt().coerceIn(20, 2000); val step = cum.last() / n; val known = points.indices.filter { points[it].ele != null }; var k = 0
            val heights = FloatArray(n + 1) { i ->
                val m = i * step; while (k < known.size - 2 && cum[known[k + 1]] < m) k++
                val a = known[k]; val b = known[k + 1]; val d = cum[b] - cum[a]; val t = if (d == 0.0) 0.0 else ((m - cum[a]) / d).coerceIn(0.0, 1.0); (points[a].ele!! + t * (points[b].ele!! - points[a].ele!!)).toFloat()
            }
            val w = (40 / step).toInt().coerceIn(0, 4); val smooth = FloatArray(n + 1) { i -> var s = 0f; var c = 0; for (j in maxOf(0, i - w)..minOf(n, i + w)) { s += heights[j]; c++ }; s / c }
            return Profile(points, cum, step, heights, smooth)
        }
        /** Round numbers for the lines of a drawing, at most [most] of them. */
        fun ticks(from: Double, to: Double, most: Int): List<Double> {
            val rough = (to - from) / most; if (rough <= 0) return emptyList(); val p = 10.0.pow(floor(log10(rough))); val s = listOf(1.0, 2.0, 5.0, 10.0).first { it * p >= rough } * p
            return generateSequence(Math.ceil(from / s) * s) { it + s }.takeWhile { it <= to + 1e-6 }.toList()
        }
    }
}
