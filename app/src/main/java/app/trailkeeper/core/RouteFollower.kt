package app.trailkeeper.core

import kotlin.math.cos
import kotlin.math.sqrt

data class Progress(
    val offsetM: Double, val alongM: Double, val remainingM: Double,
    val remainingAscentM: Double?, val remainingDescentM: Double?, val nearest: GeoPoint,
)

/** Finds where you are on a route. Copes with loops and with walking back over the same path. */
class RouteFollower(val points: List<GeoPoint>) {
    private val cum = DoubleArray(points.size)
    private val climbLeft: DoubleArray?
    private val dropLeft: DoubleArray?
    // Kept between readings, so following a long route creates no garbage every few seconds.
    private val off = DoubleArray(points.size); private val along = DoubleArray(points.size); private val frac = DoubleArray(points.size)
    private var lastAlong: Double? = null
    val lengthM: Double
    val ascentM: Double?
    val descentM: Double?

    init {
        require(points.size >= 2)
        for (i in 1 until points.size) cum[i] = cum[i - 1] + distanceM(points[i - 1], points[i])
        lengthM = cum.last()
        if (points.all { it.ele != null }) {
            // Climb gained up to each point, using the same noise threshold as ascentM().
            val gained = DoubleArray(points.size); val lost = DoubleArray(points.size); var ref = points[0].ele!!
            for (i in 1 until points.size) {
                val e = points[i].ele!!
                gained[i] = gained[i - 1]; lost[i] = lost[i - 1]
                if (e - ref >= 5) { gained[i] += e - ref; ref = e } else if (ref - e >= 5) { lost[i] += ref - e; ref = e }
            }
            climbLeft = DoubleArray(points.size) { gained.last() - gained[it] }; dropLeft = DoubleArray(points.size) { lost.last() - lost[it] }
        } else { climbLeft = null; dropLeft = null }
        ascentM = climbLeft?.get(0); descentM = dropLeft?.get(0)
    }

    fun update(p: GeoPoint): Progress {
        val n = points.size - 1
        val kx = Math.toRadians(1.0) * EARTH_M * cos(Math.toRadians(p.lat)); val ky = Math.toRadians(1.0) * EARTH_M
        var best = Double.MAX_VALUE
        for (i in 0 until n) {
            val ax = lonDelta(points[i].lon, p.lon) * kx; val ay = (points[i].lat - p.lat) * ky
            val bx = lonDelta(points[i + 1].lon, p.lon) * kx; val by = (points[i + 1].lat - p.lat) * ky
            val dx = bx - ax; val dy = by - ay; val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
            val x = ax + t * dx; val y = ay + t * dy
            off[i] = sqrt(x * x + y * y); frac[i] = t
            along[i] = cum[i] + t * (cum[i + 1] - cum[i])
            if (off[i] < best) best = off[i]
        }
        // Several parts of the route may be about equally close. Prefer the one that continues
        // from the last position, with going forward favoured over going back.
        val last = lastAlong ?: 0.0
        var pick = 0; var pickCost = Double.MAX_VALUE
        for (i in 0 until n) if (off[i] <= best + 25) {
            val jump = along[i] - last
            val cost = off[i] + if (jump >= 0) jump else -3 * jump
            if (cost < pickCost) { pickCost = cost; pick = i }
        }
        if (off[pick] < 100) lastAlong = along[pick]
        val a = points[pick]; val b = points[pick + 1]; val t = frac[pick]
        return Progress(
            off[pick], along[pick], lengthM - along[pick],
            climbLeft?.let { it[pick] + t * (it[pick + 1] - it[pick]) }, dropLeft?.let { it[pick] + t * (it[pick + 1] - it[pick]) },
            GeoPoint(a.lat + t * (b.lat - a.lat), a.lon + t * lonDelta(b.lon, a.lon)),
        )
    }

    private fun lonDelta(a: Double, b: Double): Double {
        val d = a - b
        return if (d > 180) d - 360 else if (d < -180) d + 360 else d
    }
}

/**
 * Needs two bad readings in a row, so a single GPS jump does not raise a false alarm.
 * You can only leave a route you have been on: until then, [reached] is false and you are still on your way to it.
 */
class OffRouteDetector(private val limitM: Double, reached: Boolean = false) {
    enum class Event { NONE, LEFT, BACK }
    var isOff = false; private set
    var reached = reached; private set
    private var bad = 0

    fun update(offsetM: Double, accuracyM: Float): Event {
        if (accuracyM > 60) return Event.NONE
        if (!reached) { reached = offsetM <= limitM + accuracyM.coerceAtMost(30f); return Event.NONE }
        if (!isOff) {
            bad = if (offsetM > limitM + accuracyM.coerceAtMost(30f)) bad + 1 else 0
            if (bad >= 2) { isOff = true; bad = 0; return Event.LEFT }
        } else if (offsetM < limitM * 0.7) { isOff = false; return Event.BACK }
        return Event.NONE
    }
}
