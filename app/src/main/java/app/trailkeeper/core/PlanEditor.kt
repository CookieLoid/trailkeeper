package app.trailkeeper.core

import kotlin.math.cos

/** A route being drawn: numbered points, and one stretch between each pair. */
data class Plan(val stops: List<GeoPoint> = emptyList(), val legs: List<Leg> = emptyList())

sealed interface Edit {
    data class Done(val plan: Plan) : Edit
    data class Missing(val tiles: List<String>) : Edit
    data class Failed(val why: String) : Edit
}

/** Adds, inserts, moves and removes points. Only the stretches that change are worked out again, and a failure never touches the old plan. */
class PlanEditor(private val find: (GeoPoint, GeoPoint, Level) -> RouteResult) {
    private class Piece(val leg: Leg?, val straight: Boolean)
    private fun kept(l: Leg) = Piece(l, l.straight)

    fun add(plan: Plan, p: GeoPoint, level: Level, straight: Boolean): Edit =
        if (plan.stops.isEmpty()) Edit.Done(Plan(listOf(p)))
        else build(plan.stops + p, plan.legs.map(::kept) + Piece(null, straight), if (plan.legs.isEmpty()) setOf(0, 1) else setOf(plan.stops.size), level)

    /** Puts a point into the stretch it is nearest to. */
    fun insert(plan: Plan, p: GeoPoint, level: Level, straight: Boolean): Edit {
        if (plan.legs.isEmpty()) return add(plan, p, level, straight)
        val at = nearest(plan, p); val line = straight || plan.legs[at].straight
        return build(plan.stops.toMutableList().apply { add(at + 1, p) }, plan.legs.flatMapIndexed { i, l -> if (i == at) listOf(Piece(null, line), Piece(null, line)) else listOf(kept(l)) }, setOf(at + 1), level)
    }

    fun move(plan: Plan, i: Int, p: GeoPoint, level: Level): Edit =
        build(plan.stops.toMutableList().apply { set(i, p) }, plan.legs.mapIndexed { n, l -> if (n == i || n == i - 1) Piece(null, l.straight) else kept(l) }, setOf(i), level)

    fun remove(plan: Plan, i: Int, level: Level): Edit {
        val stops = plan.stops.filterIndexed { n, _ -> n != i }
        if (i == 0) return Edit.Done(Plan(stops, plan.legs.drop(1)))
        if (i == plan.stops.lastIndex) return Edit.Done(Plan(stops, plan.legs.dropLast(1)))
        return build(stops, plan.legs.flatMapIndexed { n, l -> when (n) { i - 1 -> listOf(Piece(null, l.straight && plan.legs[i].straight)); i -> emptyList(); else -> listOf(kept(l)) } }, emptySet(), level)
    }

    /** Works out every stretch again at another difficulty. */
    fun relevel(plan: Plan, level: Level): Edit = build(plan.stops, plan.legs.map { if (it.straight) kept(it) else Piece(null, false) }, emptySet(), level)

    /** [fresh] points are where someone tapped. They move onto the path itself, where the route really passes. */
    private fun build(points: List<GeoPoint>, pieces: List<Piece>, fresh: Set<Int>, level: Level): Edit {
        val stops = points.toMutableList(); val loose = fresh.toMutableSet(); val legs = arrayOfNulls<Leg>(pieces.size)
        for ((i, piece) in pieces.withIndex()) {
            if (piece.leg != null) { legs[i] = piece.leg; continue }
            if (piece.straight) continue
            when (val r = find(stops[i], stops[i + 1], level)) {
                is RouteResult.Found -> { legs[i] = r.leg; if (loose.remove(i)) stops[i] = r.leg.points.first(); if (loose.remove(i + 1)) stops[i + 1] = r.leg.points.last() }
                is RouteResult.Missing -> return Edit.Missing(r.tiles)
                is RouteResult.Failed -> return Edit.Failed(r.why)
            }
        }
        // Straight lines last, so they end exactly where the paths next to them begin.
        for ((i, piece) in pieces.withIndex()) if (legs[i] == null) legs[i] = piece.leg ?: Leg(listOf(stops[i], stops[i + 1]), true, 0)
        return Edit.Done(Plan(stops, legs.mapIndexed { i, l -> join(stops[i], l!!, stops[i + 1]) }))
    }

    /** A point you drew off the path keeps its place, so the line runs to it instead of leaving a gap. */
    private fun join(a: GeoPoint, l: Leg, b: GeoPoint): Leg {
        if (l.points.first() == a && l.points.last() == b) return l
        val start = if (distanceM(l.points.first(), a) < 1) listOf(a) + l.points.drop(1) else listOf(a) + l.points
        return l.copy(points = if (distanceM(start.last(), b) < 1) start.dropLast(1) + b else start + b)
    }

    companion object {
        /** The stretch that passes closest to [p]. */
        fun nearest(plan: Plan, p: GeoPoint): Int = plan.legs.indices.minBy { i -> plan.legs[i].points.zipWithNext { a, b -> gap(p, a, b) }.minOrNull() ?: Double.MAX_VALUE }
        /** Squared distance to a short line, on a locally flat earth. Only good for comparing. */
        private fun gap(p: GeoPoint, a: GeoPoint, b: GeoPoint): Double {
            val k = cos(Math.toRadians(p.lat)); val ax = (a.lon - p.lon) * k; val ay = a.lat - p.lat; val dx = (b.lon - a.lon) * k; val dy = b.lat - a.lat
            val n = dx * dx + dy * dy; val t = if (n == 0.0) 0.0 else (-(ax * dx + ay * dy) / n).coerceIn(0.0, 1.0); val x = ax + t * dx; val y = ay + t * dy
            return x * x + y * y
        }
    }
}
