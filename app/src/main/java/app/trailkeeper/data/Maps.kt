package app.trailkeeper.data

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import app.trailkeeper.core.Area
import app.trailkeeper.core.GeoPoint
import app.trailkeeper.core.MapCatalog
import app.trailkeeper.core.MapCoverage
import app.trailkeeper.core.MapEntry
import app.trailkeeper.core.Routing
import app.trailkeeper.core.key
import app.trailkeeper.core.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.mapsforge.core.model.BoundingBox
import org.mapsforge.map.reader.MapFile
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

data class InstalledMap(val file: File, val box: BoundingBox) {
    val title get() = file.nameWithoutExtension.replace('_', ' ').replace('-', ' ')
    val bytes = file.length()
    /** The squares of trail data you need to plan routes anywhere on this map. */
    val trails: List<String> by lazy { areas.flatMap { a -> Routing.tiles(GeoPoint(a.south, a.west), GeoPoint(a.north, a.east), -0.02) }.distinct().sorted() }
    private val real = MapCoverage.read(file)
    /** The filled part of the map as rectangles, inside its box. */
    val areas: List<Area> by lazy { (real?.areas ?: listOf(Area(-90.0, -180.0, 90.0, 180.0))).map { Area(maxOf(it.south, box.minLatitude), maxOf(it.west, box.minLongitude), minOf(it.north, box.maxLatitude), minOf(it.east, box.maxLongitude)) } }
    /** True where this map has something to show, not just anywhere in its rectangle. */
    fun covers(p: GeoPoint) = covers(p.lat, p.lon)
    fun covers(lat: Double, lon: Double) = box.contains(lat, lon) && real?.has(lat, lon) != false
}

sealed interface Job {
    data class Downloading(val done: Long, val total: Long, val waiting: Boolean) : Job
    data class Unpacking(val percent: Int) : Job
    /** [why] is in English and translated where it is shown, as your language can change meanwhile. */
    class Failed(val why: String, vararg val args: Any) : Job { val text get() = tr(why, *args) }
}

object Maps {
    private lateinit var ctx: Context
    private lateinit var dir: File
    private lateinit var zips: File
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val unpackLock = Mutex()
    private lateinit var segments: File
    /** Routing data tiles on this phone, for example E5_N45. */
    val trails = MutableStateFlow<Map<String, Long>>(emptyMap())
    val segmentDir get() = segments
    /** False for the short moment at the start when it is not known yet which maps there are. */
    val ready = MutableStateFlow(false)
    val installed = MutableStateFlow<List<InstalledMap>>(emptyList())
    val jobs = MutableStateFlow<Map<String, Job>>(emptyMap())
    /** Names of maps that just became ready, for a message on whatever page you are. */
    val done = MutableSharedFlow<String>(extraBufferCapacity = 4)
    private val dm get() = ctx.getSystemService(DownloadManager::class.java)

    fun init(c: Context) {
        ctx = c.applicationContext
        val base = ctx.getExternalFilesDir(null) ?: ctx.filesDir
        dir = File(base, "maps").apply { mkdirs() }; zips = File(base, "downloads").apply { mkdirs() }; segments = File(base, "segments").apply { mkdirs() }
        // Opening map files takes a moment, so it never holds up the first screen.
        scope.launch { dir.listFiles { f -> f.name.endsWith(".part") }?.forEach { it.delete() }; Relief.scan(); refresh(); ready.value = true }
    }

    fun refresh() {
        trails.value = segments.listFiles { f -> f.extension == "rd5" }.orEmpty().sorted().associate { it.nameWithoutExtension to it.length() }
        installed.value = dir.listFiles { f -> f.extension == "map" }.orEmpty().sorted().mapNotNull { open(it) }
    }
    /** A map only counts as installed if its header really opens. */
    private fun open(f: File): InstalledMap? = runCatching {
        val m = MapFile(f); try { InstalledMap(f, m.boundingBox()) } finally { m.close() }
    }.getOrNull()

    suspend fun catalog(region: String): List<MapEntry> = withContext(Dispatchers.IO) {
        val con = URL("${MapCatalog.BASE}/$region/").openConnection() as HttpURLConnection
        con.connectTimeout = 15000; con.readTimeout = 20000
        try { MapCatalog.parse(region, con.inputStream.bufferedReader().readText()).ifEmpty { error("empty list") } } finally { con.disconnect() }
    }

    fun freeBytes() = dir.usableSpace

    fun download(e: MapEntry, allowMobile: Boolean) {
        if (Prefs.download(e.file) >= 0) return
        // The zip and the unpacked map are both on the phone for a moment.
        if (freeBytes() < e.bytes * 23 / 10) { set(e.file, Job.Failed(key("Not enough free space. This map needs about {0} MB while installing."), e.bytes * 23 / 10 shr 20)); return }
        File(zips, e.file).delete()
        val req = DownloadManager.Request(Uri.parse(e.url)).setTitle(tr("Map {0}", MapCatalog.local(e.title)))
            .setAllowedOverMetered(allowMobile).setAllowedOverRoaming(false)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            .setDestinationInExternalFilesDir(ctx, null, "downloads/${e.file}")
        Prefs.setMapDate(e.file, e.date)
        Prefs.setDownload(e.file, dm.enqueue(req)); set(e.file, Job.Downloading(0, e.bytes, true))
    }

