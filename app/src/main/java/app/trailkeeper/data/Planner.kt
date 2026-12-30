package app.trailkeeper.data

import android.content.Context
import app.trailkeeper.core.Edit
import app.trailkeeper.core.GeoPoint
import app.trailkeeper.core.Gpx
import app.trailkeeper.core.Level
import app.trailkeeper.core.Plan
import app.trailkeeper.core.PlanEditor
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
    val active: Boolean = false, val plan: Plan = Plan(), val level: Level = Level.MOUNTAIN, val straight: Boolean = false,
    /** New points go into the route instead of at its end. */
    val between: Boolean = false,
    /** The point you tapped, to move or delete it. */
    val picked: Int? = null,
    val busy: Boolean = false, val error: String? = null, val missing: List<String> = emptyList(), val canUndo: Boolean = false,
) {
    val stops get() = plan.stops; val legs get() = plan.legs
    val line: List<GeoPoint> by lazy { legs.flatMapIndexed { i, l -> if (i == 0) l.points else l.points.drop(1) } }
    val lengthM by lazy { line.zipWithNext { a, b -> distanceM(a, b) }.sum() }
    val climbM by lazy { if (line.isNotEmpty() && line.all { it.ele != null }) ascentM(line.map { it.ele!! }) else null }
    val timeMs by lazy { Routing.walkMs(line, Prefs.options.value.walkKmh) }
    val hardest get() = legs.maxOfOrNull { it.hardest } ?: 0
}

/** The route you are drawing. Every change keeps the plan before it, so undo is instant. */
object Planner {
    private lateinit var ctx: Context
    /** Set up the first time you plan something. The profile and its lookup table must match, so both are refreshed together. */
    private val editor by lazy {
        val dir = File(ctx.filesDir, "routing").apply { mkdirs() }
        for (n in listOf("hiking-mountain.brf", "lookups.dat")) ctx.assets.open("routing/$n").use { i -> File(dir, n).outputStream().use { i.copyTo(it) } }
        PlanEditor(Routing(File(dir, "hiking-mountain.brf"), Maps.segmentDir)::route)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(PlanState())
    val state: StateFlow<PlanState> = _state
    private var waiting: (() -> Unit)? = null
    private val before = ArrayDeque<Pair<Plan, Level>>()
    /** Counts the plans, so an answer for one you closed never lands in the next. */
    @Volatile private var turn = 0

    fun init(c: Context) { ctx = c.applicationContext }

    private fun open(s: PlanState) { turn++; waiting = null; before.clear(); _state.value = s }
    fun start() { if (!_state.value.active) open(PlanState(active = true, level = Prefs.options.value.planLevel)) }
    /** A route from where you are to a place on the map. Start and end are known, so what you tap next goes in between. */
    fun planTo(from: GeoPoint, to: GeoPoint) { open(PlanState(active = true, plan = Plan(listOf(from.copy(time = null))), level = Prefs.options.value.planLevel, between = true)); change { p, l, s -> editor.add(p, to.copy(time = null), l, s) } }
    fun close() = open(PlanState())
    private fun set(f: (PlanState) -> PlanState) { _state.value = f(_state.value).copy(error = null, missing = emptyList()) }
    fun setStraight(v: Boolean) = set { it.copy(straight = v) }
    fun setBetween(v: Boolean) = set { it.copy(between = v, picked = null) }
    fun pick(i: Int?) { if (!_state.value.busy) set { it.copy(picked = i.takeIf { n -> n != it.picked }) } }

    /** A tap on the map moves the point you picked, or adds one. */
    fun tap(at: GeoPoint) {
        val s = _state.value; val p = at.copy(time = null); val i = s.picked
        change { plan, l, straight -> if (i != null) editor.move(plan, i, p, l) else if (s.between) editor.insert(plan, p, l, straight) else editor.add(plan, p, l, straight) }
    }
    fun deletePicked() { val i = _state.value.picked ?: return; change { p, l, _ -> editor.remove(p, i, l) } }
    fun backToStart() { val s = _state.value; if (s.stops.size > 1) change { p, l, straight -> editor.add(p, p.stops.first(), l, straight) } }
    /** A new difficulty applies to the whole plan. If a stretch then fails, the old plan stays. */
    fun setLevel(l: Level) { if (l != _state.value.level) change(l) { p, _, _ -> editor.relevel(p, l).let { if (it is Edit.Failed) Edit.Failed("Part of this route could not be planned at that level, so nothing changed.") else it } } }

    private fun change(level: Level? = null, work: (Plan, Level, Boolean) -> Edit) {
        val s = _state.value; if (s.busy || !s.active) return
        val mine = turn; waiting = null; _state.value = s.copy(busy = true, error = null, missing = emptyList())
        scope.launch {
            val r = work(s.plan, level ?: s.level, s.straight); if (mine != turn) return@launch
            val now = _state.value.copy(busy = false)
            _state.value = when (r) {
                is Edit.Done -> { before.addLast(s.plan to s.level); if (before.size > 100) before.removeFirst(); now.copy(plan = r.plan, level = level ?: s.level, picked = null, canUndo = true) }
                is Edit.Missing -> { waiting = { change(level, work) }; now.copy(missing = r.tiles) }
                is Edit.Failed -> now.copy(error = r.why)
            }
        }
    }
    /** Carries on with the last change once its trail data has arrived. */
    fun retry() { waiting?.invoke() }
    fun undo() {
        if (_state.value.busy) return
        waiting = null; val (p, l) = before.removeLastOrNull() ?: return
        set { it.copy(plan = p, level = l, picked = null, canUndo = before.isNotEmpty()) }
    }

    fun save(name: String): Boolean {
        val s = _state.value; if (s.line.size < 2) return false
        return runCatching { Store.saveRoute(Gpx(name.ifBlank { "My route" }, s.line, emptyList())).also { app.trailkeeper.track.Session.follow(it.id) } }.isSuccess.also { if (it) close() }
    }
}
