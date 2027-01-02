package app.trailkeeper.data

import android.content.Context
import android.util.AtomicFile
import app.trailkeeper.core.Edits
import app.trailkeeper.core.GeoPoint
import app.trailkeeper.core.Gpx
import app.trailkeeper.core.Leg
import app.trailkeeper.core.Level
import app.trailkeeper.core.Plan
import app.trailkeeper.core.PlanFile
import app.trailkeeper.core.Profile
import app.trailkeeper.core.RouteFollower
import app.trailkeeper.core.RouteResult
import app.trailkeeper.core.Routing
import app.trailkeeper.core.Search
import app.trailkeeper.core.tr
import app.trailkeeper.track.Session
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class PlanState(
    val active: Boolean = false, val plan: Plan = Plan(), val level: Level = Level.MOUNTAIN,
    /** What you add next is a line instead of a path. */
    val straight: Boolean = false,
    /** The point you tapped, to delete it or end there. */
    val picked: Int? = null, val canUndo: Boolean = false, val canRedo: Boolean = false,
    /** The saved route you are changing, or null for a new one. */
    val editing: String? = null, val name: String = "",
    /** From before the app was closed, so leaving it would lose something. */
    val restored: Boolean = false,
) {
    val stops get() = plan.stops; val legs get() = plan.legs
    private val walk by lazy { plan.line.takeIf { it.size >= 2 }?.let(::RouteFollower) }
    val lengthM get() = walk?.lengthM ?: 0.0; val upM get() = walk?.ascentM; val downM get() = walk?.descentM
    val profile by lazy { Profile.of(plan.line) }
    fun walkMs(kmh: Int) = Routing.walkMs(lengthM, upM ?: 0.0, downM ?: 0.0, kmh)
    val searching get() = plan.count(Search.WAITING) > 0
    /** Trail data that would turn dashed lines into paths. */
    val missing by lazy { plan.legs.filter { it.state == Search.NO_DATA }.flatMap { Routing.needed(it.points.first(), it.points.last()) }.distinct() }
}

