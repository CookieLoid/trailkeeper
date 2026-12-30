package app.trailkeeper.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.LruCache
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.trailkeeper.BuildConfig
import app.trailkeeper.core.Area
import app.trailkeeper.core.Fix
import app.trailkeeper.core.GeoPoint
import app.trailkeeper.core.Hills
import app.trailkeeper.core.MapChoice
import app.trailkeeper.core.Overview
import app.trailkeeper.core.Spot
import app.trailkeeper.core.SpotIndex
import app.trailkeeper.core.SpotKind
import app.trailkeeper.core.Tile
import app.trailkeeper.core.Tiles
import app.trailkeeper.core.Waypoint
import app.trailkeeper.core.distanceM
import app.trailkeeper.data.InstalledMap
import app.trailkeeper.data.MapLayer
import app.trailkeeper.data.Drawn
import app.trailkeeper.data.OnlineMap
import app.trailkeeper.data.OwnMaps
import app.trailkeeper.data.Outdoors
import app.trailkeeper.data.Prefs
import app.trailkeeper.data.Relief
import app.trailkeeper.data.Slopes
import app.trailkeeper.track.Session
import kotlinx.coroutines.flow.MutableStateFlow
import org.mapsforge.core.graphics.Cap
import org.mapsforge.core.graphics.Canvas
import org.mapsforge.core.graphics.Join
import org.mapsforge.core.graphics.Style
import org.mapsforge.core.model.BoundingBox
import org.mapsforge.core.model.Dimension
import org.mapsforge.core.model.LatLong
import org.mapsforge.core.model.Point
import org.mapsforge.core.model.Rotation
import org.mapsforge.core.util.LatLongUtils
import org.mapsforge.core.util.MercatorProjection
import org.mapsforge.map.android.graphics.AndroidGraphicFactory
import org.mapsforge.map.android.util.AndroidUtil
import org.mapsforge.map.android.view.MapView
import org.mapsforge.map.layer.Layer
import org.mapsforge.map.layer.cache.InMemoryTileCache
import org.mapsforge.map.layer.cache.TileCache
import org.mapsforge.map.layer.cache.TwoLevelTileCache
import org.mapsforge.map.layer.hills.StandardClasyHillShading
import org.mapsforge.map.layer.hills.DemFolderFS
import org.mapsforge.map.layer.hills.HillsRenderConfig
import org.mapsforge.map.layer.hills.MemoryCachingHgtReaderTileSource
import org.mapsforge.map.layer.overlay.Polyline
import org.mapsforge.map.layer.renderer.TileRendererLayer
import org.mapsforge.map.reader.MapFile
import org.mapsforge.map.rendertheme.StreamRenderTheme
import org.mapsforge.map.rendertheme.XmlRenderThemeMenuCallback
import org.mapsforge.map.rendertheme.XmlRenderThemeStyleMenu
import org.mapsforge.map.rendertheme.ZipRenderTheme
import org.mapsforge.map.rendertheme.ZipXmlThemeResourceProvider
import org.mapsforge.map.view.InputListener
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipInputStream
import kotlin.concurrent.thread

/**
 * Owns the map view: installed maps, the hiking style, your route, your track and your position.
 * It is built once and stays when you open another page: building it again costs seconds of work each time.
 */
class MapSurface(private val ctx: Context) {
    var onTap: (GeoPoint) -> Unit = {}; var onHold: (GeoPoint) -> Unit = {}
    /** True while the map moves along with you. */
    var follow by mutableStateOf(true)
    private val main = Handler(Looper.getMainLooper())
    private val gf = AndroidGraphicFactory.INSTANCE
    private val dp = ctx.resources.displayMetrics.density
    val view = MapView(ctx)
    private var tiles: TileRendererLayer? = null
    private var cache: TileCache? = null
    private data class Look(val maps: List<InstalledMap>, val extras: Set<MapLayer>, val relief: Set<String>, val dark: Boolean)
    private var shown: Look? = null
    private var hills: HillsRenderConfig? = null
    private var trackId: String? = null
    private var world: TileRendererLayer? = null; private var worldCache: TileCache? = null
    private val camps = Camps(); private val far = Far()
    /** False when the middle of the screen has no downloaded map. */
    val detailShown = kotlinx.coroutines.flow.MutableStateFlow(true)
    private val routeEdge = line(0xCCFFFFFF.toInt(), 8f); private val route = line(0xFF1769E0.toInt(), 5f)
    private val track = line(0xFFD9480F.toInt(), 4f)
    private val planEdge = line(0xCCFFFFFF.toInt(), 8f); private val plan = line(0xFF8E24AA.toInt(), 5f); private val stops = Stops()
    private val spots = Spots(); private val me = Me()
    private var trackCount = 0
    private val web = Web()
    /** True while squares of the online map are on screen, which then needs its credit line. */
    val webShown = MutableStateFlow(false)
    /** True while you are zoomed out so far that only the overview shows. */
    val overview = MutableStateFlow(false)

