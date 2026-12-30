package app.trailkeeper.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.trailkeeper.BuildConfig
import app.trailkeeper.core.Area
import app.trailkeeper.core.Fix
import app.trailkeeper.core.GeoPoint
import app.trailkeeper.core.MapChoice
import app.trailkeeper.core.Spot
import app.trailkeeper.core.SpotIndex
import app.trailkeeper.core.SpotKind
import app.trailkeeper.core.Tile
import app.trailkeeper.core.Tiles
import app.trailkeeper.core.Waypoint
import app.trailkeeper.core.distanceM
import app.trailkeeper.data.InstalledMap
import app.trailkeeper.data.MapLayer
import app.trailkeeper.data.OnlineMap
import app.trailkeeper.data.Outdoors
import app.trailkeeper.data.Prefs
import app.trailkeeper.data.Relief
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
import org.mapsforge.map.datastore.MultiMapDataStore
import org.mapsforge.map.layer.Layer
import org.mapsforge.map.layer.cache.TileCache
import org.mapsforge.map.layer.hills.AdaptiveClasyHillShading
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
    private val camps = Camps(); private val names = Names()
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

    init {
        view.setBuiltInZoomControls(false); view.isClickable = true; view.mapScaleBar.isVisible = true
        view.mapScaleBar.marginVertical = (132 * dp).toInt(); view.mapScaleBar.marginHorizontal = (12 * dp).toInt()
        view.setZoomLevelMin(2); view.setZoomLevelMax(CLOSEST)
        listOf(First(), web, names, camps, routeEdge, route, track, planEdge, plan, spots, stops, me).forEach { view.layerManager.layers.add(it) }
        view.addInputListener(object : InputListener { override fun onMoveEvent() { follow = false }; override fun onZoomEvent() {} })
        val v = Prefs.lastView
        view.setCenter(LatLong(v?.first ?: 50.2, v?.second ?: 5.6)); view.setZoomLevel((v?.third ?: 12).toByte())
        // Copying the world map out of the app the first time must not hold up the first screen.
        thread(isDaemon = true) { val w = Outdoors.world; main.post { addWorld(w) } }
    }

    private val waiting = AtomicBoolean()
    /** Online squares arrive one by one. Drawing the map for a few at a time is enough. */
    private val arrived = { if (waiting.compareAndSet(false, true)) main.postDelayed({ waiting.set(false); web.requestRedraw() }, 150) }
    /** The map only reacts to new squares while its page is open. */
    fun visible(on: Boolean) { OnlineMap.onChange = if (on) arrived else null; if (on) web.requestRedraw() else save() }

    private fun line(color: Int, width: Float) = Polyline(gf.createPaint().apply {
        setColor(color); setStrokeWidth(width * dp); setStyle(Style.STROKE); setStrokeCap(Cap.ROUND); setStrokeJoin(Join.ROUND)
    }, gf)

    /** Plain land and sea for the whole planet, so there is always something around your own maps. */
    private fun addWorld(file: File) = runCatching {
        val c = AndroidUtil.createTileCache(ctx, "world", view.model.displayModel.tileSize, 1f, view.model.frameBufferModel.overdrawFactor, false)
        val l = object : TileRendererLayer(c, MapFile(file), view.model.mapViewPosition, false, false, false, gf) {
            /** No work for what is completely hidden under a better map. */
            override fun draw(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point, r: Rotation) { if (web.needsBase && !(web.showing == MapChoice.Show.OWN && web.share > 0.999)) super.draw(b, z, canvas, tl, r) }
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
        val store = MultiMapDataStore(MultiMapDataStore.DataPolicy.DEDUPLICATE)
        maps.forEach { m -> runCatching { store.addMapDataStore(MapFile(m.file), false, false) } }
        // Drawing a hiking map is the heaviest thing this app does, so drawn squares are kept, also after closing the app.
        // The name changes with anything that changes the picture, and older sets are thrown away.
        val size = view.model.displayModel.tileSize; val kind = if (dark) "tiles-dark-" else "tiles-light-"; val id = kind + Integer.toHexString(listOf(look.relief.sorted(), maps.map { listOf(it.file.name, it.bytes, it.file.lastModified()) }, extras.map { it.name }.sorted(), size, BuildConfig.VERSION_CODE).hashCode())
        ctx.externalCacheDir?.let { dir -> thread(isDaemon = true, priority = Thread.MIN_PRIORITY) { dir.listFiles { f -> f.name.startsWith("tiles") && f.name != id && !f.name.startsWith(if (dark) "tiles-light-" else "tiles-dark-") }?.forEach { it.deleteRecursively() } } }
        val c = AndroidUtil.createTileCache(ctx, id, size, 1f, view.model.frameBufferModel.overdrawFactor, true)
        val provider = ZipXmlThemeResourceProvider(ZipInputStream(ctx.assets.open("style.zip")))
        val theme = ZipRenderTheme("Elevate.xml", provider, object : XmlRenderThemeMenuCallback {
            override fun getCategories(menu: XmlRenderThemeStyleMenu): Set<String> {
                val style = menu.getLayer("elv-hiking") ?: menu.getLayer(menu.defaultValue)
                return HashSet(style.categories).apply { style.overlays.filter { l -> MapLayer.entries.find { l.id in it.ids }?.let { it in extras } ?: l.isEnabled }.forEach { addAll(it.categories) } }
            }
        })
        if (look.relief.isNotEmpty()) hills = HillsRenderConfig(MemoryCachingHgtReaderTileSource(DemFolderFS(Relief.dir), AdaptiveClasyHillShading(false), gf)).indexOnThread()
        val layer = object : TileRendererLayer(c, store, view.model.mapViewPosition, false, true, false, gf, hills) {
            /** Outside its own area this map is blank, so only its area is drawn and the world shows around it. */
            override fun draw(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point, r: Rotation) {
                if (web.showing != MapChoice.Show.OWN) return
                if (web.share > 0.999) { super.draw(b, z, canvas, tl, r); return }
                val c2 = AndroidGraphicFactory.getCanvas(canvas); val size = MercatorProjection.getMapSize(z, displayModel.tileSize); val area = Path()
                maps.forEach { m ->
                    area.addRect((MercatorProjection.longitudeToPixelX(m.box.minLongitude, size) - tl.x).toFloat(), (MercatorProjection.latitudeToPixelY(m.box.maxLatitude, size) - tl.y).toFloat(),
                        (MercatorProjection.longitudeToPixelX(m.box.maxLongitude, size) - tl.x).toFloat(), (MercatorProjection.latitudeToPixelY(m.box.minLatitude, size) - tl.y).toFloat(), Path.Direction.CW)
                }
                c2.save(); c2.clipPath(area); super.draw(b, z, canvas, tl, r); c2.restore()
            }
        }
        layer.setXmlRenderTheme(theme); view.layerManager.layers.add(if (world == null) 1 else 2, layer)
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
    fun destroy() { save(); OnlineMap.onChange = null; main.removeCallbacksAndMessages(null); view.destroyAll(); hills?.interruptAndDestroy() }

    /** The online map, and the choice between it and your own maps for the whole screen. */
    private inner class Web : Layer() {
        @Volatile var maps: List<InstalledMap> = emptyList(); @Volatile var ownFirst = true
        /** OpenTopoMap is much more colourful than the downloaded maps. Softer, switching between the two is less of a jump. */
        private fun soft(colour: Float, strength: Float) = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            val up = (1 - strength) * 250
            colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(colour); postConcat(ColorMatrix(floatArrayOf(strength, 0f, 0f, 0f, up, 0f, strength, 0f, 0f, up, 0f, 0f, strength, 0f, up, 0f, 0f, 0f, 1f, 0f))) })
        }
        private val near = soft(0.7f, 0.88f); /** The overview pictures are the most colourful ones. */ private val far = soft(0.55f, 0.7f)
        private var parts: List<Triple<Bitmap, Rect?, RectF>> = emptyList()
        private val choice = MapChoice(); private val look = Runnable { requestRedraw() }
        /** What the maps underneath go by. */
        @Volatile var showing = MapChoice.Show.OWN; @Volatile var needsBase = true
        private fun area(b: BoundingBox) = Area(b.minLatitude, b.minLongitude, b.maxLatitude, b.maxLongitude)
        fun covers(lat: Double, lon: Double) = maps.any { it.covers(lat, lon) }
        /** How much of the screen your own maps fill. Worked out once for each round of drawing. */
        @Volatile var share = 0.0

        /** Runs before any map is drawn, so all of them follow the same choice. */
        fun choose(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point) {
            val on = OnlineMap.online.value; val zoom = Tiles.zoomFor(z.toInt()); val middle = b.centerPoint.let { covers(it.latitude, it.longitude) }
            val share = MapChoice.share(area(b), ::covers).also { share = it }; val size = MercatorProjection.getMapSize(z, displayModel.tileSize).toDouble() / (1 shl zoom)
            val want = LinkedHashMap<Tile, Boolean>(); val maybe = LinkedHashMap<Tile, Boolean>(); val found = ArrayList<Triple<Bitmap, Rect?, RectF>>(); var full = true
            // Your own map alone is enough: then nothing is fetched at all.
            if (share < 0.999 || (!ownFirst && on && z <= Tiles.SHARPEST)) for (t in Tiles.visible(zoom, tl.x, tl.y, canvas.width, canvas.height, size)) {
                val x = (t.x * size - tl.x).toFloat(); val y = (t.y * size - tl.y).toFloat(); val e = size.toFloat(); val to = RectF(x, y, x + e, y + e)
                val own = OnlineMap.ready(t)
                if (own != null) { found.add(Triple(own, null, to)); continue }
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
                    maybe[p] = false; n++
                }
                if (!filled) full = false
            } else full = false
            maybe.forEach { (t, f) -> want.putIfAbsent(t, f) }; OnlineMap.want(want)
            val now = SystemClock.elapsedRealtime()
            showing = choice.pick(share, middle, on, ownFirst, z > Tiles.SHARPEST, full, now)
            main.removeCallbacks(look); if (choice.checkAt > 0) main.postDelayed(look, choice.checkAt - now + 50)
            val web = showing == MapChoice.Show.ONLINE
            parts = if (web) found else emptyList(); needsBase = !web || !full; webShown.value = parts.isNotEmpty()
        }
        override fun draw(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point, r: Rotation) {
            val c = AndroidGraphicFactory.getCanvas(canvas); val paint = if (Tiles.alike(Tiles.zoomFor(z.toInt()), 0)) far else near; parts.forEach { (p, from, to) -> c.drawBitmap(p, from, to, paint) }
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
    /** Country names for the plain world map. The online map has its own. */
    private inner class Names : Dots() {
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF3A4A43.toInt(); textSize = 13 * dp; textAlign = Paint.Align.CENTER; isFakeBoldText = true }
        private val halo = Paint(text).apply { color = -1; style = Paint.Style.STROKE; strokeWidth = 3 * dp }
        override fun draw(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point, r: Rotation) {
            val mid = b.centerPoint; val own = web.covers(mid.latitude, mid.longitude); if (own != detailShown.value) { detailShown.value = own; main.post { limitZoom() } }
            if (z > 7 || webShown.value) return
            val c = AndroidGraphicFactory.getCanvas(canvas); val used = ArrayList<RectF>()
            for (l in Outdoors.laws.all) {
                // A downloaded map writes its own country names.
                if (!b.contains(l.at.lat, l.at.lon) || web.covers(l.at.lat, l.at.lon)) continue
                val (x, y) = pixel(l.at.lat, l.at.lon, z, tl); val w = text.measureText(l.name) / 2; val box = RectF(x - w, y - 14 * dp, x + w, y + 4 * dp)
                if (used.any { RectF.intersects(it, box) }) continue
                used.add(box); c.drawText(l.name, x, y, halo); c.drawText(l.name, x, y, text)
            }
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
    private companion object { const val CLOSEST: Byte = 20 }
}
