package app.trailkeeper.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.LruCache
import app.trailkeeper.core.Hills
import app.trailkeeper.core.Tile
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Sharp mountains for the last levels of the overview, where the picture inside the app gets blurry. Only the squares on screen are fetched,
 * from the same public source as the relief on your maps, and only when the online map is allowed. What you saw once stays for when you are offline.
 */
object Slopes {
    /** From this map zoom on. */
    const val FROM = 7
    private const val LIMIT = 60L shl 20
    private lateinit var dir: File
    private val memory = object : LruCache<Tile, Bitmap>(10 shl 20) { override fun sizeOf(k: Tile, v: Bitmap) = v.byteCount }
    private val lock = Object(); private var queue = emptyList<Tile>(); private val busy = HashSet<Tile>(); private val retryAt = HashMap<Tile, Long>(); private var workers = false
    @Volatile var onChange: (() -> Unit)? = null

    fun init(c: Context) { dir = File(c.filesDir, "slopes") }
    fun ready(t: Tile): Bitmap? = memory.get(t)
    /** Replaces the wish list, so squares you already moved past are not fetched. */
    fun want(tiles: List<Tile>) = synchronized(lock) {
        val now = SystemClock.elapsedRealtime(); queue = tiles.filter { it !in busy && (retryAt[it] ?: 0) <= now }; if (queue.isEmpty()) return@synchronized
        if (!workers) { workers = true; repeat(3) { thread(isDaemon = true, name = "slopes") { work() } }; thread(isDaemon = true, priority = Thread.MIN_PRIORITY) { trim() } }
        lock.notifyAll()
    }
    fun stop() { synchronized(lock) { queue = emptyList() }; memory.evictAll() }

    private fun work() {
        while (true) {
            val t = synchronized(lock) { while (queue.isEmpty()) lock.wait(); queue.first().also { queue = queue.drop(1); busy.add(it) } }
            val b = try { load(t) } catch (e: Exception) { null } catch (e: OutOfMemoryError) { memory.evictAll(); null }
            if (b != null) memory.put(t, b)
            synchronized(lock) { busy.remove(t); if (b == null) retryAt[t] = SystemClock.elapsedRealtime() + if (OnlineMap.online.value) 20_000 else 2_000 }
            if (b != null) onChange?.invoke()
        }
    }
    private fun load(t: Tile): Bitmap? {
        val f = File(dir, "${t.z}/${t.x}_${t.y}.jpg"); if (f.exists()) BitmapFactory.decodeFile(f.path)?.let { return it }
        if (!OnlineMap.online.value) return null
        val con = URL("https://s3.amazonaws.com/elevation-tiles-prod/normal/${t.z}/${t.x}/${t.y}.png").openConnection() as HttpURLConnection
        val raw = try {
            con.connectTimeout = 8000; con.readTimeout = 12000; con.setRequestProperty("User-Agent", "OfflineHikingMap/1.0 (Android)"); if (con.responseCode != 200) return null
            // The colours are directions and the transparency is height, so they must not be mixed.
            con.inputStream.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inPremultiplied = false }) } ?: return null
        } finally { con.disconnect() }
        val p = IntArray(raw.width * raw.height); raw.getPixels(p, 0, raw.width, 0, 0, raw.width, raw.height); Hills.shade(p, t.z)
        val b = Bitmap.createBitmap(p, raw.width, raw.height, Bitmap.Config.ARGB_8888); raw.recycle()
        runCatching {
            if (Maps.freeBytes() > 500L shl 20) { f.parentFile!!.mkdirs(); val part = File(f.path + ".${Thread.currentThread().id}.part"); part.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }; if (!part.renameTo(f)) part.delete() }
        }
        return b
    }
    /** Drops the oldest squares once there are too many. */
    private fun trim() {
        val all = dir.walkTopDown().filter { it.isFile }.sortedBy { it.lastModified() }.toList(); var size = all.sumOf { it.length() }
        for (f in all) { if (size <= LIMIT) return; size -= f.length(); f.delete() }
    }
}
