package app.trailkeeper.data

import android.content.Context
import app.trailkeeper.core.GeoPoint
import app.trailkeeper.core.Hills
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File
import java.io.FilterInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream
import kotlin.coroutines.coroutineContext

/**
 * Height data that gives your downloaded maps their hills and valleys. It is fetched by itself for the maps you have,
 * nearest first, and only while the app is open: nothing runs in the background.
 */
object Relief {
    enum class Phase { DONE, WORKING, WAITING, FULL, FAILED }
    data class State(val got: Int = 0, val want: Int = 0, val phase: Phase = Phase.DONE)
    const val CREDIT = "Relief: Terrain Tiles by Mapzen on AWS, with data from SRTM, GMTED2010 and 3DEP (courtesy of the U.S. Geological Survey), ETOPO1 (NOAA), EU-DEM (produced using Copernicus data and information funded by the European Union), ArcticDEM (DigitalGlobe, funded by the National Science Foundation), " +
        "© offene Daten Österreichs, © Kartverket, © Environment Agency, © Commonwealth of Australia (Geoscience Australia), INEGI, LINZ (Crown copyright) and the Open Government Licence – Canada."
    /** Enough for the whole Alps, but it keeps a map of half a continent from filling the phone. */
    private const val PER_MAP = 60
    lateinit var dir: File; private set
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var work: kotlinx.coroutines.Job? = null
    /** The squares the map may draw. It grows in steps, because every change means drawing the map again. */
    val ready = MutableStateFlow<Set<String>>(emptySet())
    val state = MutableStateFlow(State())

    fun init(c: Context) { val base = c.getExternalFilesDir(null) ?: c.filesDir; dir = File(base, "relief").apply { mkdirs() } }
    private fun have() = dir.listFiles().orEmpty().filter { it.extension == "hgt" && it.length() == Hills.BYTES }.map { it.nameWithoutExtension }.toSet()
    fun scan() { ready.value = have() }
    /** Leaves out squares where the map is empty. */
    private fun used(m: InstalledMap, cell: String) = Hills.corner(cell).let { c -> (0..10).any { i -> (0..10).any { j -> m.covers(c.lat + i * 0.099, c.lon + j * 0.099) } } }
    fun of(m: InstalledMap) = Hills.cells(m.box.minLatitude, m.box.minLongitude, m.box.maxLatitude, m.box.maxLongitude).filter { used(m, it) }.let { all -> if (all.size <= PER_MAP) all else Hills.nearestFirst(all, looking() ?: m.middle).take(PER_MAP) }
    private val InstalledMap.middle get() = GeoPoint(box.centerPoint.latitude, box.centerPoint.longitude)
    private fun looking() = Prefs.lastView?.let { GeoPoint(it.first, it.second) }

    fun start() {
        if (work?.isActive == true) return
        work = scope.launch {
            combine(Maps.installed, Prefs.options.map { it.relief }.distinctUntilChanged(), OnlineMap.bulk, Maps.ready) { maps, on, net, known -> if (known) Triple(maps, on, net) else null }.collectLatest { it?.let { (maps, on, net) -> fetchAll(maps, on, net) } }
        }
    }
    fun stop() { work?.cancel(); work = null }

    private suspend fun fetchAll(maps: List<InstalledMap>, on: Boolean, net: Boolean) {
        val want = maps.flatMap(::of).toSet(); val have = have().toMutableSet(); ready.value = have.toSet(); var failed = 0
        fun say(p: Phase) { state.value = State(want.count { it in have }, want.size, p) }
        while (true) {
            val todo = want - have
            if (!on || todo.isEmpty()) { ready.value = have.toSet(); say(Phase.DONE); return }
            if (!net) { say(Phase.WAITING); return }
            if (Maps.freeBytes() < 800L shl 20) { say(Phase.FULL); return }
            say(Phase.WORKING)
            val at = looking() ?: maps.first().middle; val cell = Hills.nearestFirst(todo, at).first()
            try { fetch(cell); have.add(cell); failed = 0; if (cell == Hills.at(at)) ready.value = have.toSet() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { coroutineContext.ensureActive(); if (++failed > 4) { ready.value = have.toSet(); say(Phase.FAILED); return }; delay(5_000L * failed) }
        }
    }

    private val open = object : java.util.LinkedHashMap<String, java.nio.ShortBuffer>(8, 0.75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, java.nio.ShortBuffer>) = size > 4 }
    /** The height of a place, from the squares on this phone. Null where there is none. */
    fun height(p: GeoPoint): Double? {
        val cell = Hills.at(p)
        val b = synchronized(open) { open[cell] ?: File(dir, "$cell.hgt").takeIf { it.length() == Hills.BYTES }?.let { f -> runCatching { java.io.RandomAccessFile(f, "r").use { it.channel.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, 0, Hills.BYTES).asShortBuffer() } }.getOrNull() }?.also { open[cell] = it } } ?: return null
        return Hills.height(b, p)
    }
    /** The squares a route needs for its heights and that are not on this phone. */
    fun missing(points: List<GeoPoint>) = points.map(Hills::at).distinct().filter { !File(dir, "$it.hgt").exists() }
    /** Gets heights for a route outside your maps, when you ask for it. */
    suspend fun get(cells: List<String>): Boolean = kotlinx.coroutines.withContext(Dispatchers.IO) { cells.all { c -> try { fetch(c); true } catch (e: CancellationException) { throw e } catch (e: Exception) { false } }.also { ready.value = have() } }

    private suspend fun fetch(cell: String) {
        val part = File(dir.parentFile, "relief-$cell.part")
        val job = coroutineContext; val con = URL(Hills.url(cell)).openConnection() as HttpURLConnection
        try {
            con.connectTimeout = 10_000; con.readTimeout = 15_000; con.setRequestProperty("User-Agent", "OfflineHikingMap/1.0 (Android)")
            check(con.responseCode == 200) { "no height data" }
            val watched = object : FilterInputStream(con.inputStream) { override fun read(b: ByteArray, o: Int, l: Int): Int { job.ensureActive(); return super.read(b, o, l) } }
            java.io.FileOutputStream(part).use { f -> val out = f.buffered(1 shl 16); GZIPInputStream(watched, 1 shl 16).buffered(1 shl 16).use { Hills.shrink(it, out) }; out.flush(); f.fd.sync() }
            check(part.length() == Hills.BYTES && part.renameTo(File(dir, "$cell.hgt")))
        } finally { con.disconnect(); part.delete() }
    }
    /** After a map is deleted, its relief goes too, unless another map still needs it. */
    fun tidy(left: List<InstalledMap>) { val keep = left.flatMap(::of).toSet(); dir.listFiles()?.forEach { if (it.nameWithoutExtension !in keep) it.delete() }; scan() }
}
