package app.trailkeeper.core

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.cos

/** Where the search for a stretch stands. Until there is a path, the stretch is a straight line, so your route never has a hole. */
enum class Search { WAITING, FOUND, NO_DATA, NO_PATH, TOO_FAR }

/**
 * One stretch of a route. [straight] means you asked for a line instead of a path. [other] asks for other paths than the rest of the route uses, which makes a round walk out of
 * a way back. [measured] is true once its heights were looked up, also when there were none.
 */
data class Leg(val points: List<GeoPoint>, val straight: Boolean, val hardest: Int = 0, val state: Search = Search.FOUND, val other: Boolean = false, val measured: Boolean = false)

/** A route being drawn: the points you chose, and one stretch between each pair. With [back] you return the same way, which needs no extra points. */
data class Plan(val stops: List<GeoPoint> = emptyList(), val legs: List<Leg> = emptyList(), val back: Boolean = false) {
    private val out: List<GeoPoint> by lazy { legs.flatMapIndexed { i, l -> if (i == 0) l.points else l.points.drop(1) } }
    /** The whole walk in the order you walk it. */
    val line: List<GeoPoint> by lazy { if (back) out + out.asReversed().drop(1) else out }
    val loop get() = stops.size > 2 && distanceM(stops.first(), stops.last()) < 30
    val hardest get() = legs.maxOfOrNull { it.hardest } ?: 0
    fun count(s: Search) = legs.count { it.state == s }
}

/** Every change to a route. They are instant and never refuse: paths are looked up afterwards, one stretch at a time, and [settle] puts them in. */
object Edits {
    private fun leg(a: GeoPoint, b: GeoPoint, straight: Boolean, other: Boolean = false) = Leg(listOf(a, b), straight, state = if (straight) Search.FOUND else Search.WAITING, other = other)
    private fun again(l: Leg, a: GeoPoint, b: GeoPoint) = leg(a, b, l.straight, l.other)

    fun add(p: Plan, at: GeoPoint, straight: Boolean = false, other: Boolean = false) = if (p.stops.isEmpty()) Plan(listOf(at)) else p.copy(stops = p.stops + at, legs = p.legs + leg(p.stops.last(), at, straight, other))
    /** Bends stretch [i] so that it passes [at]. */
    fun insert(p: Plan, i: Int, at: GeoPoint): Plan { val l = p.legs[i]; return p.copy(stops = p.stops.take(i + 1) + at + p.stops.drop(i + 1), legs = p.legs.take(i) + again(l, p.stops[i], at) + again(l, at, p.stops[i + 1]) + p.legs.drop(i + 1)) }
    fun move(p: Plan, i: Int, at: GeoPoint): Plan {
        // The start of a round walk is also its end, so both go along.
        val twin = if (!p.loop) -1 else if (i == 0) p.stops.lastIndex else if (i == p.stops.lastIndex) 0 else -1
        val stops = p.stops.mapIndexed { n, s -> if (n == i || n == twin) at else s }
        return p.copy(stops = stops, legs = p.legs.mapIndexed { n, l -> if (n == i || n == i - 1 || (twin >= 0 && (n == twin || n == twin - 1))) again(l, stops[n], stops[n + 1]) else l })
    }
    fun remove(p: Plan, i: Int): Plan {
        val stops = p.stops.filterIndexed { n, _ -> n != i }; if (stops.size < 2) return Plan(stops)
        return p.copy(stops = stops, legs = when (i) { 0 -> p.legs.drop(1); p.stops.lastIndex -> p.legs.dropLast(1)
            else -> p.legs.take(i - 1) + leg(stops[i - 1], stops[i], p.legs[i - 1].straight && p.legs[i].straight, p.legs[i - 1].other || p.legs[i].other) + p.legs.drop(i + 1) })
    }
    fun reverse(p: Plan) = p.copy(stops = p.stops.reversed(), legs = p.legs.reversed().map { it.copy(points = it.points.reversed()) })
    /** Back to where you started, along other paths where there are any. */
    fun close(p: Plan, straight: Boolean) = if (p.stops.size < 2 || p.loop) p else add(p.copy(back = false), p.stops.first(), straight, other = true)
    /** Looks up every path again, for another difficulty. */
    fun relevel(p: Plan) = p.copy(legs = p.legs.mapIndexed { i, l -> if (l.straight) l else again(l, p.stops[i], p.stops[i + 1]) })
    /** Tries again where trail data was missing. */
    fun retry(p: Plan) = p.copy(legs = p.legs.mapIndexed { i, l -> if (l.state == Search.NO_DATA) again(l, p.stops[i], p.stops[i + 1]) else l })