    init {
        view.setBuiltInZoomControls(false); view.isClickable = true; view.mapScaleBar.isVisible = true
        view.mapScaleBar.marginVertical = (132 * dp).toInt(); view.mapScaleBar.marginHorizontal = (12 * dp).toInt()
        view.model.displayModel.setBackgroundColor(0xFFF8F8F8.toInt())
        view.setZoomLevelMin(2); view.setZoomLevelMax(CLOSEST)
        listOf(First(), far, web, camps, routeEdge, route, track, planEdge, plan, spots, stops, me).forEach { view.layerManager.layers.add(it) }
        view.addInputListener(object : InputListener { override fun onMoveEvent() { follow = false }; override fun onZoomEvent() {} })
        val v = Prefs.lastView
        view.setCenter(LatLong(v?.first ?: 50.2, v?.second ?: 5.6)); view.setZoomLevel((v?.third ?: 12).toByte())
        // Copying the world map out of the app the first time must not hold up the first screen.
        thread(isDaemon = true) { val w = Outdoors.world; main.post { addWorld(w) }; val o = Outdoors.overview; main.post { far.data = o; far.requestRedraw() } }
    }

    private val waiting = AtomicBoolean()
    /** Online squares arrive one by one. Drawing the map for a few at a time is enough. */
    private val arrived = { if (waiting.compareAndSet(false, true)) main.postDelayed({ waiting.set(false); web.requestRedraw() }, 150) }
    /** The map only reacts to new squares while its page is open. */
    fun visible(on: Boolean) { OnlineMap.onChange = if (on) arrived else null; Slopes.onChange = OnlineMap.onChange; if (on) web.requestRedraw() else save() }

    private fun line(color: Int, width: Float) = Polyline(gf.createPaint().apply {
        setColor(color); setStrokeWidth(width * dp); setStyle(Style.STROKE); setStrokeCap(Cap.ROUND); setStrokeJoin(Join.ROUND)
    }, gf)

    /** Plain land and sea for the whole planet, so there is always something around your own maps. */
    private fun addWorld(file: File) = runCatching {
        val c = AndroidUtil.createTileCache(ctx, "world", view.model.displayModel.tileSize, 1f, view.model.frameBufferModel.overdrawFactor, false)
        val l = object : TileRendererLayer(c, MapFile(file), view.model.mapViewPosition, false, false, false, gf) {
            /** No work for what is completely hidden under a better map. */
            override fun draw(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point, r: Rotation) { if (wanted(z)) super.draw(b, z, canvas, tl, r) }
        }
        l.setXmlRenderTheme(StreamRenderTheme("", ctx.assets.open("world.xml"))); view.layerManager.layers.add(1, l); world = l; worldCache = c
    }

    fun center() = view.model.mapViewPosition.center.let { GeoPoint(it.latitude, it.longitude) }
    fun showSpots(i: SpotIndex?, kinds: Set<SpotKind>) { camps.index = i; camps.kinds = kinds; camps.requestRedraw() }
    /** The place to sleep under your finger, if one is drawn there. */
    fun spotAt(p: GeoPoint): Spot? {
        val z = view.model.mapViewPosition.zoomLevel
        val reach = 22 * dp * MercatorProjection.calculateGroundResolution(p.lat, MercatorProjection.getMapSize(z, view.model.displayModel.tileSize))
        return camps.index?.near(p, reach, camps.kinds.filter { z >= camps.from(it) }.toSet())
    }

    /** Online pictures only get blurry when enlarged, so you can go closer in where you have your own map. */
    private fun limitZoom() {
        val max = if (detailShown.value) CLOSEST else Tiles.SHARPEST.toByte()
        if (view.model.mapViewPosition.zoomLevel > max) view.setZoomLevel(max)
        view.setZoomLevelMax(max)
    }
    /** True to draw downloaded maps over the online one wherever they reach. */
    fun ownFirst(on: Boolean) { if (web.ownFirst != on) { web.ownFirst = on; web.requestRedraw() } }

