package app.trailkeeper.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.SystemClock
import android.util.LruCache
import app.trailkeeper.core.Tile
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.concurrent.thread

/**
 * The OpenTopoMap online map. Fetches only the squares on screen and keeps them for when there is no signal.
 * Their server is run by volunteers: never add bulk downloading here.
 */
object OnlineMap {
    const val CREDIT = "© OpenStreetMap contributors, SRTM. Map: OpenTopoMap (CC-BY-SA)"
    private const val LIMIT = 300L shl 20
    private const val FRESH_MS = 7 * 24 * 3_600_000L
    private lateinit var dir: File
    private lateinit var net: ConnectivityManager
    /** True when there is working internet that your settings allow. */
    val online = MutableStateFlow(false)
    /** True when the connection is fine for big downloads. */
    val bulk = MutableStateFlow(false)
    private var caps: NetworkCapabilities? = null
    /** Sized to the phone, so cheaper ones with little memory stay smooth too. */
    private val memory = object : LruCache<Tile, Bitmap>((Runtime.getRuntime().maxMemory() / 12).coerceIn(8L shl 20, 32L shl 20).toInt()) { override fun sizeOf(k: Tile, v: Bitmap) = v.byteCount }
    private val lock = Object()
    private val queue = LinkedHashMap<Tile, Boolean>()
    private val busy = HashSet<Tile>()
    private val retryAt = HashMap<Tile, Long>()
    private var pausedUntil = 0L
    private var saved = 0
    @Volatile var onChange: (() -> Unit)? = null

    fun init(c: Context) {
        dir = File(c.filesDir, "online").apply { mkdirs() }; net = c.getSystemService(ConnectivityManager::class.java)
    }
    private var workers = false

