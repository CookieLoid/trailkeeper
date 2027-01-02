package app.trailkeeper.data

import kotlinx.coroutines.launch
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.AtomicFile
import android.util.Xml
import androidx.core.content.FileProvider
import app.trailkeeper.core.Edits
import app.trailkeeper.core.GeoPoint
import app.trailkeeper.core.Gpx
import app.trailkeeper.core.GpxException
import app.trailkeeper.core.GpxIo
import app.trailkeeper.core.Profile
import app.trailkeeper.core.RouteFollower
import app.trailkeeper.core.Routing
import app.trailkeeper.core.TrackJournal
import app.trailkeeper.core.TrackStats
import app.trailkeeper.core.Words
import app.trailkeeper.core.tr
import kotlinx.coroutines.flow.MutableStateFlow
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.StringWriter
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** [shape] is the height profile in a few steps, from 0 to 1, for a small drawing in a list. */
data class RouteInfo(val id: String, val name: String, val lengthM: Double, val ascentM: Double?, val descentM: Double?, val shape: List<Float> = emptyList()) {
    /** Without breaks. */
    fun walkMs(kmh: Int) = Routing.walkMs(lengthM, ascentM ?: 0.0, descentM ?: 0.0, kmh)
}
data class TrackInfo(val id: String, val name: String, val distanceM: Double, val ascentM: Double, val durationMs: Long, val shape: List<Float> = emptyList())

/**
 * Routes you made or imported and tracks you recorded, kept as plain files in the app's own storage.
 * A route is a GPX file. Beside it lies the plan it was drawn with, so you can change it later. A name you gave a trek is in a file of its own.
 */