    fun showMaps(maps: List<InstalledMap>, extras: Set<MapLayer>, relief: Set<String>, dark: Boolean) {
        // The dark map swaps light and shadow, which would turn valleys into ridges.
        val look = Look(maps, extras, if (dark) emptySet() else relief, dark); if (look == shown) return
        val first = shown?.maps.isNullOrEmpty(); shown = look; web.maps = maps; web.requestRedraw()
        tiles?.let { view.layerManager.layers.remove(it); it.onDestroy() }; tiles = null
        cache?.destroy(); cache = null; hills?.interruptAndDestroy(); hills = null
        if (maps.isEmpty()) return
        // Drawing a hiking map is the heaviest thing this app does, so drawn squares are kept, also after closing the app.
        val size = view.model.displayModel.tileSize; val kind = if (dark) "tiles-dark-" else "tiles-light-"; val id = kind + Integer.toHexString(listOf(extras.map { it.name }.sorted(), size, BuildConfig.VERSION_CODE).hashCode())
        thread(isDaemon = true) {
            val base = ctx.externalCacheDir ?: ctx.cacheDir; val dir = File(base, id)
            base.listFiles { f -> f.name.startsWith("tiles") && f.name != id && !f.name.startsWith(if (dark) "tiles-light-" else "tiles-dark-") }?.forEach { it.deleteRecursively() }
            runCatching { Drawn.update(dir, maps.associate { m -> "${m.file.name} ${m.bytes} ${m.file.lastModified()}" to m.box.let { Area(it.minLatitude, it.minLongitude, it.maxLatitude, it.maxLongitude) } } + look.relief.associateWith { c -> Hills.corner(c).let { Area(it.lat, it.lon, it.lat + 1, it.lon + 1) } }) }
            val store = OwnMaps(maps); val saved = DiskTiles(dir, (dir.usableSpace / 20 / 160_000).toInt().coerceIn(100, Drawn.KEEP))
            main.post { if (shown === look) addMaps(look, store, saved, size, first) else { store.close(); saved.destroy() } }
        }
    }
    private fun addMaps(look: Look, store: OwnMaps, saved: DiskTiles, size: Int, first: Boolean) {
        val maps = look.maps; val extras = look.extras
        // Enough in memory for this zoom level and the ones next to it, if the phone has room.
        val least = AndroidUtil.getMinimumCacheSize(ctx, size, view.model.frameBufferModel.overdrawFactor, 1f); val room = (Runtime.getRuntime().maxMemory() / 12 / (2L * size * size)).toInt()
        val c = TwoLevelTileCache(InMemoryTileCache(room.coerceIn(least, maxOf(least, 40))), saved)
        val provider = ZipXmlThemeResourceProvider(ZipInputStream(ctx.assets.open("style.zip")))
        val theme = ZipRenderTheme("Elevate.xml", provider, object : XmlRenderThemeMenuCallback {
            override fun getCategories(menu: XmlRenderThemeStyleMenu): Set<String> {
                val style = menu.getLayer("elv-hiking") ?: menu.getLayer(menu.defaultValue)
                return HashSet(style.categories).apply { style.overlays.filter { l -> MapLayer.entries.find { l.id in it.ids }?.let { it in extras } ?: l.isEnabled }.forEach { addAll(it.categories) } }
            }
        })
        if (look.relief.isNotEmpty()) hills = HillsRenderConfig(MemoryCachingHgtReaderTileSource(DemFolderFS(Relief.dir), StandardClasyHillShading(), gf)).indexOnThread()
        val layer = object : TileRendererLayer(c, store, view.model.mapViewPosition, false, true, false, gf, hills) {
            private var at: Pair<BoundingBox, Int>? = null
            /** For measuring: how many squares on screen are not drawn yet. Turn on with adb shell setprop log.tag.TrailkeeperMap VERBOSE. */
            private fun missing(b: BoundingBox, z: Int): Int { var n = 0; each(b, z, 1.0) { if (!tileCache.containsKey(it)) n++ }; return n }
            /** Once the map rests, gets the next zoom levels ready, so zooming shows a finished map. On a trek only the level above, to spare the battery. */
            private val soon = Runnable {
                val (b, z) = at ?: return@Runnable; if (z < Overview.LAST || z > 17) return@Runnable
                if (!Session.state.value.active) ready(b, z + 1, 0.5)
                if (z > Overview.LAST + 1) ready(b, z - 1, 2.0)
                jobQueue.notifyWorkers()
            }
            private fun ready(b: BoundingBox, z: Int, times: Double) = each(b, z, times) { if (!tileCache.containsKey(it)) jobQueue.add(it) }
            private fun each(b: BoundingBox, z: Int, times: Double, use: (org.mapsforge.map.layer.renderer.RendererJob) -> Unit) {
                val m = b.centerPoint; val h = b.latitudeSpan / 2 * times; val w = b.longitudeSpan / 2 * times; val n = z.toByte()
                for (x in MercatorProjection.longitudeToTileX(m.longitude - w, n)..MercatorProjection.longitudeToTileX(m.longitude + w, n)) for (y in MercatorProjection.latitudeToTileY(m.latitude + h, n)..MercatorProjection.latitudeToTileY(m.latitude - h, n)) {
                    val t = Tile(z, x, y).area; if (!web.covers((t.south + t.north) / 2, (t.west + t.east) / 2)) continue
                    use(createJob(org.mapsforge.core.model.Tile(x, y, n, displayModel.tileSize)))
                }
            }
            /** Outside its own area this map is blank, so only its area is drawn and the world shows around it. */
            override fun draw(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point, r: Rotation) {
                main.removeCallbacks(soon); at = b to z.toInt(); main.postDelayed(soon, 350)
                if (web.showing != MapChoice.Show.OWN) return
                if (Log.isLoggable(TAG, Log.VERBOSE)) Log.v(TAG, "zoom $z missing ${missing(b, z.toInt())}")
                if (web.share > 0.999) { super.draw(b, z, canvas, tl, r); return }
                val c2 = AndroidGraphicFactory.getCanvas(canvas); val size = MercatorProjection.getMapSize(z, displayModel.tileSize); val area = Path()
                fun x(lon: Double) = (MercatorProjection.longitudeToPixelX(lon, size) - tl.x).toFloat()
                fun y(lat: Double) = (MercatorProjection.latitudeToPixelY(lat, size) - tl.y).toFloat()
                maps.forEach { m -> m.areas.forEach { a -> if (a.south < b.maxLatitude && a.north > b.minLatitude && a.west < b.maxLongitude && a.east > b.minLongitude) area.addRect(x(a.west) - 1, y(a.north) - 1, x(a.east) + 1, y(a.south) + 1, Path.Direction.CW) } }
                c2.save(); c2.clipPath(area); super.draw(b, z, canvas, tl, r); c2.restore()
            }
        }
        layer.setXmlRenderTheme(theme); view.layerManager.layers.add(if (world == null) 2 else 3, layer)
        cache = c; tiles = layer
        val here = view.model.mapViewPosition.center
        if (first && Prefs.lastView == null && maps.none { it.box.contains(here) }) view.setCenter(maps[0].box.centerPoint)
    }