    /** Puts the answer for [leg] in place. If that stretch is gone by now, because you kept drawing, nothing happens. */
    fun settle(p: Plan, leg: Leg, r: RouteResult): Plan {
        val i = p.legs.indexOfFirst { it === leg }; if (i < 0) return p
        val found = (r as? RouteResult.Found)?.leg ?: return p.copy(legs = p.legs.toMutableList().also { it[i] = leg.copy(state = when (r) { is RouteResult.Missing -> Search.NO_DATA; RouteResult.TooFar -> Search.TOO_FAR; else -> Search.NO_PATH }) })
        val stops = p.stops.toMutableList(); val legs = p.legs.toMutableList()
        /** A point rests on a path once a stretch beside it was found. Until then it moves onto the path, where the route really passes. */
        fun fixed(l: Leg?) = l != null && !l.straight && l.state == Search.FOUND
        val loop = p.loop; val last = p.stops.lastIndex
        if (!fixed(legs.getOrNull(if (i == 0 && loop) last - 1 else i - 1))) { stops[i] = found.points.first(); if (i == 0 && loop) stops[last] = stops[0] }
        if (!fixed(legs.getOrNull(if (i == last - 1 && loop) 0 else i + 1))) { stops[i + 1] = found.points.last(); if (i == last - 1 && loop) stops[0] = stops[last] }
        legs[i] = found.copy(other = leg.other)
        for (n in legs.indices) { val l = legs[n]; val a = stops[n]; val b = stops[n + 1]; if (!same(l.points.first(), a) || !same(l.points.last(), b)) legs[n] = if (n == i || fixed(l)) join(a, l, b) else l.copy(points = listOf(a, b), measured = false) }
        return p.copy(stops = stops, legs = legs)
    }
    private fun same(a: GeoPoint, b: GeoPoint) = a.lat == b.lat && a.lon == b.lon
    /** A point that stays beside the path keeps its place, so the line runs to it instead of leaving a gap. */
    private fun join(a: GeoPoint, l: Leg, b: GeoPoint): Leg {
        val start = if (same(l.points.first(), a)) l.points else if (distanceM(l.points.first(), a) < 1) listOf(a) + l.points.drop(1) else listOf(a) + l.points
        return l.copy(points = if (same(start.last(), b)) start else if (distanceM(start.last(), b) < 1) start.dropLast(1) + b else start + b)
    }

    /** Adds heights where the path data has none. A straight line gets extra points, or a hill in the middle would go unseen. */
    fun measure(p: Plan, leg: Leg, height: (GeoPoint) -> Double?): Plan {
        val i = p.legs.indexOfFirst { it === leg }; if (i < 0) return p
        return p.copy(legs = p.legs.toMutableList().also { it[i] = leg.copy(points = heights(leg.points, height), measured = true) })
    }
    fun heights(points: List<GeoPoint>, height: (GeoPoint) -> Double?): List<GeoPoint> {
        if (points.all { it.ele != null } || height(points.first()) == null) return points
        val out = ArrayList<GeoPoint>()
        points.forEachIndexed { i, b ->
            if (i > 0) { val a = points[i - 1]; val n = (distanceM(a, b) / 50).toInt().coerceAtMost(800); for (k in 1..n) { val t = k / (n + 1.0); out.add(Globe.between(a, b, t).let { it.copy(ele = height(it)) }) } }
            out.add(if (b.ele != null) b else b.copy(ele = height(b)))
        }
        return out
    }

