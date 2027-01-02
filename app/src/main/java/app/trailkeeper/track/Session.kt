package app.trailkeeper.track

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.os.SystemClock
import androidx.core.content.ContextCompat
import app.trailkeeper.core.Fix
import app.trailkeeper.core.Format
import app.trailkeeper.core.GeoPoint
import app.trailkeeper.core.Gpx
import app.trailkeeper.core.OffRouteDetector
import app.trailkeeper.core.Progress
import app.trailkeeper.core.RouteFollower
import app.trailkeeper.core.Routing
import app.trailkeeper.core.TrackJournal
import app.trailkeeper.core.TrackStats
import app.trailkeeper.core.bearing
import app.trailkeeper.core.distanceM
import app.trailkeeper.data.Prefs
import app.trailkeeper.data.Store
import app.trailkeeper.core.tr
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class SessionState(
    val recording: Boolean = false, val distanceM: Double = 0.0, val ascentM: Double = 0.0, val startMs: Long? = null,
    val points: Int = 0, val route: Gpx? = null, val routeLengthM: Double = 0.0, val routeUpM: Double? = null, val routeDownM: Double? = null, val progress: Progress? = null,
    val offRoute: Boolean = false, /** You have been on the route you follow. Before that, you are on your way to it. */ val reached: Boolean = true, val storageError: Boolean = false,
) {
    val active get() = recording || route != null
    /** Walking time left with normal breaks, at your own speed on flat ground. */
    fun timeLeftMs(kmh: Int) = Routing.withBreaks(if (progress != null && reached) Routing.walkMs(progress.remainingM, progress.remainingAscentM ?: 0.0, progress.remainingDescentM ?: 0.0, kmh)
        else Routing.walkMs(routeLengthM, routeUpM ?: 0.0, routeDownM ?: 0.0, kmh))
}

/** What is going on right now: the recording and the route you follow. Runs on the GPS thread. */
object Session {
    private lateinit var ctx: Context
    private val h get() = LocationEngine.handler
    private val _state = MutableStateFlow(SessionState())
    val state: StateFlow<SessionState> = _state
    private val track = ArrayList<GeoPoint>()
    private var trackId: String? = null
    private var journal: TrackJournal? = null
    private var stats = TrackStats()
    private var follower: RouteFollower? = null
    private var detector = OffRouteDetector(50.0)
    private var alertedAt = 0L
    private var restAnchor: GeoPoint? = null
    private var restSince = 0L
    private var resting = false
    var alert: ((off: Boolean, where: String) -> Unit)? = null
    /** For example "120 m away, to the north-east". */
    fun where(p: Progress, me: GeoPoint) = tr("{0} away, to the {1}", Format.distance(p.offsetM), Format.wind(bearing(me, p.nearest)))

    fun init(c: Context) {
        ctx = c.applicationContext
        LocationEngine.onFix = ::onFix
        h.post {
            Prefs.activeRoute?.let { id -> Store.route(id)?.let { setRoute(it, Prefs.routeReached) } ?: run { Prefs.activeRoute = null } }
            Prefs.activeTrack?.let { openTrack(it) }
        }
    }

    fun pointsFrom(i: Int): List<GeoPoint> = synchronized(track) { if (i >= track.size) emptyList() else ArrayList(track.subList(i, track.size)) }
    fun currentTrackId() = trackId
    /** Set when you pick a route, so the map shows all of it once. Coming back to the map later leaves your view alone. */
    val showWhole = MutableStateFlow(false)
    /** The same for a route you are going to change. */
    val showPlan = MutableStateFlow(false)
    /** A route you look at on the map without following it. */
    val looked = MutableStateFlow<Pair<String, Gpx>?>(null)
    fun look(id: String?) = h.post { looked.value = id?.let { i -> Store.route(i)?.let { i to it } } }
    /** The line on the map and the way back do not need the wobble of standing still, or a point for every step. */
    private fun keep(p: GeoPoint) = synchronized(track) { if (track.isEmpty() || distanceM(track.last(), p) >= 5) track.add(p) }

    fun startRecording() = h.post {
        if (trackId == null) {
            val id = System.currentTimeMillis().toString()
            Prefs.activeTrack = id; openTrack(id)
        }
        startService()
    }
    private fun openTrack(id: String) {
        val file = Store.trackFile(id)
        stats = TrackStats(); synchronized(track) { track.clear() }
        for ((p, a) in TrackJournal.read(file)) { stats.add(p, a); if (a <= 40) keep(p) }
        val j = runCatching { TrackJournal(file) }.getOrNull()
        journal = j; trackId = id
        _state.value = _state.value.copy(recording = true, storageError = j == null, distanceM = stats.distanceM, ascentM = stats.ascentM,
            startMs = stats.startMs ?: id.toLongOrNull(), points = track.size)
    }
    fun stopRecording(done: (String) -> Unit) = h.post {
        val id = trackId ?: return@post
        journal?.close(); journal = null; trackId = null; Prefs.activeTrack = null
        synchronized(track) { track.clear() }
        _state.value = _state.value.copy(recording = false, points = 0, distanceM = 0.0, ascentM = 0.0, startMs = null, storageError = false)
        Store.refresh(); done(id); startService(); usefulAt = SystemClock.elapsedRealtime(); watchIdle()
    }

