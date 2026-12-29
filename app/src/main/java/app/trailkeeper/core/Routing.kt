package app.trailkeeper.core

import btools.router.OsmNodeNamed
import btools.router.RoutingContext
import btools.router.RoutingEngine
import java.io.File
import kotlin.math.floor
import kotlin.math.roundToInt

/** Swiss hiking scale. Each level also allows the easier ones. */
enum class Level(val label: String, val sac: Int, val detail: String) {
    EASY("Easy T1", 1, "Clear, mostly gentle paths. The best place to start."),
    MOUNTAIN("Mountain T2", 2, "Mountain paths that can be steep. Walking boots and some fitness needed."),
    DEMANDING("Hard T3", 3, "Exposed and sometimes hard to see. You may need your hands and must not fear heights."),
    ALPINE("Alpine T4", 4, "Often no path, with simple climbing and drops. Only with alpine experience, good weather and the right gear."),
}

/** How big a day is, so a number of hours means something to everyone. */
enum class Effort(val label: String) {
    SHORT("Short walk"), HALF("Half a day"), FULL("Full day"), LONG("Very long day. Most people split this.");
    companion object {
        fun of(walkMs: Long) = when { walkMs < 2.5 * 3_600_000 -> SHORT; walkMs < 4.5 * 3_600_000 -> HALF; walkMs < 7.5 * 3_600_000 -> FULL; else -> LONG }
    }
}

data class Leg(val points: List<GeoPoint>, val straight: Boolean, val hardest: Int)

sealed interface RouteResult {
    data class Found(val leg: Leg) : RouteResult
    data class Missing(val tiles: List<String>) : RouteResult
    data class Failed(val why: String) : RouteResult
}

/** Finds a walking route between two points with BRouter, on the phone and without internet. */
class Routing(private val profile: File, private val segments: File) {
    fun route(a: GeoPoint, b: GeoPoint, level: Level): RouteResult {
        val missing = tiles(a, b).filter { !File(segments, "$it.rd5").exists() }
        if (missing.isNotEmpty()) return RouteResult.Missing(missing)
        if (distanceM(a, b) > 40_000) return RouteResult.Failed("That is too far for one step. Add a point in between.")
        val rc = RoutingContext().apply {
            localFunction = profile.absolutePath; memoryclass = 128
            keyValues = hashMapOf("SAC_scale_limit" to "${level.sac}", "SAC_scale_preferred" to "1")
        }
        val e = RoutingEngine(null, null, segments, arrayListOf(node(a, "from"), node(b, "to")), rc).apply { quite = true }
        try { e.doRun(20_000) } catch (t: Throwable) { return RouteResult.Failed(NONE) }
        val t = e.foundTrack
        if (e.errorMessage != null || t == null || t.nodes.size < 2) return RouteResult.Failed(NONE)
        val pts = t.nodes.map { n ->
            GeoPoint(n.iLat / 1e6 - 90, n.iLon / 1e6 - 180, if (n.sElev == Short.MIN_VALUE) null else n.elev)
        }
        // The engine moves points to the nearest path. A big move means you tapped where there is none.
        if (distanceM(pts.first(), a) > SNAP_M || distanceM(pts.last(), b) > SNAP_M) return RouteResult.Failed(NONE)
        return RouteResult.Found(Leg(pts, false, t.aggregateMessages().orEmpty().maxOfOrNull(::grade) ?: 0))
    }

    private fun node(p: GeoPoint, n: String) = OsmNodeNamed().apply {
        name = n; ilat = ((p.lat + 90) * 1e6).roundToInt(); ilon = ((p.lon + 180) * 1e6).roundToInt()
    }

    companion object {
        const val SNAP_M = 300.0
        private const val NONE = "No path found near there. Tap closer to a trail, or switch to straight lines."
        private val sac = Regex("""\bsac_scale=(\S+)""")
        private val grades = listOf("hiking", "mountain_hiking", "demanding_mountain_hiking", "alpine_hiking", "demanding_alpine_hiking", "difficult_alpine_hiking")
        /** Checks each stretch itself: the engine may use a harder path when there is no other way. */
        fun grade(tags: String): Int {
            if ("highway=via_ferrata" in tags) return 7
            val v = sac.find(tags)?.groupValues?.get(1) ?: return 0
            return grades.indexOf(v) + 1
        }
        private fun corner(v: Double) = floor(v / 5).toInt() * 5
        private fun name(lat: Int, lon: Int) = (if (lon < 0) "W${-lon}" else "E$lon") + "_" + (if (lat < 0) "S${-lat}" else "N$lat")
        /** Data comes in tiles of 5 by 5 degrees. Includes a margin, as a path may cross an edge. */
        fun tiles(a: GeoPoint, b: GeoPoint, margin: Double = 0.02): List<String> = buildList {
            for (la in corner(minOf(a.lat, b.lat) - margin)..corner(maxOf(a.lat, b.lat) + margin) step 5)
                for (lo in corner(minOf(a.lon, b.lon) - margin)..corner(maxOf(a.lon, b.lon) + margin) step 5) add(name(la, lo))
        }
        fun describe(tile: String): String {
            val (x, y) = tile.split('_'); val lon = x.drop(1).toInt() * if (x[0] == 'W') -1 else 1; val lat = y.drop(1).toInt() * if (y[0] == 'S') -1 else 1
            fun la(v: Int) = "${kotlin.math.abs(v)}°${if (v < 0) "S" else "N"}"
            fun lo(v: Int) = "${kotlin.math.abs(v)}°${if (v < 0) "W" else "E"}"
            return "${la(lat)} to ${la(lat + 5)}, ${lo(lon)} to ${lo(lon + 5)}"
        }
        /** Walking time without breaks: your flat speed, 300 m up and 500 m down per hour (DIN 33466). */
        fun walkMs(points: List<GeoPoint>, kmh: Int = 4): Long {
            if (points.size < 2) return 0
            val flat = points.zipWithNext { a, b -> distanceM(a, b) }.sum() / (kmh * 1000.0)
            val ele = points.mapNotNull { it.ele }
            return time(flat, ascentM(ele) / 300 + ascentM(ele.reversed()) / 500)
        }
        fun walkMs(lengthM: Double, upM: Double, downM: Double, kmh: Int): Long = time(lengthM / (kmh * 1000.0), upM / 300 + downM / 500)
        private fun time(flat: Double, climb: Double) = ((maxOf(flat, climb) + minOf(flat, climb) / 2) * 3_600_000).toLong()
        /** Pauses, photos and lunch: about a quarter on top. */
        fun withBreaks(ms: Long) = ms * 5 / 4
    }
}
