package app.trailkeeper.data

import android.content.Context
import app.trailkeeper.core.GeoPoint
import app.trailkeeper.core.Gpx
import app.trailkeeper.core.Leg
import app.trailkeeper.core.Level
import app.trailkeeper.core.RouteResult
import app.trailkeeper.core.Routing
import app.trailkeeper.core.ascentM
import app.trailkeeper.core.distanceM
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

data class PlanState(
    val active: Boolean = false, val stops: List<GeoPoint> = emptyList(), val legs: List<Leg> = emptyList(), val level: Level = Level.MOUNTAIN,
    val straight: Boolean = false, val busy: Boolean = false, val error: String? = null, val missing: List<String> = emptyList(),
) {
    val line: List<GeoPoint> by lazy { legs.flatMapIndexed { i, l -> if (i == 0) l.points else l.points.drop(1) } }
    val lengthM by lazy { line.zipWithNext { a, b -> distanceM(a, b) }.sum() }
    val climbM by lazy { if (line.isNotEmpty() && line.all { it.ele != null }) ascentM(line.map { it.ele!! }) else null }
    val timeMs by lazy { Routing.walkMs(line, Prefs.options.value.walkKmh) }
    val hardest get() = legs.maxOfOrNull { it.hardest } ?: 0
}

/** The route you are drawing. Each tap adds one stretch, so undo is instant. */
object Planner {
    private lateinit var ctx: Context
    /** Set up the first time you plan something. The profile and its lookup table must match, so both are refreshed together. */
    private val routing by lazy {
        val dir = File(ctx.filesDir, "routing").apply { mkdirs() }
        for (n in listOf("hiking-mountain.brf", "lookups.dat")) ctx.assets.open("routing/$n").use { i -> File(dir, n).outputStream().use { i.copyTo(it) } }
        Routing(File(dir, "hiking-mountain.brf"), Maps.segmentDir)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(PlanState())
    val state: StateFlow<PlanState> = _state
    private var waiting: GeoPoint? = null

    fun init(c: Context) {
        ctx = c.applicationContext
    }

    fun start() { val s = _state.value; _state.value = if (s.active) s else PlanState(active = true, level = Prefs.options.value.planLevel) }
    /** A route from where you are to a place on the map. */
    fun planTo(from: GeoPoint, to: GeoPoint) { waiting = null; _state.value = PlanState(active = true, stops = listOf(from.copy(time = null)), level = Prefs.options.value.planLevel); tap(to) }
    fun close() { waiting = null; _state.value = PlanState() }
    fun setStraight(v: Boolean) { _state.value = _state.value.copy(straight = v, error = null, missing = emptyList()) }

    fun tap(p: GeoPoint) {
        val s = _state.value
        if (s.busy) return
        if (s.stops.isEmpty()) { _state.value = s.copy(stops = listOf(p.copy(time = null)), error = null); return }
        if (s.straight) { waiting = null; _state.value = s.copy(stops = s.stops + p.copy(time = null), legs = s.legs + Leg(listOf(s.stops.last(), p.copy(time = null)), true, 0), error = null, missing = emptyList()); return }
        _state.value = s.copy(busy = true, error = null, missing = emptyList())
        scope.launch {
            val r = routing.route(s.stops.last(), p, s.level); val now = _state.value
            if (!now.active) return@launch
            _state.value = when (r) {
                is RouteResult.Found -> {
                    waiting = null
                    // Put the numbered stops on the path itself, where the route really starts and ends.
                    val before = if (s.legs.isEmpty()) listOf(r.leg.points.first()) else s.stops
                    now.copy(busy = false, stops = before + r.leg.points.last(), legs = s.legs + r.leg)
                }
                is RouteResult.Missing -> { waiting = p; now.copy(busy = false, missing = r.tiles) }
                is RouteResult.Failed -> { waiting = null; now.copy(busy = false, error = r.why) }
            }
        }
    }
    /** Carries on with the last tap once its trail data has arrived. */
    fun retry() { waiting?.let { tap(it) } }
    fun undo() {
        val s = _state.value; if (s.busy) return
        waiting = null
        _state.value = s.copy(stops = s.stops.dropLast(1), legs = s.legs.dropLast(1), error = null, missing = emptyList())
    }
    fun backToStart() { val s = _state.value; if (s.stops.size > 1) tap(s.stops.first()) }

    /** A new difficulty applies to the whole plan. If a stretch then fails, the old plan stays. */
    fun setLevel(l: Level) {
        val s = _state.value; if (s.busy || l == s.level) return
        if (s.legs.none { !it.straight }) { _state.value = s.copy(level = l); return }
        _state.value = s.copy(busy = true, error = null, missing = emptyList())
        scope.launch {
            val legs = ArrayList<Leg>(); var bad: String? = null
            for ((i, leg) in s.legs.withIndex()) {
                if (leg.straight) { legs.add(leg); continue }
                val r = routing.route(s.stops[i], s.stops[i + 1], l)
                if (r is RouteResult.Found) legs.add(r.leg) else { bad = "Part of this route could not be planned at that level, so nothing changed."; break }
            }
            val now = _state.value; if (!now.active) return@launch
            _state.value = if (bad != null) now.copy(busy = false, error = bad) else now.copy(busy = false, legs = legs, level = l)
        }
    }

    fun save(name: String): Boolean {
        val s = _state.value; if (s.line.size < 2) return false
        return runCatching { Store.saveRoute(Gpx(name.ifBlank { "My route" }, s.line, emptyList())).also { app.trailkeeper.track.Session.follow(it.id) } }.isSuccess.also { if (it) close() }
    }
}