    fun follow(id: String) = h.post { looked.value = null; Store.route(id)?.let { Prefs.activeRoute = id; Prefs.routeReached = false; setRoute(it); showWhole.value = true; startService() } }
    fun unfollow() = h.post {
        Prefs.activeRoute = null; follower = null
        _state.value = _state.value.copy(route = null, progress = null, offRoute = false); startService()
    }
    /** Turns what you walked so far into a route back to where you started. */
    fun retrace() = h.post {
        val back = synchronized(track) { track.reversed().map { it.copy(time = null) } }
        if (back.size >= 2) follow(Store.saveRoute(Gpx(tr("Way back"), back, emptyList())).id)
    }
    /** [reached] when you were already walking it, so a restart of the app never silences the warning. */
    private fun setRoute(g: Gpx, reached: Boolean = false) {
        val f = RouteFollower(g.points); follower = f
        detector = OffRouteDetector(Prefs.options.value.offRouteM.toDouble(), reached)
        _state.value = _state.value.copy(route = g, routeLengthM = f.lengthM, routeUpM = f.ascentM, routeDownM = f.descentM, progress = null, offRoute = false, reached = reached)
        LocationEngine.fix.value?.let { if (LocationEngine.ageMs(it) < 60_000) progress(it) }
    }
    fun optionsChanged() = h.post { detector = OffRouteDetector(Prefs.options.value.offRouteM.toDouble(), detector.reached); applyDemand() }

    private fun startService() {
        val i = Intent(ctx, TrekService::class.java)
        if (_state.value.active) runCatching { ContextCompat.startForegroundService(ctx, i) } else ctx.stopService(i)
    }

    // --- GPS rate while the service runs ---
    private var serviceOn = false
    // --- Following without recording must not drain the battery when you forget about it ---
    private var visible = false
    private var usefulAt = 0L
    private const val IDLE_MS = 45 * 60_000L
    private val alarm = AlarmManager.OnAlarmListener { stopIfIdle() }
    private val alarms get() = ctx.getSystemService(AlarmManager::class.java)
    fun appVisible(v: Boolean) = h.post { visible = v; usefulAt = SystemClock.elapsedRealtime(); watchIdle() }
    /** An alarm, because without a view of the sky GPS never reports back while it keeps searching. */
    private fun watchIdle() {
        alarms.cancel(alarm)
        if (serviceOn && !visible && trackId == null) alarms.setWindow(AlarmManager.ELAPSED_REALTIME_WAKEUP, usefulAt + IDLE_MS, 5 * 60_000L, "trek:idle", alarm, h)
    }
    private fun stopIfIdle() {
        if (!serviceOn || visible || trackId != null) return
        if (SystemClock.elapsedRealtime() - usefulAt < IDLE_MS) { watchIdle(); return }
        paused?.invoke(); ctx.stopService(Intent(ctx, TrekService::class.java))
    }
    var paused: (() -> Unit)? = null

    fun serviceRunning(on: Boolean) = h.post { serviceOn = on; usefulAt = SystemClock.elapsedRealtime(); watchIdle()
        if (!on) ctx.getSystemService(SensorManager::class.java).let { sm -> sm.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)?.let { sm.cancelTriggerSensor(motion, it) } }; resting = false; restAnchor = null; applyDemand() }
    private fun applyDemand() {
        val base = Prefs.options.value.gpsMode.intervalMs
        LocationEngine.setDemand("service", if (!serviceOn) null else if (resting) maxOf(base, 60_000) else base)
    }
    /** After three minutes in one place, check less often. Movement brings the normal rate back at once. */
    private fun rest(f: Fix) {
        val a = restAnchor
        if (a == null || distanceM(a, f.point) > 20 + f.accuracy) {
            restAnchor = f.point; restSince = f.elapsedMs
            // Moving near the route is real use. Driving around at home is not.
            if ((_state.value.progress?.offsetM ?: 0.0) < 5000) usefulAt = f.elapsedMs
            if (resting) { resting = false; applyDemand() }
        } else if (!resting && f.elapsedMs - restSince > 180_000) {
            val sm = ctx.getSystemService(SensorManager::class.java)
            val s = sm.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION) ?: return
            if (sm.requestTriggerSensor(motion, s)) { resting = true; applyDemand() }
        }
    }
    private val motion = object : TriggerEventListener() {
        override fun onTrigger(e: TriggerEvent?) { h.post { resting = false; restAnchor = null; applyDemand() } }
    }

    private fun onFix(f: Fix) {
        val j = journal
        if (trackId != null && f.accuracy <= 100) {
            val saved = j != null && runCatching { j.append(f.point, f.accuracy, System.currentTimeMillis()) }.isSuccess
            stats.add(f.point, f.accuracy)
            if (f.accuracy <= 40) keep(f.point)
            _state.value = _state.value.copy(distanceM = stats.distanceM, ascentM = stats.ascentM,
                startMs = stats.startMs ?: _state.value.startMs, points = track.size, storageError = !saved)
        }
        if (follower != null) progress(f)
        if (serviceOn) rest(f)
    }
    private fun progress(f: Fix) {
        val p = follower?.update(f.point) ?: return
        val ev = detector.update(p.offsetM, f.accuracy)
        val now = f.elapsedMs
        if (ev == OffRouteDetector.Event.LEFT || (detector.isOff && now - alertedAt > 180_000)) { alertedAt = now; alert?.invoke(true, where(p, f.point)) }
        else if (ev == OffRouteDetector.Event.BACK) alert?.invoke(false, "")
        if (detector.reached && !_state.value.reached) Prefs.routeReached = true
        _state.value = _state.value.copy(progress = p, offRoute = detector.isOff, reached = detector.reached)
    }
}
