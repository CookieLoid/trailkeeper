package app.trailkeeper.ui

import android.graphics.Bitmap
import org.mapsforge.core.graphics.TileBitmap
import org.mapsforge.map.android.graphics.AndroidGraphicFactory
import org.mapsforge.map.layer.cache.TileCache
import org.mapsforge.map.layer.queue.Job
import org.mapsforge.map.model.common.Observer
import java.io.File
import java.util.concurrent.Executors

/**
 * Drawn squares on the phone's storage. The map engine has one of these too, but it packs every square as PNG before showing it, which took a
 * third of all drawing time. Here a square is shown first, and stored as a quick JPEG by a thread of its own.
 */
class DiskTiles(private val dir: File, private val limit: Int) : TileCache {
    private val known = LinkedHashSet<String>(); private val waiting = HashMap<String, TileBitmap>()
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "map-store").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
    @Volatile private var open = true
    init { dir.walkTopDown().filter { it.extension == "tile" }.sortedBy { it.lastModified() }.forEach { known.add("${it.parentFile!!.parentFile!!.name}/${it.parentFile!!.name}/${it.nameWithoutExtension}") } }

    private fun key(j: Job) = "${j.tile.zoomLevel}/${j.tile.tileX}/${j.tile.tileY}"
    private fun file(k: String) = File(dir, "$k.tile")
    override fun containsKey(j: Job) = synchronized(this) { key(j).let { it in known || it in waiting } }
    override fun get(j: Job): TileBitmap? {
        val k = key(j)
        synchronized(this) { waiting[k]?.let { it.incrementRefCount(); return it }; if (k !in known) return null; known.remove(k); known.add(k) }
        val f = file(k)
        return try { f.inputStream().buffered(1 shl 15).use { AndroidGraphicFactory.INSTANCE.createTileBitmap(it, j.tile.tileSize, false) }.apply { timestamp = f.lastModified() } }
        catch (e: Exception) { synchronized(this) { known.remove(k) }; f.delete(); null }
    }
    override fun put(j: Job, b: TileBitmap) {
        val k = key(j); synchronized(this) { if (!open || k in waiting) return; b.incrementRefCount(); waiting[k] = b }
        writer.execute {
            // Written aside first, so a crash never leaves half a picture. A full disk only costs the saved copy.
            val f = file(k); val part = File(dir, "part"); val ok = open && runCatching {
                f.parentFile!!.mkdirs(); part.outputStream().buffered(1 shl 16).use { check(AndroidGraphicFactory.getBitmap(b).compress(Bitmap.CompressFormat.JPEG, 92, it)) }; check(part.renameTo(f))
            }.isSuccess
            val old = synchronized(this) { waiting.remove(k); if (ok) { known.remove(k); known.add(k) }; if (known.size > limit) known.take(known.size - limit).also { known.removeAll(it.toSet()) } else emptyList() }
            b.decrementRefCount(); old.forEach { file(it).delete() }
        }
    }
    override fun destroy() { open = false; writer.shutdown() }
    override fun purge() { synchronized(this) { known.clear() }; dir.walkTopDown().filter { it.extension == "tile" }.forEach { it.delete() } }
    override fun getCapacity() = limit
    override fun getCapacityFirstLevel() = limit
    override fun getImmediately(j: Job): TileBitmap? = get(j)
    override fun setWorkingSet(s: MutableSet<Job>?) {}
    override fun addObserver(o: Observer?) {}
    override fun removeObserver(o: Observer?) {}
}