    fun showRoute(points: List<GeoPoint>?, waypoints: List<Waypoint>, zoomTo: Boolean) {
        val l = points.orEmpty().map { LatLong(it.lat, it.lon) }
        routeEdge.setPoints(l); route.setPoints(l); spots.items = waypoints
        if (zoomTo && l.size > 1 && view.width > 0) {
            // Leaves room for the cards above and below.
            val box = BoundingBox(l); view.setCenter(box.centerPoint)
            view.setZoomLevel(minOf(16, LatLongUtils.zoomForBounds(Dimension(view.width * 4 / 5, view.height * 2 / 5), box, view.model.displayModel.tileSize).toInt()).toByte())
        }
        view.layerManager.redrawLayers()
    }
    fun showTrack(id: String?, total: Int, from: (Int) -> List<GeoPoint>) {
        if (id != trackId || total < trackCount) { track.clear(); trackCount = 0; trackId = id }
        val new = from(trackCount); if (new.isEmpty()) return
        trackCount += new.size; track.addPoints(new.map { LatLong(it.lat, it.lon) }); track.requestRedraw()
    }
    /** Keeps the scale bar clear of whatever covers the bottom left of the map, in pixels. */
    fun scaleBarAt(left: Int, bottom: Int) {
        val b = view.mapScaleBar; if (b.marginVertical == bottom && b.marginHorizontal == left) return
        b.marginVertical = bottom; b.marginHorizontal = left; b.redrawScaleBar(); view.repaint()
    }
    /** The numbered point under your finger. */
    fun stopAt(p: GeoPoint): Int? {
        val reach = 22 * dp * MercatorProjection.calculateGroundResolution(p.lat, MercatorProjection.getMapSize(view.model.mapViewPosition.zoomLevel, view.model.displayModel.tileSize))
        return stops.items.indices.map { it to distanceM(stops.items[it], p) }.filter { it.second <= reach }.minByOrNull { it.second }?.first
    }
    fun showPlan(line: List<GeoPoint>, points: List<GeoPoint>, picked: Int?) {
        val l = line.map { LatLong(it.lat, it.lon) }
        planEdge.setPoints(l); plan.setPoints(l); stops.items = points; stops.picked = picked; view.layerManager.redrawLayers()
    }
    fun showMe(f: Fix?, heading: Float?, stale: Boolean) {
        val old = me.fix; val pixel = if (f == null) 1.0 else MercatorProjection.calculateGroundResolution(f.lat, MercatorProjection.getMapSize(view.model.mapViewPosition.zoomLevel, view.model.displayModel.tileSize))
        // Standing still, GPS wobbles by less than you can see. Then nothing is drawn, which is what saves the battery.
        val same = heading == me.heading && stale == me.stale && if (f == null || old == null) f == old else distanceM(old.point, f.point) < maxOf(pixel, 0.5) && Math.abs(old.accuracy - f.accuracy) < maxOf(3f, old.accuracy / 4)
        val off = follow && f != null && distanceM(center(), f.point) >= pixel
        if (same && !off) return
        if (!same) { me.fix = f; me.heading = heading; me.stale = stale }
        if (off) view.setCenter(LatLong(f!!.lat, f.lon)) else me.requestRedraw()
    }
    fun zoom(by: Int) = view.model.mapViewPosition.zoom(by.toByte())
    fun closeUp() { follow = true; if (view.model.mapViewPosition.zoomLevel < 14) view.setZoomLevel(15) }

    /** Inverts brightness but keeps hues, so trails and water stay recognisable at night. */
    fun dark(on: Boolean) {
        if (!on) { view.setLayerType(View.LAYER_TYPE_NONE, null); return }
        val m = ColorMatrix(floatArrayOf(
            0.574f, -1.43f, -0.144f, 0f, 255f, -0.426f, -0.43f, -0.144f, 0f, 255f, -0.426f, -1.43f, 0.856f, 0f, 255f, 0f, 0f, 0f, 1f, 0f))
        view.setLayerType(View.LAYER_TYPE_HARDWARE, Paint().apply { colorFilter = ColorMatrixColorFilter(m) })
    }
    fun save() = view.model.mapViewPosition.let { Prefs.lastView = Triple(it.center.latitude, it.center.longitude, it.zoomLevel.toInt()) }
    fun destroy() { save(); OnlineMap.onChange = null; Slopes.onChange = null; main.removeCallbacksAndMessages(null); view.destroyAll(); hills?.interruptAndDestroy() }