    /** Makes a finished line editable again. It gets a point every so often, so dragging one only changes the part around it. */
    fun of(points: List<GeoPoint>): Plan {
        val line = points.map { it.copy(time = null) }; val total = line.zipWithNext { a, b -> distanceM(a, b) }.sum(); val step = maxOf(800.0, total / 12)
        val stops = arrayListOf(line.first()); val legs = ArrayList<Leg>(); var part = arrayListOf(line.first()); var d = 0.0; var left = total
        for (i in 1 until line.size) {
            val m = distanceM(line[i - 1], line[i]); d += m; left -= m; part.add(line[i])
            if (i == line.lastIndex || (d >= step && left > step / 2)) { legs.add(Leg(part, false)); stops.add(line[i]); part = arrayListOf(line[i]); d = 0.0 }
        }
        return Plan(stops, legs)
    }

    /** The stretch that passes closest to [at], and how far away it is in metres. */
    fun nearest(p: Plan, at: GeoPoint): Pair<Int, Double>? = p.legs.indices.map { i -> i to (p.legs[i].points.zipWithNext { a, b -> gap(at, a, b) }.minOrNull() ?: Double.MAX_VALUE) }.minByOrNull { it.second }
    private fun gap(p: GeoPoint, a: GeoPoint, b: GeoPoint): Double {
        val ky = 111_195.0; val kx = ky * cos(Math.toRadians(p.lat)); val ax = (a.lon - p.lon) * kx; val ay = (a.lat - p.lat) * ky; val dx = (b.lon - a.lon) * kx; val dy = (b.lat - a.lat) * ky
        val n = dx * dx + dy * dy; val t = if (n == 0.0) 0.0 else (-(ax * dx + ay * dy) / n).coerceIn(0.0, 1.0); return Math.hypot(ax + t * dx, ay + t * dy)
    }
    /** Halfway a stretch, for the handle that bends it. */
    fun middle(l: Leg): GeoPoint {
        val half = l.points.zipWithNext { a, b -> distanceM(a, b) }.sum() / 2; var d = 0.0
        for (i in 1 until l.points.size) { val a = l.points[i - 1]; val b = l.points[i]; val m = distanceM(a, b); if (d + m >= half && m > 0) { val t = (half - d) / m; return Globe.between(a, b, t) }; d += m }
        return l.points.last()
    }
}

/** Plans as text, for a draft you left and for changing a saved route with its own points. */
object PlanFile {
    fun write(p: Plan, level: Level): String = JSONObject().put("level", level.name).put("back", p.back).put("stops", line(p.stops))
        .put("legs", JSONArray(p.legs.map { l -> JSONObject().put("line", line(l.points)).put("straight", l.straight).put("hardest", l.hardest).put("state", l.state.name).put("other", l.other).put("measured", l.measured) })).toString()
    /** Null when the text is damaged. A route you can still follow must never fail over this. */
    fun read(s: String): Pair<Plan, Level>? = runCatching {
        val o = JSONObject(s); val a = o.getJSONArray("legs")
        val p = Plan(line(o.getJSONArray("stops")), (0 until a.length()).map { i -> a.getJSONObject(i).let { Leg(line(it.getJSONArray("line")), it.getBoolean("straight"), it.getInt("hardest"), Search.valueOf(it.getString("state")), it.optBoolean("other"), it.optBoolean("measured")) } }, o.optBoolean("back"))
        require(p.legs.size == maxOf(0, p.stops.size - 1) && p.legs.all { it.points.size >= 2 }); p to Level.valueOf(o.getString("level"))
    }.getOrNull()
    private fun line(l: List<GeoPoint>) = JSONArray().also { a -> l.forEach { a.put(it.lat).put(it.lon).put(it.ele ?: JSONObject.NULL) } }
    private fun line(a: JSONArray) = (0 until a.length() step 3).map { GeoPoint(a.getDouble(it), a.getDouble(it + 1), if (a.isNull(it + 2)) null else a.getDouble(it + 2)) }
}