object Store {
    private val writer = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO.limitedParallelism(1))
    /** For changes that have to finish, also when the screen that asked for them has closed. */
    fun later(change: suspend () -> Unit) { writer.launch { runCatching { change() } } }
    private lateinit var ctx: Context
    lateinit var routesDir: File; private set
    lateinit var tracksDir: File; private set
    val routes = MutableStateFlow<List<RouteInfo>>(emptyList())
    val tracks = MutableStateFlow<List<TrackInfo>>(emptyList())

    fun init(c: Context) {
        ctx = c.applicationContext
        routesDir = File(ctx.filesDir, "routes").apply { mkdirs() }
        tracksDir = File(ctx.filesDir, "tracks").apply { mkdirs() }
    }

    // Reading a multi-day trek takes thousands of lines, so each file is only read again after it changed.
    private val known = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Any>>()
    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> info(f: File, read: () -> T): T {
        val stamp = f.lastModified() * 31 + f.length(); known[f.path]?.let { if (it.first == stamp) return it.second as T }
        return read().also { known[f.path] = stamp to it }
    }
    /** At least 60 metres from bottom to top, or a flat walk would look like the Alps. */
    private fun shape(points: List<GeoPoint>) = Profile.of(points)?.let { p -> val span = maxOf(60.0, p.high - p.low); (0..40).map { i -> ((p.height(p.lengthM * i / 40) - p.low) / span).toFloat() } }.orEmpty()

    @Synchronized
    fun refresh() {
        routes.value = routesDir.listFiles { f -> f.extension == "gpx" }.orEmpty().sortedByDescending { it.name }.mapNotNull { f ->
            runCatching { info(f) {
                val g = readGpx(f); val r = RouteFollower(g.points)
                RouteInfo(f.nameWithoutExtension, g.name ?: tr("Route"), r.lengthM, r.ascentM, r.descentM, shape(g.points))
            } }.getOrNull()
        }
        tracks.value = tracksDir.listFiles { f -> f.extension == "csv" }.orEmpty().sortedByDescending { it.name }
            .filter { it.nameWithoutExtension != Prefs.activeTrack }.map { f -> info(f) {
                val s = TrackStats(); val all = TrackJournal.read(f); all.forEach { (p, a) -> s.add(p, a) }
                TrackInfo(f.nameWithoutExtension, "", s.distanceM, s.ascentM, (s.endMs ?: 0) - (s.startMs ?: 0), shape(all.filter { it.second <= 40 }.map { it.first }))
            }.let { it.copy(name = trackName(it.id)) } }
    }

    private fun parser(): XmlPullParser = Xml.newPullParser().apply { setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true) }
    private fun readGpx(f: File): Gpx = f.inputStream().buffered().use { GpxIo.read(it, parser()) }
    private fun routeFile(id: String) = File(routesDir, "$id.gpx")
    fun planFile(id: String) = File(routesDir, "$id.json")
    fun route(id: String): Gpx? = runCatching { readGpx(routeFile(id)) }.getOrNull()
    /** The points and choices this route was drawn with. Null for an imported route. */
    fun plan(id: String): String? = runCatching { planFile(id).takeIf { it.exists() }?.readText() }.getOrNull()

    fun importGpx(uri: Uri): RouteInfo {
        val stream = ctx.contentResolver.openInputStream(uri) ?: throw GpxException(tr("Could not open that file."))
        val g = stream.buffered().use { GpxIo.read(it, parser()) }
        // Many files have no heights. Your maps do.
        return saveRoute(g.copy(points = Edits.heights(g.points, Relief::height)))
    }

    private fun write(f: File, text: String) { val a = AtomicFile(f); val out = a.startWrite(); try { out.write(text.toByteArray()); a.finishWrite(out) } catch (e: Exception) { a.failWrite(out); throw e } }
    /** Writes over route [id], or makes a new one. */
    fun saveRoute(g: Gpx, id: String? = null, plan: String? = null): RouteInfo {
        val at = id ?: generateSequence(System.currentTimeMillis()) { it + 1 }.first { !routeFile("$it").exists() }.toString(); val name = g.name ?: tr("Imported route")
        write(routeFile(at), StringWriter().also { GpxIo.write(it, name, g.points, g.waypoints) }.toString())
        if (plan != null) write(planFile(at), plan) else if (id == null) planFile(at).delete()
        // Read it back, so a route only counts as saved once it opens from storage.
        val back = readGpx(routeFile(at)); val r = RouteFollower(back.points)
        refresh()
        return RouteInfo(at, name, r.lengthM, r.ascentM, r.descentM)
    }
    fun renameRoute(id: String, name: String) { route(id)?.let { saveRoute(it.copy(name = name), id) } }
    /** The same walk the other way round. */
    fun reverseRoute(id: String) { route(id)?.let { g -> saveRoute(g.copy(points = g.points.reversed().map { it.copy(time = null) }), id, plan(id)?.let(app.trailkeeper.core.PlanFile::read)?.let { (p, l) -> app.trailkeeper.core.PlanFile.write(Edits.reverse(p), l) }) } }
    /** Looks up the heights of a route that has none, now that they are on this phone. */
    fun measureRoute(id: String) { route(id)?.let { g -> saveRoute(g.copy(points = Edits.heights(g.points, Relief::height)), id) } }
    fun deleteRoute(id: String) { routeFile(id).delete(); planFile(id).delete(); refresh() }

    fun trackFile(id: String) = File(tracksDir, "$id.csv")
    fun trackNameFile(id: String) = File(tracksDir, "$id.name")
    fun trackPoints(id: String): List<GeoPoint> = TrackJournal.read(trackFile(id)).filter { it.second <= 40 }.map { it.first }
    fun trackName(id: String): String = runCatching { trackNameFile(id).takeIf { it.exists() }?.readText()?.ifBlank { null } }.getOrNull() ?: trackDate(id)
    fun trackDate(id: String): String = id.toLongOrNull()?.let {
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(Words.lang.locale).format(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()))
    } ?: id
    fun renameTrack(id: String, name: String) { if (name.isBlank()) trackNameFile(id).delete() else write(trackNameFile(id), name); refresh() }
    fun deleteTrack(id: String) { trackFile(id).delete(); trackNameFile(id).delete(); refresh() }
    /** A trek you walked, to walk again. */
    fun trackAsRoute(id: String): RouteInfo = saveRoute(Gpx(trackName(id), trackPoints(id).map { it.copy(time = null) }, emptyList()))

    private fun gpx(track: Boolean, id: String, out: java.io.Writer) { if (track) GpxIo.write(out, tr("Trek {0}", trackName(id)), trackPoints(id)) else route(id)!!.let { GpxIo.write(out, it.name ?: tr("Route"), it.points, it.waypoints) } }
    /** A name that every file system takes. */
    fun fileName(name: String) = name.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]+"""), " ").trim().take(60).ifEmpty { "trailkeeper" } + ".gpx"
    fun share(track: Boolean, id: String): Intent {
        val dir = File(ctx.cacheDir, "share").apply { deleteRecursively(); mkdirs() }
        val f = File(dir, fileName(if (track) trackName(id) else route(id)?.name.orEmpty()))
        f.bufferedWriter().use { gpx(track, id, it) }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
        return Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/gpx+xml")
            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), tr("Save or share GPX"))
    }

    /** Copies the GPX to a place the user picked, for example Downloads. */
    fun export(track: Boolean, id: String, target: Uri) {
        ctx.contentResolver.openOutputStream(target, "wt")!!.bufferedWriter().use { gpx(track, id, it) }
    }
}