    /** The online map, and the choice between it and your own maps for the whole screen. */
    private inner class Web : Layer() {
        @Volatile var maps: List<InstalledMap> = emptyList(); @Volatile var ownFirst = true
        /** OpenTopoMap is much more colourful than the downloaded maps. Softer, switching between the two is less of a jump. */
        private fun soft(colour: Float, strength: Float) = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            val up = (1 - strength) * 250
            colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(colour); postConcat(ColorMatrix(floatArrayOf(strength, 0f, 0f, 0f, up, 0f, strength, 0f, 0f, up, 0f, 0f, strength, 0f, up, 0f, 0f, 0f, 1f, 0f))) })
        }
        private val paint = soft(0.6f, 0.8f)
        private var parts: List<Triple<Bitmap, Rect?, RectF>> = emptyList()
        private var lastZoom: Byte = 0; private var zoomedAt = 0L
        private val choice = MapChoice(); private val look = Runnable { requestRedraw() }
        /** What the maps underneath go by. */
        @Volatile var showing = MapChoice.Show.OWN; @Volatile var needsBase = true
        private fun area(b: BoundingBox) = Area(b.minLatitude, b.minLongitude, b.maxLatitude, b.maxLongitude)
        fun covers(lat: Double, lon: Double) = maps.any { it.covers(lat, lon) }
        /** How much of the screen your own maps fill. Worked out once for each round of drawing. */
        @Volatile var share = 0.0

        /** Runs before any map is drawn, so all of them follow the same choice. */
        fun choose(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point) {
            val mid = b.centerPoint; val own = covers(mid.latitude, mid.longitude); if (own != detailShown.value) { detailShown.value = own; main.post { limitZoom() } }
            if (z <= Overview.LAST) { overview.value = true; lastZoom = z; showing = MapChoice.Show.OVERVIEW; needsBase = true; parts = emptyList(); webShown.value = false; main.removeCallbacks(look); OnlineMap.want(emptyMap()); return }
            val on = OnlineMap.online.value; val zoom = Tiles.zoomFor(z.toInt()); val middle = own
            val share = MapChoice.share(area(b), ::covers).also { share = it }; val size = MercatorProjection.getMapSize(z, displayModel.tileSize).toDouble() / (1 shl zoom)
            val want = LinkedHashMap<Tile, Boolean>(); val maybe = LinkedHashMap<Tile, Boolean>(); val quick = LinkedHashMap<Tile, Boolean>(); val found = ArrayList<Triple<Bitmap, Rect?, RectF>>(); var full = true
            // Your own map alone is enough: then nothing is fetched at all.
            if (share < 0.999 || (!ownFirst && on && z <= Tiles.SHARPEST)) for (t in Tiles.visible(zoom, tl.x, tl.y, canvas.width, canvas.height, size)) {
                val x = (t.x * size - tl.x).toFloat(); val y = (t.y * size - tl.y).toFloat(); val e = size.toFloat(); val to = RectF(x, y, x + e, y + e)
                val ready = OnlineMap.ready(t)
                if (ready != null) { found.add(Triple(ready, null, to)); continue }
                want[t] = on
                // Until it arrives, use what you saw just before: four smaller squares after zooming out, or part of a wider one.
                val small = if (Tiles.alike(t.z, t.z + 1)) t.children.map { OnlineMap.ready(it) } else emptyList()
                if (small.isNotEmpty() && small.all { it != null }) { small.forEachIndexed { i, s -> val sx = x + (i % 2) * e / 2; val sy = y + (i / 2) * e / 2; found.add(Triple(s!!, null, RectF(sx, sy, sx + e / 2, sy + e / 2))) }; continue }
                var p = t; var n = 1; var filled = false
                while (n <= 3 && p.z > 0 && Tiles.alike(t.z, p.z - 1)) {
                    p = p.parent; val wide = OnlineMap.ready(p)
                    if (wide != null) {
                        val part = wide.width shr n; val sx = (t.x and ((1 shl n) - 1)) * part; val sy = (t.y and ((1 shl n) - 1)) * part
                        found.add(Triple(wide, Rect(sx, sy, sx + part, sy + part), to)); filled = true; break
                    }
                    // The square one level wider covers four, so it fills the screen soonest. The sharp ones follow.
                    if (n == 1) quick[p] = on else maybe[p] = false; n++
                }
                if (!filled) full = false
            } else full = false
            quick.putAll(want); maybe.forEach { (t, f) -> quick.putIfAbsent(t, f) }; OnlineMap.want(quick)
            val now = SystemClock.elapsedRealtime()
            showing = choice.pick(share, middle, on, ownFirst, z > Tiles.SHARPEST, full, now)
            main.removeCallbacks(look); if (choice.checkAt > 0) main.postDelayed(look, choice.checkAt - now + 50)
            val web = showing == MapChoice.Show.ONLINE
            // After a zoom, the calm overview stays until the online map is there in one go. Only a slow connection gets to see it square by square.
            if (z != lastZoom) { lastZoom = z; zoomedAt = now }
            val early = web && !full && now - zoomedAt < MapChoice.PATIENCE_MS; if (early) main.postDelayed(look, zoomedAt + MapChoice.PATIENCE_MS - now + 50)
            parts = if (web && !early) found else emptyList(); needsBase = !web || !full; webShown.value = parts.isNotEmpty(); overview.value = web && parts.isEmpty()
        }
        override fun draw(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point, r: Rotation) {
            val c = AndroidGraphicFactory.getCanvas(canvas); parts.forEach { (p, from, to) -> c.drawBitmap(p, from, to, paint) }
        }
    }

    private inner class First : Layer() { override fun draw(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point, r: Rotation) = web.choose(b, z, canvas, tl) }

    private abstract inner class Dots : Layer() {
        fun pixel(lat: Double, lon: Double, z: Byte, tl: Point): Pair<Float, Float> {
            val size = MercatorProjection.getMapSize(z, displayModel.tileSize)
            return (MercatorProjection.longitudeToPixelX(lon, size) - tl.x).toFloat() to (MercatorProjection.latitudeToPixelY(lat, size) - tl.y).toFloat()
        }
    }
    private inner class Stops : Dots() {
        @Volatile var items: List<GeoPoint> = emptyList(); @Volatile var picked: Int? = null
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF8E24AA.toInt() }; private val hot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFD9480F.toInt() }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = -1; style = Paint.Style.STROKE; strokeWidth = 2 * dp }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = -1; textSize = 12 * dp; textAlign = Paint.Align.CENTER; isFakeBoldText = true }
        override fun onTap(at: LatLong, layerXY: Point?, tapXY: Point?): Boolean { onTap(GeoPoint(at.latitude, at.longitude)); return true }
        override fun onLongPress(at: LatLong, layerXY: Point?, tapXY: Point?): Boolean { onHold(GeoPoint(at.latitude, at.longitude)); return true }
        override fun draw(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point, r: Rotation) {
            val c = AndroidGraphicFactory.getCanvas(canvas)
            items.forEachIndexed { i, p ->
                val (x, y) = pixel(p.lat, p.lon, z, tl)
                val r = if (i == picked) 15 * dp else 11 * dp
                c.drawCircle(x, y, r, if (i == picked) hot else fill); c.drawCircle(x, y, r, ring); c.drawText("${i + 1}", x, y + 4.5f * dp, text)
            }
        }
    }
    private inner class Camps : Dots() {
        @Volatile var index: SpotIndex? = null; @Volatile var kinds: Set<SpotKind> = emptySet()
        private var found: Found? = null
        /** Zoomed out, thousands of dots would hide the map. */
        fun from(k: SpotKind) = if (k == SpotKind.BIVOUAC) 10 else 12
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG); private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = -1 }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = -1; style = Paint.Style.STROKE; strokeWidth = 1.5f * dp }
        private val shapes = SpotKind.entries.associateWith { shape(it) }
        private fun shape(k: SpotKind, x: Float = 0f, y: Float = 0f) = Path().apply {
            when (k) {
                SpotKind.BIVOUAC -> { moveTo(x, y - 6 * dp); lineTo(x + 7 * dp, y + 5 * dp); lineTo(x + 2 * dp, y + 5 * dp); lineTo(x, y + 1 * dp); lineTo(x - 2 * dp, y + 5 * dp); lineTo(x - 7 * dp, y + 5 * dp) }
                SpotKind.SHELTER -> { moveTo(x - 6 * dp, y - 5 * dp); lineTo(x + 6 * dp, y); lineTo(x + 6 * dp, y + 5 * dp); lineTo(x + 4 * dp, y + 5 * dp); lineTo(x + 4 * dp, y + 1 * dp); lineTo(x - 4 * dp, y - 2 * dp); lineTo(x - 4 * dp, y + 5 * dp); lineTo(x - 6 * dp, y + 5 * dp) }
                SpotKind.HUT -> { moveTo(x, y - 7 * dp); lineTo(x + 7 * dp, y); lineTo(x + 5 * dp, y); lineTo(x + 5 * dp, y + 5 * dp); lineTo(x - 5 * dp, y + 5 * dp); lineTo(x - 5 * dp, y); lineTo(x - 7 * dp, y) }
            }; close()
        }
        override fun draw(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point, r: Rotation) {
            val show = kinds.filter { z >= from(it) }.toSet(); if (show.isEmpty()) return
            val c = AndroidGraphicFactory.getCanvas(canvas); val i = index ?: return; val old = found
            // Searched a bit wider than the screen, so moving a little needs no new search among 80,000 places.
            val here = if (old != null && old.index === i && old.show == show && old.zoom == z && old.box.contains(b.minLatitude, b.minLongitude) && old.box.contains(b.maxLatitude, b.maxLongitude)) old else {
                val la = b.latitudeSpan / 3; val lo = b.longitudeSpan / 3
                val box = BoundingBox((b.minLatitude - la).coerceAtLeast(-85.0), (b.minLongitude - lo).coerceAtLeast(-180.0), (b.maxLatitude + la).coerceAtMost(85.0), (b.maxLongitude + lo).coerceAtMost(180.0))
                Found(i, show, z, box, i.find(box.minLatitude, box.minLongitude, box.maxLatitude, box.maxLongitude, show, 6000)).also { found = it }
            }
            for (s in here.spots) {
                if (!b.contains(s.point.lat, s.point.lon)) continue
                val (x, y) = pixel(s.point.lat, s.point.lon, z, tl)
                fill.color = when (s.kind) { SpotKind.BIVOUAC -> 0xFF1B7F3B.toInt(); SpotKind.SHELTER -> 0xFF00798C.toInt(); SpotKind.HUT -> 0xFF8A4B14.toInt() }
                if (z < 12) { c.drawCircle(x, y, 4 * dp, fill); c.drawCircle(x, y, 4 * dp, ring) }
                else { c.drawCircle(x, y, 11 * dp, fill); c.drawCircle(x, y, 11 * dp, ring); c.save(); c.translate(x, y); c.drawPath(shapes.getValue(s.kind), white); c.restore() }
            }
        }
    }
    private class Found(val index: SpotIndex, val show: Set<SpotKind>, val zoom: Byte, val box: BoundingBox, val spots: List<Spot>)
    /** The overview also fills in while your own map is still being drawn, which takes longest from 10 to 11. */
    private fun wanted(z: Byte) = web.needsBase && (z <= 11 || web.showing != MapChoice.Show.OWN || web.share < 0.999)

    /** Soft hills, borders, roads and towns on the plain world map. The only map when zoomed out, and the ground under yours at an edge. */
    private inner class Far : Dots() {
        @Volatile var data: Overview? = null
        private val sea = 0xFFC9E2F2.toInt()
        private fun stroke(c: Int, w: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c; style = Paint.Style.STROKE; strokeWidth = w * dp; strokeJoin = Paint.Join.BEVEL }
        private val paints = mapOf(Overview.Kind.LAKE to Paint(Paint.ANTI_ALIAS_FLAG).apply { color = sea }, Overview.Kind.RIVER to stroke(sea, 1f), Overview.Kind.ROAD to stroke(0xFFDAD2C7.toInt(), 1f),
            Overview.Kind.MAIN to stroke(0xFFE9C49C.toInt(), 1.7f), Overview.Kind.BORDER to stroke(0xFFA9A39C.toInt(), 1.1f))
        private val order = listOf(Overview.Kind.LAKE, Overview.Kind.RIVER, Overview.Kind.ROAD, Overview.Kind.MAIN, Overview.Kind.BORDER)
        private val town = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF4A5560.toInt(); textAlign = Paint.Align.CENTER }
        private val halo = Paint(town).apply { color = 0xE6FFFFFF.toInt(); style = Paint.Style.STROKE; strokeWidth = 3 * dp; strokeJoin = Paint.Join.ROUND }
        private val hill = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY) }
        private val pictures = object : LruCache<String, Bitmap>(8 shl 20) { override fun sizeOf(k: String, v: Bitmap) = v.byteCount }
        /** Null for flat land and open sea, which have no picture. */
        private fun picture(name: String): Bitmap? = pictures.get(name) ?: runCatching { ctx.assets.open("relief/$name.webp").use { BitmapFactory.decodeStream(it) } }.getOrNull()?.also { pictures.put(name, it) }
        private val known by lazy { ctx.assets.list("relief").orEmpty().toSet() }

        private var sharpAt = 0; private var askedAt = 0; private var askedSince = 0L; private val look = Runnable { requestRedraw() }
        /** Draws sharp mountains and says if it did. They appear together, and only on a slow connection one by one. */
        private fun sharp(c: android.graphics.Canvas, z: Int, tl: Point, w: Int, h: Int, world: Double): Boolean {
            if (z < Slopes.FROM) { sharpAt = 0; askedAt = 0; return false }
            val e = world / (1 shl z); val tiles = Tiles.visible(z, tl.x, tl.y, w, h, e); val now = SystemClock.elapsedRealtime(); val missing = tiles.filter { Slopes.ready(it) == null }
            if (askedAt != z) { askedAt = z; askedSince = now }
            Slopes.want(missing)
            // The level before this one is a good stand-in until then.
            val whole = missing.all { Slopes.ready(it.parent) != null }; if (missing.isEmpty()) sharpAt = z
            main.removeCallbacks(look); val left = askedSince + MapChoice.PATIENCE_MS - now
            if (!whole && sharpAt != z && left > 0) { main.postDelayed(look, left + 50); return false }
            for (t in tiles) {
                val l = (t.x * e - tl.x).toFloat(); val y = (t.y * e - tl.y).toFloat(); val to = RectF(l, y, l + e.toFloat(), y + e.toFloat()); val own = Slopes.ready(t)
                if (own != null) c.drawBitmap(own, null, to, hill)
                else Slopes.ready(t.parent)?.let { p -> val s = p.width / 2; val sx = (t.x and 1) * s; val sy = (t.y and 1) * s; c.drawBitmap(p, Rect(sx, sy, sx + s, sy + s), to, hill) }
            }
            return tiles.any { Slopes.ready(it) != null || Slopes.ready(it.parent) != null }
        }

        override fun draw(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point, r: Rotation) {
            if (!wanted(z)) return
            val c = AndroidGraphicFactory.getCanvas(canvas); val world = MercatorProjection.getMapSize(z, displayModel.tileSize).toDouble(); val w = canvas.width; val h = canvas.height
            if (shown?.dark != true && z <= Overview.LAST) {
                // From 8 on the picture in the app is only a grey blur. Then rather no mountains than those.
                if (!sharp(c, z.toInt(), tl, w, h, world) && z < 8) {
                    val (name, n) = if (z <= 3) "a" to 4 else "b" to 16; val e = world / n
                    for (y in maxOf(0, (tl.y / e).toInt())..minOf(n - 1, ((tl.y + h) / e).toInt())) for (x in maxOf(0, (tl.x / e).toInt())..minOf(n - 1, ((tl.x + w) / e).toInt())) {
                        val p = "${name}_${x}_$y"; if ("$p.webp" !in known) continue; val l = (x * e - tl.x).toFloat(); val t = (y * e - tl.y).toFloat()
                        picture(p)?.let { c.drawBitmap(it, null, RectF(l, t, l + e.toFloat(), t + e.toFloat()), hill) }
                    }
                }
            }
            // Closer in these lines are too rough to be of use.
            val d = data ?: return; if (z > 11) return
            val x0 = tl.x / world; val y0 = tl.y / world; val x1 = (tl.x + w) / world; val y1 = (tl.y + h) / world
            val near = d.shapes(z.toInt()).filter { Overview.shows(it.from, z.toInt()) && it.touches(x0, y0, x1, y1) }.groupBy { it.kind }
            for (k in order) {
                val path = Path()
                near[k]?.forEach { s ->
                    val p = s.points; var ax = (p[0] * world - tl.x).toFloat(); var ay = (p[1] * world - tl.y).toFloat(); var i = 2; var down = false; val whole = k == Overview.Kind.LAKE
                    if (whole) { path.moveTo(ax, ay); down = true }
                    // Long lines reach far outside the screen. Only the pieces on it are worth drawing.
                    while (i < p.size) {
                        val bx = (p[i] * world - tl.x).toFloat(); val by = (p[i + 1] * world - tl.y).toFloat()
                        if (whole || (maxOf(ax, bx) >= 0 && minOf(ax, bx) <= w && maxOf(ay, by) >= 0 && minOf(ay, by) <= h)) { if (!down) { path.moveTo(ax, ay); down = true }; path.lineTo(bx, by) } else down = false
                        ax = bx; ay = by; i += 2
                    }
                    if (whole) path.close()
                }
                c.drawPath(path, paints.getValue(k))
            }
            if (z > Overview.LAST) return
            val used = ArrayList<RectF>()
            fun label(p: Overview.Place, size: Float, bold: Boolean, dot: Boolean) {
                val x = (p.x * world - tl.x).toFloat(); val y = (p.y * world - tl.y).toFloat(); if (x < 0 || y < 0 || x > w || y > h) return
                town.textSize = size * dp; town.isFakeBoldText = bold; val half = town.measureText(p.name) / 2; val base = if (dot) y + (size + 4) * dp else y + size * dp / 3
                val box = RectF(x - half - 4 * dp, (if (dot) y - 4 * dp else base - size * dp), x + half + 4 * dp, base + 5 * dp); if (used.any { RectF.intersects(it, box) }) return
                used.add(box); halo.textSize = town.textSize; halo.isFakeBoldText = bold
                if (dot) { c.drawCircle(x, y, 3.4f * dp, halo.apply { style = Paint.Style.FILL }); halo.style = Paint.Style.STROKE; c.drawCircle(x, y, 2.2f * dp, town) }
                c.drawText(p.name, x, base, halo); c.drawText(p.name, x, base, town)
            }
            if (z in 3..6) d.countries.take(when { z <= 3 -> 40; z <= 4 -> 130; else -> 400 }).forEach { label(it, if (z <= 4) 12f else 14f, true, false) }
            if (z >= 5) d.towns.forEach { if (Overview.shows(it.from, z.toInt())) label(it, if (it.capital) 13f else 12f, it.capital, true) }
        }
    }
    private inner class Spots : Dots() {
        @Volatile var items: List<Waypoint> = emptyList()
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1769E0.toInt() }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = -1; style = Paint.Style.STROKE; strokeWidth = 2 * dp }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0B2E66.toInt(); textSize = 12 * dp; textAlign = Paint.Align.CENTER; isFakeBoldText = true }
        private val halo = Paint(text).apply { color = -1; style = Paint.Style.STROKE; strokeWidth = 3 * dp }
        override fun draw(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point, r: Rotation) {
            val c = AndroidGraphicFactory.getCanvas(canvas)
            for (w in items) {
                if (!b.contains(w.point.lat, w.point.lon)) continue
                val (x, y) = pixel(w.point.lat, w.point.lon, z, tl)
                c.drawCircle(x, y, 6 * dp, fill); c.drawCircle(x, y, 6 * dp, ring)
                if (z >= 13) { c.drawText(w.name, x, y - 11 * dp, halo); c.drawText(w.name, x, y - 11 * dp, text) }
            }
        }
    }
    private inner class Me : Dots() {
        @Volatile var fix: Fix? = null; @Volatile var heading: Float? = null; @Volatile var stale = true
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val arrow = Path().apply { moveTo(0f, -24 * dp); lineTo(-9 * dp, -8 * dp); lineTo(9 * dp, -8 * dp); close() }
        override fun draw(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point, r: Rotation) {
            val f = fix ?: return; val c = AndroidGraphicFactory.getCanvas(canvas); val (x, y) = pixel(f.lat, f.lon, z, tl)
            val main = if (stale) 0xFF7A7A7A.toInt() else 0xFFD9480F.toInt()
            val rad = (f.accuracy / MercatorProjection.calculateGroundResolution(f.lat, MercatorProjection.getMapSize(z, displayModel.tileSize))).toFloat()
            p.style = Paint.Style.FILL; p.color = main; p.alpha = 40; c.drawCircle(x, y, rad, p)
            heading?.takeIf { !stale }?.let { h ->
                c.save(); c.rotate(h, x, y); p.color = main; p.alpha = 255
                c.translate(x, y); c.drawPath(arrow, p); c.restore()
            }
            p.color = -1; c.drawCircle(x, y, 11 * dp, p); p.color = main; c.drawCircle(x, y, 8 * dp, p)
        }
    }
    private companion object { const val CLOSEST: Byte = 20; const val TAG = "TrailkeeperMap" }
}