    private val watch = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(n: Network, k: NetworkCapabilities) { caps = k; check() }
        override fun onLost(n: Network) { caps = null; check() }
    }
    private var watching = false
    /** Watches the connection only while the app is on screen. */
    fun start() {
        // Not started for a recording that Android restarted by itself, as nobody is looking at a map then.
        if (!workers) { workers = true; repeat(2) { thread(isDaemon = true, name = "online-map") { work() } }; thread(isDaemon = true, priority = Thread.MIN_PRIORITY) { Thread.sleep(20_000); trim() } }
        if (!watching) { watching = true; net.registerDefaultNetworkCallback(watch) }; if (net.activeNetwork == null) { caps = null; check() }
    }
    fun stop() { if (watching) { watching = false; net.unregisterNetworkCallback(watch) }; synchronized(lock) { queue.clear() }; memory.evictAll() }

    /** Android 8 does not report roaming with the network's other properties. */
    @Suppress("DEPRECATION")
    private fun roaming(has: (Int) -> Boolean) = if (Build.VERSION.SDK_INT >= 28) !has(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING)
        else net.activeNetworkInfo?.isRoaming != false

    /** Call after a settings change too. */
    fun check() {
        val o = Prefs.options.value; val k = caps
        fun has(x: Int) = k?.hasCapability(x) == true
        val on = has(NetworkCapabilities.NET_CAPABILITY_VALIDATED) && when (o.onlineMap) {
            OnlineUse.OFF -> false
            OnlineUse.WIFI -> has(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            OnlineUse.ALWAYS -> o.onlineRoaming || !roaming(::has)
        }
        if (on && !online.value) synchronized(lock) { retryAt.clear(); pausedUntil = 0 }
        bulk.value = has(NetworkCapabilities.NET_CAPABILITY_VALIDATED) && (has(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) || (o.mobileDownloads && !roaming(::has)))
        online.value = on; onChange?.invoke()
    }

    fun ready(t: Tile): Bitmap? = memory.get(t)

    /** Replaces the wish list, so squares you already moved past are not fetched. True means it may be downloaded. */
    fun want(tiles: Map<Tile, Boolean>) = synchronized(lock) {
        val now = SystemClock.elapsedRealtime(); queue.clear()
        tiles.forEach { (t, fetch) -> if (t !in busy && (retryAt[t] ?: 0) <= now) queue[t] = fetch }
        if (queue.isNotEmpty()) lock.notifyAll()
    }

    private fun work() {
        while (true) {
            val (t, fetch) = synchronized(lock) {
                while (queue.isEmpty()) lock.wait()
                val e = queue.entries.first(); val p = e.key to e.value; queue.remove(p.first); busy.add(p.first); p
            }
            val changed = try { load(t, fetch) } catch (e: Exception) { false } catch (e: OutOfMemoryError) { memory.evictAll(); false }
            synchronized(lock) { busy.remove(t); if (!changed) retryAt[t] = SystemClock.elapsedRealtime() + if (online.value) 30_000 else 2_000 }
            if (changed) onChange?.invoke()
        }
    }

    private fun load(t: Tile, fetch: Boolean): Boolean {
        val f = File(dir, "${t.z}/${t.x}/${t.y}.png"); var shown = memory.get(t) != null
        if (!shown && f.exists()) { val b = decode(f.readBytes()); if (b != null) { memory.put(t, b); shown = true; onChange?.invoke() } else f.delete() }
        val old = f.exists() && System.currentTimeMillis() - f.lastModified() > FRESH_MS
        if (!fetch || !online.value || (f.exists() && !old) || synchronized(lock) { SystemClock.elapsedRealtime() < pausedUntil }) return shown
        val con = URL("https://${"abc"[(t.x + t.y) % 3]}.tile.opentopomap.org/${t.z}/${t.x}/${t.y}.png").openConnection() as HttpURLConnection
        try {
            con.connectTimeout = 8000; con.readTimeout = 12000; con.setRequestProperty("User-Agent", "OfflineHikingMap/1.0 (Android)")
            if (old) con.setRequestProperty("If-Modified-Since", SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).apply { timeZone = TimeZone.getTimeZone("GMT") }.format(Date(f.lastModified())))
            when (con.responseCode) {
                200 -> {
                    val bytes = con.inputStream.use { it.readBytes() }; val b = decode(bytes) ?: return shown
                    memory.put(t, b)
                    // Written aside first, so a crash never leaves half a picture. A full disk only costs the saved copy.
                    runCatching {
                        if (Maps.freeBytes() > 500L shl 20) {
                            f.parentFile!!.mkdirs(); val part = File(f.path + ".${Thread.currentThread().id}.part"); part.writeBytes(bytes); if (!part.renameTo(f)) part.delete()
                            if (synchronized(lock) { ++saved % 500 == 0 }) trim()
                        }
                    }
                    return true
                }
                304 -> f.setLastModified(System.currentTimeMillis())
                403, 429 -> pause(600_000)
                in 500..599 -> pause(30_000)
            }
        } catch (e: java.io.IOException) { pause(5_000) } finally { con.disconnect() }
        return shown
    }
    private fun pause(ms: Long) = synchronized(lock) { pausedUntil = SystemClock.elapsedRealtime() + ms }
    private fun decode(b: ByteArray): Bitmap? = BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 })

    private fun files() = dir.walkTopDown().filter { it.isFile }
    fun savedBytes() = files().sumOf { it.length() }
    fun clear() { dir.deleteRecursively(); dir.mkdirs(); memory.evictAll(); onChange?.invoke() }
    /** Drops the oldest squares once the saved map passes its limit. */
    private fun trim() {
        runCatching {
            class Kept(val f: File, val bytes: Long, val at: Long)
            val all = ArrayList<Kept>(); var size = 0L; val now = System.currentTimeMillis()
            for (f in files()) { val at = f.lastModified(); if (f.extension == "part" && now - at > 3_600_000) f.delete() else { val n = f.length(); size += n; all.add(Kept(f, n, at)) } }
            if (size <= LIMIT) return
            all.sortBy { it.at }
            for (k in all) { size -= k.bytes; k.f.delete(); if (size < LIMIT * 9 / 10) break }
        }
    }
}
