package app.trailkeeper.data

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import app.trailkeeper.core.StyleFilter
import app.trailkeeper.core.Tile
import org.mapsforge.core.graphics.TileBitmap
import org.mapsforge.map.android.graphics.AndroidGraphicFactory
import org.mapsforge.map.layer.cache.TileCache
import org.mapsforge.map.layer.hills.DemFolderFS
import org.mapsforge.map.layer.hills.HillsRenderConfig
import org.mapsforge.map.layer.hills.MemoryCachingHgtReaderTileSource
import org.mapsforge.map.layer.hills.StandardClasyHillShading
import org.mapsforge.map.layer.queue.Job
import org.mapsforge.map.layer.renderer.DatabaseRenderer
import org.mapsforge.map.layer.renderer.RendererJob
import org.mapsforge.map.model.DisplayModel
import org.mapsforge.map.model.common.Observer
import org.mapsforge.map.rendertheme.XmlRenderThemeMenuCallback
import org.mapsforge.map.rendertheme.XmlRenderThemeStyleMenu
import org.mapsforge.map.rendertheme.XmlRenderTheme
import org.mapsforge.map.rendertheme.ZipRenderTheme
import org.mapsforge.map.rendertheme.ZipXmlThemeResourceProvider
import org.mapsforge.map.rendertheme.rule.RenderThemeFuture
import java.io.Closeable
import java.util.zip.ZipInputStream
import org.mapsforge.core.model.Tile as MapTile

/** The map style with your choice of details and without the [hidden] symbols, for the screen and for paper. */
fun hikingTheme(ctx: Context, style: MapStyle, extras: Set<MapLayer>, hidden: Set<String>): XmlRenderTheme {
    val whole = wholeTheme(ctx, style, extras); if (hidden.isEmpty()) return whole
    return object : XmlRenderTheme by whole { override fun getRenderThemeAsStream() = StyleFilter.without(whole.renderThemeAsStream.use { it.readBytes() }.decodeToString(), hidden).byteInputStream() }
}
private fun wholeTheme(ctx: Context, style: MapStyle, extras: Set<MapLayer>): XmlRenderTheme = ZipRenderTheme(style.file, ZipXmlThemeResourceProvider(ZipInputStream(ctx.assets.open("style.zip"))), object : XmlRenderThemeMenuCallback {
    override fun getCategories(menu: XmlRenderThemeStyleMenu): Set<String> {
        val s = menu.getLayer("elv-hiking") ?: menu.getLayer(menu.defaultValue)
        return HashSet(s.categories).apply { s.overlays.filter { l -> MapLayer.entries.find { l.id in it.ids }?.let { it in extras } ?: l.isEnabled }.forEach { addAll(it.categories) } }
    }
})

/**
 * Draws map squares for a print or a Garmin map, apart from the map on the screen. [dots] is the width of a square in pixels, and [scale] how
 * many pixels go into one unit of the style, which sets the size of letters and lines on paper. [memory] is for drawn squares, in bytes.
 */
class MapPainter(ctx: Context, maps: List<InstalledMap>, style: MapStyle, extras: Set<MapLayer>, hidden: Set<String>, relief: Boolean, private val zoom: Int, private val dots: Int, scale: Float, memory: Int) : Closeable {
    private val gf = AndroidGraphicFactory.INSTANCE
    private val model = DisplayModel().apply { setFixedTileSize(dots); userScaleFactor = scale / DisplayModel.getDeviceScaleFactor() }
    private val store = OwnMaps(maps)
    private val hills = if (relief) HillsRenderConfig(MemoryCachingHgtReaderTileSource(DemFolderFS(Relief.dir), StandardClasyHillShading(), gf)).indexOnThread() else null
    private val theme = RenderThemeFuture(gf, hikingTheme(ctx, style, extras, hidden), model).apply { run() }
    private val seen = Seen(); private val renderer = DatabaseRenderer(store, gf, seen, null, true, false, hills)
    private val drawn = object : LruCache<Tile, Bitmap>(memory) { override fun sizeOf(k: Tile, v: Bitmap) = v.byteCount }

    /** Null where there is nothing to draw. Names that reach over the edge continue on the next square, as long as all squares come from the same painter. */
    fun square(t: Tile): Bitmap? = drawn.get(t) ?: run {
        val n = 1 shl zoom; if (t.x !in 0 until n || t.y !in 0 until n) return null
        val job = RendererJob(MapTile(t.x, t.y, zoom.toByte(), dots), store, theme, model, 1f, true, false)
        val b = renderer.executeJob(job) ?: return null; seen.put(job, b); AndroidGraphicFactory.getBitmap(b)?.also { drawn.put(t, it) }
    }
    override fun close() { drawn.evictAll(); theme.decrementRefCount(); hills?.interruptAndDestroy(); store.close() }

    /** The engine asks which neighbours are drawn already, to know where it still can put a name. */
    private class Seen : TileCache {
        private val known = HashSet<Long>()
        private fun key(j: Job) = j.tile.tileX.toLong() shl 32 or j.tile.tileY.toLong()
        override fun containsKey(j: Job) = key(j) in known
        override fun put(j: Job, b: TileBitmap) { known.add(key(j)) }
        override fun get(j: Job): TileBitmap? = null
        override fun getImmediately(j: Job): TileBitmap? = null
        override fun destroy() = known.clear()
        override fun purge() = known.clear()
        override fun getCapacity() = Int.MAX_VALUE
        override fun getCapacityFirstLevel() = Int.MAX_VALUE
        override fun setWorkingSet(s: MutableSet<Job>?) {}
        override fun addObserver(o: Observer?) {}
        override fun removeObserver(o: Observer?) {}
    }
}