    fun downloadTrails(tile: String, allowMobile: Boolean) {
        val file = "$tile.rd5"
        if (Prefs.download(file) >= 0) return
        if (freeBytes() < 700L shl 20) { set(file, Job.Failed(key("Not enough free space. Keep at least 700 MB free."))); return }
        File(zips, file).delete()
        val req = DownloadManager.Request(Uri.parse("https://brouter.de/brouter/segments4/$file")).setTitle(tr("Trail data {0}", tile))
            .setAllowedOverMetered(allowMobile).setAllowedOverRoaming(false)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            .setDestinationInExternalFilesDir(ctx, null, "downloads/$file")
        Prefs.setDownload(file, dm.enqueue(req)); set(file, Job.Downloading(0, 0, true))
    }
    private fun placeTrails(file: String, id: Long, expected: Long) {
        val from = File(zips, file)
        val ok = from.length() > 1000 && (expected <= 0 || from.length() == expected) && from.renameTo(File(segments, file))
        dm.remove(id); Prefs.setDownload(file, null)
        set(file, if (ok) null else Job.Failed(key("The trail data arrived incomplete. Please download it again."))); refresh()
    }
    fun deleteTrails(tile: String) { scope.launch { File(segments, "$tile.rd5").delete(); refresh() } }

    fun cancel(file: String) {
        val id = Prefs.download(file); if (id >= 0) dm.remove(id)
        Prefs.setDownload(file, null); set(file, null)
    }

    /** Called while the app is open, on every page, so a finished download is always installed. Android keeps downloading, and resuming, when it is closed. */
    fun poll() {
        for ((file, id) in Prefs.downloads()) {
            if (jobs.value[file] is Job.Unpacking) continue
            dm.query(DownloadManager.Query().setFilterById(id)).use { c ->
                if (!c.moveToFirst()) { Prefs.setDownload(file, null); set(file, Job.Failed(key("The download was cancelled."))); return@use }
                fun long(n: String) = c.getLong(c.getColumnIndexOrThrow(n))
                when (long(DownloadManager.COLUMN_STATUS).toInt()) {
                    DownloadManager.STATUS_SUCCESSFUL -> if (file.endsWith(".rd5")) placeTrails(file, id, long(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)) else unpack(file, id)
                    DownloadManager.STATUS_FAILED -> {
                        dm.remove(id); Prefs.setDownload(file, null); set(file, Job.Failed(key("The download failed. Please try again.")))
                    }
                    else -> set(file, Job.Downloading(long(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR), long(DownloadManager.COLUMN_TOTAL_SIZE_BYTES),
                        long(DownloadManager.COLUMN_STATUS).toInt() != DownloadManager.STATUS_RUNNING))
                }
            }
        }
    }

    private fun unpack(file: String, id: Long) {
        set(file, Job.Unpacking(0))
        scope.launch {
            unpackLock.lock()
            val part = File(dir, file.removeSuffix(".zip") + ".part")
            try {
                val zip = File(zips, file); val total = zip.length().coerceAtLeast(1); var found = false
                val counter = object : java.io.FilterInputStream(zip.inputStream().buffered(1 shl 17)) {
                    var n = 0L
                    override fun read(b: ByteArray, o: Int, l: Int) = super.read(b, o, l).also { if (it > 0) n += it }
                }
                ZipInputStream(counter).use { z ->
                    var e = z.nextEntry
                    while (e != null && !found) {
                        if (e.name.endsWith(".map", true)) {
                            java.io.FileOutputStream(part).use { out ->
                                val buf = ByteArray(1 shl 17); var last = -1
                                while (true) {
                                    val n = z.read(buf); if (n < 0) break // checks the zip's checksum at the end
                                    out.write(buf, 0, n)
                                    val pc = (counter.n * 100 / total).toInt().coerceAtMost(99)
                                    if (pc != last) { last = pc; set(file, Job.Unpacking(pc)) }
                                }
                                out.fd.sync()
                            }
                            found = true
                        } else e = z.nextEntry
                    }
                }
                check(found && open(part) != null) { "not a map" }
                val target = File(dir, file.removeSuffix(".zip") + ".map")
                check(part.renameTo(target)) { "rename failed" }
                dm.remove(id); Prefs.setDownload(file, null); set(file, null); refresh(); done.tryEmit(open(target)?.title ?: file)
            } catch (e: Exception) {
                part.delete(); dm.remove(id); Prefs.setDownload(file, null)
                set(file, Job.Failed(key("This map arrived damaged or could not be saved. Please download it again.")))
            } finally { unpackLock.unlock() }
        }
    }

    fun delete(m: InstalledMap) { scope.launch { m.file.delete(); refresh(); Relief.tidy(installed.value) } }
    private fun set(file: String, j: Job?) = synchronized(this) { jobs.value = if (j == null) jobs.value - file else jobs.value + (file to j) }
}