/**
 * The route you are drawing. Every change shows at once. Paths are looked up in the background, one stretch at a time, so you can keep drawing meanwhile.
 * All changes come from the main thread, and only the worker puts in what it found.
 */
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
    private data class Step(val plan: Plan, val level: Level)
    private val before = ArrayDeque<Step>(); private val after = ArrayDeque<Step>()
    private val work = Channel<Unit>(Channel.CONFLATED)
    /** The stretch that is being looked up right now. */
    @Volatile private var busy: Leg? = null
    private lateinit var draft: AtomicFile

    fun init(c: Context) {
        ctx = c.applicationContext; draft = AtomicFile(File(ctx.filesDir, "draft.json"))
        scope.launch {
            // Android may close the app while you look something up. What you drew is still here then.
            runCatching { org.json.JSONObject(String(draft.readFully())) }.getOrNull()?.let { o -> PlanFile.read(o.getString("plan"))?.let { (p, l) ->
                if (_state.compareAndSet(PlanState(), PlanState(true, p, l, editing = o.optString("editing").ifEmpty { null }, name = o.optString("name"), restored = true))) Session.showPlan.value = true
            } }
            work.trySend(Unit); for (x in work) { runCatching { settle() }; runCatching { keep() } }
        }
    }
    private fun keep() {
        val s = _state.value; if (!s.active || s.stops.isEmpty()) { draft.delete(); return }
        val text = org.json.JSONObject().put("plan", PlanFile.write(s.plan, s.level)).put("editing", s.editing ?: "").put("name", s.name).toString(); val out = draft.startWrite()
        try { out.write(text.toByteArray()); draft.finishWrite(out) } catch (e: Exception) { draft.failWrite(out) }
    }

    /** Short trips back and forth between changes should not search again. */
    private val known = object : LinkedHashMap<String, RouteResult>(64, 0.75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, RouteResult>) = size > 80 }
    private fun settle() {
        while (true) {
            val s = _state.value; if (!s.active) return
            // A way back along other paths needs to know the way there first.
            val leg = s.legs.firstOrNull { it.state == Search.WAITING && !it.other } ?: s.legs.firstOrNull { it.state == Search.WAITING }
            if (leg == null) { val flat = s.legs.firstOrNull { !it.measured } ?: return; _state.update { it.copy(plan = Edits.measure(it.plan, flat, Relief::height)) }; continue }
            val a = leg.points.first(); val b = leg.points.last(); val avoid = if (leg.other) Routing.avoid(s.legs.filter { it !== leg && !it.straight && it.state == Search.FOUND }.flatMap { it.points }, listOf(a, b)) else emptyList()
            val key = "${a.lat} ${a.lon} ${b.lat} ${b.lon} ${s.level}"; busy = leg
            val r = known[key].takeIf { avoid.isEmpty() } ?: routing.route(a, b, s.level, avoid) { _state.value.legs.any { it === leg } }
            busy = null; if (r == RouteResult.Stopped) continue
            if (avoid.isEmpty() && r is RouteResult.Found) known[key] = r
            _state.update { if (it.level != s.level) it else it.copy(plan = Edits.settle(it.plan, leg, r)) }
        }
    }

    private fun open(s: PlanState) { before.clear(); after.clear(); _state.value = s; busy?.let { routing.stop() }; work.trySend(Unit) }
    private fun fresh(p: Plan = Plan()) = PlanState(true, p, Prefs.options.value.planLevel)
    fun start() { if (!_state.value.active) open(fresh()) }
    /** A new route that starts here. */
    fun startAt(p: GeoPoint) = open(fresh(Plan(listOf(p.copy(time = null)))))
    fun planTo(from: GeoPoint, to: GeoPoint) = open(fresh(Edits.add(Plan(listOf(from.copy(time = null))), to.copy(time = null))))
    /** Changes a saved route, with the points you drew it with if it was made here. Reads from storage. */
    suspend fun change(id: String): Boolean {
        val g = withContext(Dispatchers.IO) { Store.route(id) } ?: return false
        val (p, l) = withContext(Dispatchers.IO) { Store.plan(id)?.let(PlanFile::read) } ?: (withContext(Dispatchers.Default) { Edits.of(g.points) } to Prefs.options.value.planLevel)
        open(PlanState(true, p, l, editing = id, name = g.name.orEmpty())); return true
    }
    fun close() = open(PlanState())

    private fun show(level: Level? = null, change: (Plan) -> Plan): Boolean {
        while (true) {
            val s = _state.value; if (!s.active) return false; val p = change(s.plan); if (p == s.plan && (level ?: s.level) == s.level) { if (s.picked != null) pick(null); return false }
            if (!_state.compareAndSet(s, s.copy(plan = p, level = level ?: s.level, picked = null, canUndo = true, canRedo = false))) continue
            before.addLast(Step(s.plan, s.level)); if (before.size > 200) before.removeFirst(); after.clear(); woke(); return true
        }
    }
    private fun woke() { busy?.let { b -> if (_state.value.legs.none { it === b }) routing.stop() }; work.trySend(Unit) }

    fun pick(i: Int?) = _state.update { it.copy(picked = i.takeIf { n -> n != it.picked }) }
    fun setStraight(v: Boolean) = _state.update { it.copy(straight = v) }
    /** A tap on the map makes the route longer. A round walk has no end, so there it bends the closest part. */
    fun tap(at: GeoPoint) {
        val s = _state.value; tapped = false; if (s.picked != null) { pick(null); return }; val p = at.copy(time = null)
        tapped = add(p)
    }
    private var tapped = false
    /** The tap was the first half of a double tap to zoom, so the point it made goes away again. */
    fun untap() { if (tapped) { tapped = false; undo(); after.clear(); _state.update { it.copy(canRedo = false) } } }
    fun add(p: GeoPoint): Boolean { val straight = _state.value.straight; return show { plan -> if (plan.loop) Edits.insert(plan, Edits.nearest(plan, p)!!.first, p) else Edits.add(plan, p, straight) } }
    fun move(i: Int, at: GeoPoint) { show { if (i in it.stops.indices) Edits.move(it, i, at.copy(time = null)) else it } }
    fun bend(leg: Int, at: GeoPoint) { show { if (leg in it.legs.indices) Edits.insert(it, leg, at.copy(time = null)) else it } }
    fun delete(i: Int) { show { if (i in it.stops.indices) Edits.remove(it, i) else it } }
    fun reverse() { show(change = Edits::reverse) }
    fun sameWayBack(on: Boolean) { show { it.copy(back = on) } }
    fun otherWayBack() { val straight = _state.value.straight; show { Edits.close(it, straight) } }
    /** Takes away the way back. */
    fun noWayBack() { show { if (it.back) it.copy(back = false) else if (it.loop) Edits.remove(it, it.stops.lastIndex) else it } }
    fun clear() { show { Plan() } }
    fun setLevel(l: Level) { _state.update { it.copy(straight = false) }; if (l != _state.value.level) show(l, Edits::relevel) }
    /** Once trail data has arrived, the lines that waited for it become paths. That is not a change of yours, so there is nothing to undo. */
    fun retry() { _state.update { it.copy(plan = Edits.retry(it.plan)) }; woke() }
    fun undo() = step(before, after)
    fun redo() = step(after, before)
    private fun step(from: ArrayDeque<Step>, to: ArrayDeque<Step>) {
        val t = from.removeLastOrNull() ?: return
        while (true) { val s = _state.value; if (!_state.compareAndSet(s, s.copy(plan = t.plan, level = t.level, picked = null, canUndo = before.isNotEmpty(), canRedo = after.isNotEmpty()))) continue; to.addLast(Step(s.plan, s.level)); break }
        _state.update { it.copy(canUndo = before.isNotEmpty(), canRedo = after.isNotEmpty()) }; woke()
    }

    /** [copy] leaves the route you started from as it was. [then] gets the id, or null when it could not be saved. This goes on when the window you pressed Save in is gone. */
    fun save(name: String, copy: Boolean, follow: Boolean, then: (String?) -> Unit) { scope.launch { val id = write(name, copy, follow); withContext(Dispatchers.Main) { if (id != null) close(); then(id) } } }
    private suspend fun write(name: String, copy: Boolean, follow: Boolean): String? = withContext(Dispatchers.IO) {
        val s = _state.value; if (s.plan.line.size < 2) return@withContext null; val old = s.editing.takeIf { !copy }
        val id = runCatching { Store.saveRoute(Gpx(name.ifBlank { tr("My route") }, s.plan.line, s.editing?.let(Store::route)?.waypoints.orEmpty()), old, PlanFile.write(s.plan, s.level)).id }.getOrNull() ?: return@withContext null
        if (follow || (old != null && Prefs.activeRoute == old)) Session.follow(id)
        id
    }
}
