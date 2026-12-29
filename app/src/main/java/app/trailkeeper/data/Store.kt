package app.trailkeeper.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.AtomicFile
import android.util.Xml
import androidx.core.content.FileProvider
import app.trailkeeper.core.GeoPoint
import app.trailkeeper.core.Gpx
import app.trailkeeper.core.GpxException
import app.trailkeeper.core.GpxIo
import app.trailkeeper.core.RouteFollower
import app.trailkeeper.core.Routing
import app.trailkeeper.core.TrackJournal
import app.trailkeeper.core.TrackStats
import kotlinx.coroutines.flow.MutableStateFlow
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.StringWriter
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

data class RouteInfo(val id: String, val name: String, val lengthM: Double, val ascentM: Double?, val descentM: Double?) {
    /** Without breaks. */
    fun walkMs(kmh: Int) = Routing.walkMs(lengthM, ascentM ?: 0.0, descentM ?: 0.0, kmh)
}
data class TrackInfo(val id: String, val name: String, val distanceM: Double, val ascentM: Double, val durationMs: Long)

/** Routes you imported and tracks you recorded, kept as plain files in the app's own storage. */
object Store {
    private lateinit var ctx: Context
    private lateinit var routesDir: File
    private lateinit var tracksDir: File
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

    @Synchronized
    fun refresh() {
        routes.value = routesDir.listFiles { f -> f.extension == "gpx" }.orEmpty().sortedByDescending { it.name }.mapNotNull { f ->
            runCatching { info(f) {
                val g = readGpx(f); val r = RouteFollower(g.points)
                RouteInfo(f.nameWithoutExtension, g.name ?: "Route", r.lengthM, r.ascentM, r.descentM)
            } }.getOrNull()
        }
        tracks.value = tracksDir.listFiles { f -> f.extension == "csv" }.orEmpty().sortedByDescending { it.name }
            .filter { it.nameWithoutExtension != Prefs.activeTrack }.map { f -> info(f) {
                val s = TrackStats(); TrackJournal.read(f).forEach { (p, a) -> s.add(p, a) }
                TrackInfo(f.nameWithoutExtension, trackName(f.nameWithoutExtension), s.distanceM, s.ascentM, (s.endMs ?: 0) - (s.startMs ?: 0))
            } }
    }

    private fun parser(): XmlPullParser = Xml.newPullParser().apply { setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true) }
    private fun readGpx(f: File): Gpx = f.inputStream().buffered().use { GpxIo.read(it, parser()) }
    fun route(id: String): Gpx? = runCatching { readGpx(File(routesDir, "$id.gpx")) }.getOrNull()

    fun importGpx(uri: Uri): RouteInfo {
        val stream = ctx.contentResolver.openInputStream(uri) ?: throw GpxException("Could not open that file.")
        val g = stream.buffered().use { GpxIo.read(it, parser()) }
        return saveRoute(g)
    }

    fun saveRoute(g: Gpx): RouteInfo {
        val id = System.currentTimeMillis().toString(); val name = g.name ?: "Imported route"
        val text = StringWriter().also { GpxIo.write(it, name, g.points, g.waypoints) }.toString()
        val file = AtomicFile(File(routesDir, "$id.gpx")); val out = file.startWrite()
        try { out.write(text.toByteArray()); file.finishWrite(out) } catch (e: Exception) { file.failWrite(out); throw e }
        // Read it back, so a route only counts as saved once it opens from storage.
        val back = readGpx(File(routesDir, "$id.gpx")); val r = RouteFollower(back.points)
        refresh()
        return RouteInfo(id, name, r.lengthM, r.ascentM, r.descentM)
    }

    fun deleteRoute(id: String) { File(routesDir, "$id.gpx").delete(); refresh() }

    fun trackFile(id: String) = File(tracksDir, "$id.csv")
    fun trackPoints(id: String): List<GeoPoint> = TrackJournal.read(trackFile(id)).filter { it.second <= 40 }.map { it.first }
    fun trackName(id: String): String = id.toLongOrNull()?.let {
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).format(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()))
    } ?: id
    fun deleteTrack(id: String) { trackFile(id).delete(); refresh() }

    fun shareTrack(id: String): Intent {
        val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
        val f = File(dir, "trek-$id.gpx")
        f.bufferedWriter().use { GpxIo.write(it, "Trek ${trackName(id)}", trackPoints(id)) }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
        return Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/gpx+xml")
            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Save or share GPX")
    }

    /** Copies the GPX to a place the user picked, for example Downloads. */
    fun exportTrack(id: String, target: Uri) {
        ctx.contentResolver.openOutputStream(target, "wt")!!.bufferedWriter().use { GpxIo.write(it, "Trek ${trackName(id)}", trackPoints(id)) }
    }
}
