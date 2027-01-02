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
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import app.trailkeeper.core.MarkKind
import app.trailkeeper.core.MarkIndex
import app.trailkeeper.core.Landmark
import app.trailkeeper.BuildConfig
import app.trailkeeper.core.Area
import app.trailkeeper.core.Edits
import app.trailkeeper.core.Fix
import app.trailkeeper.core.GeoPoint
import app.trailkeeper.core.Globe
import app.trailkeeper.core.Hills
import app.trailkeeper.core.MapChoice
import app.trailkeeper.core.Overview
import app.trailkeeper.core.Plan
import app.trailkeeper.core.Search
import app.trailkeeper.core.Spot
import app.trailkeeper.core.Tapped
import app.trailkeeper.core.SpotIndex
import app.trailkeeper.core.SpotKind
import app.trailkeeper.core.Tall
import app.trailkeeper.core.TallIndex
import app.trailkeeper.core.Tile
import app.trailkeeper.core.Tiles
import app.trailkeeper.core.Utm
import app.trailkeeper.core.Waypoint
import app.trailkeeper.core.distanceM
import app.trailkeeper.data.InstalledMap
import app.trailkeeper.data.MapLayer
import app.trailkeeper.data.MapStyle
import app.trailkeeper.data.Drawn
import app.trailkeeper.data.OnlineMap
import app.trailkeeper.data.OwnMaps
import app.trailkeeper.data.Outdoors
import app.trailkeeper.data.Prefs
import app.trailkeeper.data.Relief
import app.trailkeeper.data.Slopes
import app.trailkeeper.data.TallPen
import app.trailkeeper.data.WhatIs
import app.trailkeeper.data.hikingTheme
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
import org.mapsforge.core.model.MapPosition
import org.mapsforge.core.util.Parameters
import org.mapsforge.map.util.MapViewProjection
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
import org.mapsforge.map.view.InputListener
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.roundToInt
import kotlin.math.hypot

/** What you hold while drawing a route: one of its points, or a stretch that you bend into a new point. */
sealed interface Grab { data class Stop(val i: Int) : Grab; data class Bend(val leg: Int) : Grab }
/** A point on its way to a new place, in pixels on the map. [ends] are the points it stays connected to. */
data class Drag(val at: Offset, val ends: List<Offset>)
/** What your fingers ask for while you draw a route. */
class PlanHands(val tap: (GeoPoint) -> Unit, val pick: (Int) -> Unit, val drop: (Grab, GeoPoint) -> Unit, /** The last tap turned out to be the start of a double tap, to zoom. */ val zoomed: () -> Unit)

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
    /** Gives places across the date line too, where the map library sees the end of the world. */
    private class RoundMap(ctx: Context) : MapView(ctx) {
        private var round: MapViewProjection? = null
        override fun getMapViewProjection(): MapViewProjection = round ?: object : MapViewProjection(this) {
            /** Past the date line this goes on beyond 180, so zooming around that place keeps it under your fingers. */
            override fun fromPixels(x: Double, y: Double): LatLong? {
                super.fromPixels(x, y)?.let { return it }
                val at = model.frameBufferModel.mapPosition ?: return null; val world = MercatorProjection.getMapSize(at.zoomLevel, model.displayModel.tileSize).toDouble()
                super.fromPixels(x - world, y)?.let { return LatLong(it.latitude, it.longitude + 360) }; return super.fromPixels(x + world, y)?.let { LatLong(it.latitude, it.longitude - 360) }
            }
            override fun toPixels(p: LatLong?): Point? = super.toPixels(p?.let { LatLong(it.latitude, Globe.near(it.longitude, model.mapViewPosition.center.longitude)) })
        }.also { round = it }
    }
    val view: MapView = run { Parameters.VALIDATE_COORDINATES = false; RoundMap(ctx) }
    private val position get() = view.model.mapViewPosition
    /**
     * The map library stops at the date line. There the middle of the map steps to the other side of the world, which looks exactly the same.
     * What is drawn already moves along, or you would see an empty map for a moment.
     */
    private fun seam() {
        val at = position.center; val drawn = view.model.frameBufferModel; val f = drawn.mapPosition; val lon = at.longitude
        position.pivot?.let { p -> val l = Globe.near(p.longitude, lon); if (l != p.longitude) position.pivot = LatLong(p.latitude, l) }
        if (f != null) { val l = Globe.near(f.latLong.longitude, lon); if (l != f.latLong.longitude) drawn.mapPosition = MapPosition(LatLong(f.latLong.latitude, l), f.zoom, f.rotation) }
    }
    private fun turn() {
        val at = position.center; if (Math.abs(at.longitude) < 180) { seam(); return }
        val pixel = 360.0 / MercatorProjection.getMapSize(position.zoomLevel, view.model.displayModel.tileSize)
        view.setCenter(LatLong(at.latitude, if (at.longitude > 0) -180 + pixel else 180 - pixel))
    }
    /** Runs [use] for each copy of the world on screen, as if that were the only one. Away from the date line that is once, with what the map library gave. */
    private inline fun around(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point, wide: Boolean = false, use: (BoundingBox, Point) -> Unit) {
        val world = MercatorProjection.getMapSize(z, view.model.displayModel.tileSize).toDouble(); var copies = Globe.copies(tl.x, canvas.width, world)
        if (wide) copies = copies.first - 1..copies.last + 1 else if (copies == 0..0) { use(b, tl); return }
        for (k in copies) {
            val left = tl.x - k * world; var west = left / world * 360 - 180; var east = (left + canvas.width) / world * 360 - 180
            if (!wide) { west = maxOf(west, -180.0); east = minOf(east, 180.0); if (west >= east) continue }
            use(BoundingBox(b.minLatitude, west, b.maxLatitude, east), Point(left, tl.y))
        }
    }
    /** For a whole map. Each copy only touches its own part, as the map library first wipes everything it can reach. */
    private inline fun aroundTiles(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point, use: (BoundingBox, Point) -> Unit) {
        val world = MercatorProjection.getMapSize(z, view.model.displayModel.tileSize).toDouble(); if (Globe.copies(tl.x, canvas.width, world) == 0..0) { use(b, tl); return }
        val c = AndroidGraphicFactory.getCanvas(canvas)
        around(b, z, canvas, tl) { b2, t2 -> c.save(); c.clipRect(Math.round(-t2.x).toFloat(), 0f, Math.round(world - t2.x).toFloat(), canvas.height.toFloat()); use(b2, t2); c.restore() }
    }
    private var tiles: TileRendererLayer? = null
    private var cache: TileCache? = null
    private data class Look(val maps: List<InstalledMap>, val extras: Set<MapLayer>, val hidden: Set<String>, val relief: Set<String>, val dark: Boolean, val style: MapStyle)
    private var drawn: Look? = null
    private var hills: HillsRenderConfig? = null
    private var trackId: String? = null
    private var world: TileRendererLayer? = null; private var worldCache: TileCache? = null
    private val camps = Camps(); private val far = Far(); private val grid = Grid(); private val frames = Frames()
    /** False when the middle of the screen has no downloaded map. */
    val detailShown = kotlinx.coroutines.flow.MutableStateFlow(true)
    private val routeEdge = line(0xCCFFFFFF.toInt(), 8f); private val route = line(0xFF1769E0.toInt(), 5f)
    private val track = line(0xFFD9480F.toInt(), 4f)
    private val plan = PlanLine(); private val stops = Stops(); private val mark = Mark()
    private val spots = Spots(); private val me = Me(); private val towers = Towers(); private val marks = Marks()
    /** Set while you draw a route. Then the map places points the moment you lift your finger, and lets you drag them. */
    var hands: PlanHands? = null
    var drag by mutableStateOf<Drag?>(null); private set
    /** What the card below the map is about. */
    var shown by mutableStateOf<Shown?>(null)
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
        listOf(First(), far, web, grid, marks, towers, camps, routeEdge, route, track, plan, spots, stops, mark, me, frames).forEach { view.layerManager.layers.add(it) }
        view.addInputListener(object : InputListener { override fun onMoveEvent() { follow = false }; override fun onZoomEvent() {} })
        view.setOnTouchListener(PlanTouch())
        position.addObserver { turn() }; view.model.frameBufferModel.addObserver { seam() }
        val v = Prefs.lastView
        view.setCenter(LatLong(v?.first ?: 50.2, v?.second ?: 5.6)); view.setZoomLevel((v?.third ?: 12).toByte())
        // Copying the world map out of the app the first time must not hold up the first screen.
        thread(isDaemon = true) { val w = Outdoors.world; main.post { if (!gone) addWorld(w) }; val o = Outdoors.overview; main.post { far.data = o; far.requestRedraw() } }
    }

    private val waiting = AtomicBoolean()
    /** Online squares arrive one by one. Drawing the map for a few at a time is enough. */
    private val arrived = { if (waiting.compareAndSet(false, true)) main.postDelayed({ waiting.set(false); web.requestRedraw() }, 150) }
    /** The map only reacts to new squares while its page is open. */
    fun visible(on: Boolean) { OnlineMap.onChange = if (on) arrived else null; Slopes.onChange = OnlineMap.onChange; if (on) web.requestRedraw() else save() }

    /** A line that can go over the date line. */
    private inner class Line(pen: org.mapsforge.core.graphics.Paint) : Polyline(pen, gf) {
        private var last: Double? = null; @Volatile private var wide = false
        fun add(p: List<GeoPoint>) { if (p.isEmpty()) return; val l = Globe.along(p, last); last = l.last(); if (l.any(Globe::crosses)) wide = true; addPoints(p.mapIndexed { i, q -> LatLong(q.lat, l[i]) }) }
        fun put(p: List<GeoPoint>) { last = null; wide = false; clear(); add(p) }
        override fun draw(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point, r: Rotation) = around(b, z, canvas, tl, wide) { b2, t2 -> super.draw(b2, z, canvas, t2, r) }
    }
    private fun line(color: Int, width: Float) = Line(gf.createPaint().apply {
        setColor(color); setStrokeWidth(width * dp); setStyle(Style.STROKE); setStrokeCap(Cap.ROUND); setStrokeJoin(Join.ROUND)
    })

    private var style = Prefs.options.value.style
    /** The world around your maps takes the colours of the style you chose. */
    private fun worldStyle(s: MapStyle) {
        if (s == style) return; style = s; far.landmarks = s == MapStyle.LANDMARKS
        world?.let { w -> worldCache?.purge(); runCatching { w.setXmlRenderTheme(StreamRenderTheme("", ctx.assets.open(s.world))) } }; far.requestRedraw()
    }
    /** Plain land and sea for the whole planet, so there is always something around your own maps. */
    private fun addWorld(file: File) = runCatching {
        val c = AndroidUtil.createTileCache(ctx, "world", view.model.displayModel.tileSize, 1f, view.model.frameBufferModel.overdrawFactor, false)
        val l = object : TileRendererLayer(c, MapFile(file), view.model.mapViewPosition, false, false, false, gf) {
            /** No work for what is completely hidden under a better map. */
            override fun draw(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point, r: Rotation) { if (wanted(z)) aroundTiles(b, z, canvas, tl) { b2, t2 -> super.draw(b2, z, canvas, t2, r) } }
        }
        l.setXmlRenderTheme(StreamRenderTheme("", ctx.assets.open(style.world))); view.layerManager.layers.add(1, l); world = l; worldCache = c
    }

    fun center() = view.model.mapViewPosition.center.let { GeoPoint(it.latitude, it.longitude) }
    fun showSpots(i: SpotIndex?, kinds: Set<SpotKind>) { camps.index = i; camps.kinds = kinds; camps.requestRedraw() }
    private var own: OwnMaps? = null; private val asks = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "what-is").apply { isDaemon = true } }
    /** Looks up the symbol or trail under your finger, if your own map is showing. The answer comes on the main thread. */
    fun whatIs(p: GeoPoint, answer: (Tapped?) -> Unit) {
        val z = view.model.mapViewPosition.zoomLevel.toInt(); val maps = own; val look = drawn; if (maps == null || look == null || web.showing != MapChoice.Show.OWN || z < 12) { answer(null); return }
        val reach = 24 * dp * MercatorProjection.calculateGroundResolution(p.lat, MercatorProjection.getMapSize(z.toByte(), view.model.displayModel.tileSize))
        // The map can be replaced while this reads. Then there is simply no answer.
        asks.execute {
            val from = SystemClock.elapsedRealtime(); val t = runCatching { WhatIs.at(maps, p, z, reach, look.extras, look.hidden, look.style) }.getOrNull()
            if (Log.isLoggable(TAG, Log.VERBOSE)) Log.v(TAG, "tap at zoom $z took ${SystemClock.elapsedRealtime() - from} ms"); main.post { answer(t) }
        }
    }
    /** The place to sleep under your finger, if one is drawn there. */
    fun spotAt(p: GeoPoint): Spot? {
        val z = view.model.mapViewPosition.zoomLevel
        val reach = 22 * dp * MercatorProjection.calculateGroundResolution(p.lat, MercatorProjection.getMapSize(z, view.model.displayModel.tileSize))
        return camps.index?.near(p, reach, camps.kinds.filter { z >= camps.from(it) }.toSet())
    }

    /** The mast or tower under your finger, if one is drawn there. */
    fun towerAt(p: GeoPoint): Tall? {
        val z = position.zoomLevel; if (!towers.on || z < Tall.FIRST) return null; val size = MercatorProjection.getMapSize(z, view.model.displayModel.tileSize); val reach = 20 * dp * MercatorProjection.calculateGroundResolution(p.lat, size)
        val la = reach / 111_000; val lo = la / Math.cos(Math.toRadians(p.lat)).coerceAtLeast(0.05)
        return towers.index?.find(p.lat - la, p.lon - lo, p.lat + la, p.lon + lo, z.toInt())?.filter { it.kind.symbol !in towers.hidden && distanceM(it.point, p) <= reach }?.minByOrNull { distanceM(it.point, p) }
    }
    /** The landmark under your finger on the online map. */
    fun markAt(p: GeoPoint): Landmark? {
        val z = position.zoomLevel; if (!marks.shows(z)) return null; val reach = 20 * dp * MercatorProjection.calculateGroundResolution(p.lat, MercatorProjection.getMapSize(z, view.model.displayModel.tileSize))
        return marks.drawn.filter { distanceM(it.point, p) <= reach }.minByOrNull { distanceM(it.point, p) }
    }
    fun showMarks(on: Boolean, hidden: Set<String>) { marks.kinds = if (on) MarkKind.entries.filter { it.symbol !in hidden } else emptyList(); marks.forget(); marks.requestRedraw() }
    fun showTowers(i: TallIndex?, on: Boolean, hidden: Set<String>) { towers.index = i; towers.on = on; towers.hidden = hidden; towers.requestRedraw() }

    /** Online pictures only get blurry when enlarged, so you can go closer in where you have your own map. */
    private fun limitZoom() {
        val max = if (detailShown.value) CLOSEST else Tiles.SHARPEST.toByte()
        if (view.model.mapViewPosition.zoomLevel > max) view.setZoomLevel(max)
        view.setZoomLevelMax(max)
    }
    /** True to draw downloaded maps over the online one wherever they reach. */
    fun ownFirst(on: Boolean) { if (web.ownFirst != on) { web.ownFirst = on; web.requestRedraw() } }

    fun showMaps(maps: List<InstalledMap>, extras: Set<MapLayer>, hidden: Set<String>, relief: Set<String>, dark: Boolean, style: MapStyle) {
        worldStyle(style)
        // The dark map swaps light and shadow, which would turn valleys into ridges.
        val look = Look(maps, extras, hidden, if (dark) emptySet() else relief, dark, style); if (look == drawn) return
        val first = drawn?.maps.isNullOrEmpty(); drawn = look; web.maps = maps; web.requestRedraw()
        tiles?.let { view.layerManager.layers.remove(it); it.onDestroy() }; tiles = null
        own = null; cache?.destroy(); cache = null; hills?.interruptAndDestroy(); hills = null
        if (maps.isEmpty()) return
        // Drawing a hiking map is the heaviest thing this app does, so drawn squares are kept, also after closing the app.
        val size = view.model.displayModel.tileSize; val kind = "tiles-${if (dark) "dark" else "light"}-${style.name.lowercase()}-"; val kinds = listOf("dark", "light").flatMap { d -> MapStyle.entries.map { "tiles-$d-${it.name.lowercase()}-" } }; val id = kind + Integer.toHexString(listOf(extras.map { it.name }.sorted(), hidden.sorted(), size, BuildConfig.VERSION_CODE).hashCode())
        thread(isDaemon = true) {
            val base = ctx.externalCacheDir ?: ctx.cacheDir; val dir = File(base, id)
            base.listFiles { f -> f.name.startsWith("tiles") && f.name != id && (f.name.startsWith(kind) || kinds.none { f.name.startsWith(it) }) }?.forEach { it.deleteRecursively() }
            runCatching { Drawn.update(dir, maps.associate { m -> "${m.file.name} ${m.bytes} ${m.file.lastModified()}" to m.box.let { Area(it.minLatitude, it.minLongitude, it.maxLatitude, it.maxLongitude) } } + look.relief.associateWith { c -> Hills.corner(c).let { Area(it.lat, it.lon, it.lat + 1, it.lon + 1) } }) }
            val store = OwnMaps(maps); val saved = DiskTiles(dir, (dir.usableSpace / 20 / 160_000).toInt().coerceIn(100, Drawn.KEEP))
            main.post { if (!gone && drawn === look) addMaps(look, store, saved, size, first) else { store.close(); saved.destroy() } }
        }
    }
    private fun addMaps(look: Look, store: OwnMaps, saved: DiskTiles, size: Int, first: Boolean) {
        val maps = look.maps; val extras = look.extras
        // Enough in memory for this zoom level and the ones next to it, if the phone has room.
        val least = AndroidUtil.getMinimumCacheSize(ctx, size, view.model.frameBufferModel.overdrawFactor, 1f); val room = (Runtime.getRuntime().maxMemory() / 12 / (2L * size * size)).toInt()
        val c = TwoLevelTileCache(InMemoryTileCache(room.coerceIn(least, maxOf(least, 40))), saved)
        val theme = hikingTheme(ctx, look.style, extras, look.hidden)
        if (look.relief.isNotEmpty()) hills = HillsRenderConfig(MemoryCachingHgtReaderTileSource(DemFolderFS(Relief.dir), StandardClasyHillShading(), gf)).indexOnThread()
        val layer = object : TileRendererLayer(c, store, view.model.mapViewPosition, false, true, false, gf, hills) {
            private var at: Pair<BoundingBox, Int>? = null
            /** For measuring: how many squares on screen are not drawn yet. Turn on with adb shell setprop log.tag.TrailkeeperMap VERBOSE. */
            private fun missing(b: BoundingBox, z: Int): Int { var n = 0; each(b, z, 1.0) { if (!tileCache.containsKey(it)) n++ }; return n }
            /** Once the map rests, gets the next zoom levels ready, so zooming shows a finished map. On a trek only the level above, to spare the battery. */
            private val soon = Runnable {
                val (b, z) = at ?: return@Runnable; if (z < Overview.LAST || z > 17) return@Runnable
                if (!Session.state.value.active) ready(b, z + 1, 0.5)
                if (z > if (style == MapStyle.LANDMARKS) Overview.LAST else Overview.LAST + 1) ready(b, z - 1, 2.0)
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
                aroundTiles(b, z, canvas, tl) { b2, t2 -> own(b2, z, canvas, t2, r) }
            }
            private fun own(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point, r: Rotation) {
                if (web.share > 0.999) { super.draw(b, z, canvas, tl, r); return }
                val c2 = AndroidGraphicFactory.getCanvas(canvas); val size = MercatorProjection.getMapSize(z, displayModel.tileSize); val area = Path()
                fun x(lon: Double) = (MercatorProjection.longitudeToPixelX(lon, size) - tl.x).toFloat()
                fun y(lat: Double) = (MercatorProjection.latitudeToPixelY(lat, size) - tl.y).toFloat()
                maps.forEach { m -> m.areas.forEach { a -> if (a.south < b.maxLatitude && a.north > b.minLatitude && a.west < b.maxLongitude && a.east > b.minLongitude) area.addRect(x(a.west) - 1, y(a.north) - 1, x(a.east) + 1, y(a.south) + 1, Path.Direction.CW) } }
                c2.save(); c2.clipPath(area); super.draw(b, z, canvas, tl, r); c2.restore()
            }
        }
        layer.setXmlRenderTheme(theme); view.layerManager.layers.add(if (world == null) 2 else 3, layer)
        cache = c; tiles = layer; own = store
        val here = view.model.mapViewPosition.center
        if (first && Prefs.lastView == null && maps.none { it.box.contains(here) }) view.setCenter(maps[0].box.centerPoint)
    }

    fun showRoute(points: List<GeoPoint>?, waypoints: List<Waypoint>, zoomTo: Boolean) {
        val l = points.orEmpty(); routeEdge.put(l); route.put(l); spots.items = waypoints
        if (zoomTo) fit(points.orEmpty())
        view.layerManager.redrawLayers()
    }
    fun showTrack(id: String?, total: Int, from: (Int) -> List<GeoPoint>) {
        if (id != trackId || total < trackCount) { track.put(emptyList()); trackCount = 0; trackId = id }
        val new = from(trackCount); if (new.isEmpty()) return
        trackCount += new.size; track.add(new); track.requestRedraw()
    }
    /** Keeps the scale bar clear of whatever covers the bottom left of the map, in pixels. */
    fun scaleBarAt(left: Int, bottom: Int) {
        val b = view.mapScaleBar; if (b.marginVertical == bottom && b.marginHorizontal == left) return
        b.marginVertical = bottom; b.marginHorizontal = left; b.redrawScaleBar(); view.repaint()
    }
    fun showPlan(p: Plan, picked: Int?) {
        if (p === plan.plan && picked == stops.picked) return
        plan.show(p); stops.plan = p; stops.picked = picked; view.layerManager.redrawLayers()
    }
    /** Points at a place along the route, while your finger is on its height profile. */
    fun mark(p: GeoPoint?) { if (mark.at != p) { mark.at = p; mark.requestRedraw() } }
    /** Is this height square on screen now? */
    fun sees(cell: String): Boolean { val c = Hills.corner(cell); val b = runCatching { view.boundingBox }.getOrNull() ?: return true; return c.lat < b.maxLatitude && c.lat + 1 > b.minLatitude && c.lon < b.maxLongitude && c.lon + 1 > b.minLongitude }
    /** Brings a place to the middle of the map. */
    fun goTo(p: GeoPoint, zoom: Int = 14) { follow = false; if (view.model.mapViewPosition.zoomLevel < zoom) view.setZoomLevel(zoom.toByte()); middle(LatLong(p.lat, p.lon)) }
    /** The part of the map that is not under cards or buttons, in pixels. */
    var free: androidx.compose.ui.geometry.Rect? = null
    /** Puts [p] in the middle of what you can see, which is not always the middle of the map. */
    private fun middle(p: LatLong) {
        val f = free; if (f == null || f.width < 1 || f.height < 1 || view.width == 0) { view.setCenter(p); return }
        val size = MercatorProjection.getMapSize(view.model.mapViewPosition.zoomLevel, view.model.displayModel.tileSize); val x = MercatorProjection.longitudeToPixelX(p.longitude, size) + view.width / 2 - f.center.x; val y = MercatorProjection.latitudeToPixelY(p.latitude, size) + view.height / 2 - f.center.y
        view.setCenter(LatLong(MercatorProjection.pixelYToLatitude(y.coerceIn(0.0, size.toDouble()), size), Globe.lon(x / size * 360 - 180)))
    }
    /** Shows all of [points], with room for the cards above and below. */
    fun fit(points: List<GeoPoint>) {
        if (points.size < 2 || view.width == 0) return
        follow = false; val lons = Globe.along(points); val box = BoundingBox(points.minOf { it.lat }, lons.min(), points.maxOf { it.lat }, lons.max()); val edge = (28 * view.resources.displayMetrics.density).toInt()
        val room = free?.takeIf { it.width > 4 * edge && it.height > 4 * edge }?.let { Dimension(it.width.toInt() - edge, it.height.toInt() - edge) } ?: Dimension(view.width * 4 / 5, view.height * 2 / 5)
        view.setZoomLevel(minOf(16, LatLongUtils.zoomForBounds(room, box, view.model.displayModel.tileSize).toInt()).toByte()); middle(box.centerPoint)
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
    /** Android can close this screen while a map is still loading. That map then has nowhere to go. */
    private var gone = false
    fun destroy() { save(); gone = true; drawn = null; OnlineMap.onChange = null; Slopes.onChange = null; main.removeCallbacksAndMessages(null); view.destroyAll(); hills?.interruptAndDestroy() }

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
        fun covers(lat: Double, lon: Double) = Globe.lon(lon).let { l -> maps.any { it.covers(lat, l) } }
        /** How much of the screen your own maps fill. Worked out once for each round of drawing. */
        @Volatile var share = 0.0

        /** Runs before any map is drawn, so all of them follow the same choice. */
        fun choose(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point) {
            // Squares are already as large as this screen needs. Otherwise Android scales them once more after you fold the phone or change the display size.
            AndroidGraphicFactory.getCanvas(canvas).density = Bitmap.DENSITY_NONE
            val whole = MercatorProjection.getMapSize(z, displayModel.tileSize).toDouble(); val area = Area(b.minLatitude, tl.x / whole * 360 - 180, b.maxLatitude, (tl.x + canvas.width) / whole * 360 - 180)
            val mid = LatLong(b.centerPoint.latitude, (area.west + area.east) / 2); val own = covers(mid.latitude, mid.longitude); if (own != detailShown.value) { detailShown.value = own; main.post { limitZoom() } }
            // In the landmark look your own map has the same colours as the overview, so it can stay a step longer. A missing corner hardly shows.
            if (z.toInt() == Overview.LAST && ownFirst && style == MapStyle.LANDMARKS) {
                // What is drawn is a square much wider than the screen, so look at the part you see.
                val all = MercatorProjection.getMapSize(z, displayModel.tileSize); val half = 180.0 * view.width / all; val y = MercatorProjection.latitudeToPixelY(mid.latitude, all)
                val seen = Area(MercatorProjection.pixelYToLatitude((y + view.height / 2).coerceAtMost(all.toDouble()), all), mid.longitude - half, MercatorProjection.pixelYToLatitude((y - view.height / 2).coerceAtLeast(0.0), all), mid.longitude + half)
                share = MapChoice.share(area, ::covers)
                if (MapChoice.share(seen, ::covers) > 0.92) { overview.value = false; lastZoom = z; showing = MapChoice.Show.OWN; needsBase = true; parts = emptyList(); webShown.value = false; main.removeCallbacks(look); OnlineMap.want(emptyMap()); return }
            }
            if (z <= Overview.LAST) { overview.value = true; lastZoom = z; showing = MapChoice.Show.OVERVIEW; needsBase = true; parts = emptyList(); webShown.value = false; main.removeCallbacks(look); OnlineMap.want(emptyMap()); return }
            val on = OnlineMap.online.value; val zoom = Tiles.zoomFor(z.toInt()); val middle = own
            val share = MapChoice.share(area, ::covers).also { share = it }; val size = MercatorProjection.getMapSize(z, displayModel.tileSize).toDouble() / (1 shl zoom)
            val want = LinkedHashMap<Tile, Boolean>(); val maybe = LinkedHashMap<Tile, Boolean>(); val quick = LinkedHashMap<Tile, Boolean>(); val found = ArrayList<Triple<Bitmap, Rect?, RectF>>(); var full = true
            // Your own map alone is enough: then nothing is fetched at all.
            if (share < 0.999 || (!ownFirst && on && z <= Tiles.SHARPEST)) for ((t, col) in Tiles.visible(zoom, tl.x, tl.y, canvas.width, canvas.height, size)) {
                val x = (col * size - tl.x).toFloat(); val y = (t.y * size - tl.y).toFloat(); val e = size.toFloat(); val to = RectF(x, y, x + e, y + e)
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
        /** True when something here goes on past the date line. */
        open val wide get() = false
        /** Draws once for each copy of the world on screen. */
        abstract fun paint(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point)
        override fun draw(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point, r: Rotation) = around(b, z, canvas, tl, wide) { b2, t2 -> paint(b2, z, canvas, t2) }
        fun pixel(lat: Double, lon: Double, z: Byte, tl: Point): Pair<Float, Float> {
            val size = MercatorProjection.getMapSize(z, displayModel.tileSize)
            return (MercatorProjection.longitudeToPixelX(lon, size) - tl.x).toFloat() to (MercatorProjection.latitudeToPixelY(lat, size) - tl.y).toFloat()
        }
    }
    /** The route being drawn. A dashed line is still being looked up, or has no path: then it says so below the map. */
    private inner class PlanLine : Dots() {
        @Volatile var plan = Plan(); private set
        @Volatile private var all: List<Pair<FloatArray, Int>> = emptyList(); @Volatile private var over = false
        override val wide get() = over
        /** Every point as parts of the world, so drawing again after each move of the map is little work. */
        fun show(p: Plan) {
            plan = p; val size = MercatorProjection.getMapSize(0, 256); over = p.legs.any { l -> Globe.along(l.points).any(Globe::crosses) }
            all = p.legs.map { l ->
                val a = FloatArray(l.points.size * 2); val o = l.points.first(); val lons = Globe.along(l.points); val ox = MercatorProjection.longitudeToPixelX(o.lon, size); val oy = MercatorProjection.latitudeToPixelY(o.lat, size)
                l.points.forEachIndexed { i, q -> a[2 * i] = (MercatorProjection.longitudeToPixelX(lons[i], size) - ox).toFloat(); a[2 * i + 1] = (MercatorProjection.latitudeToPixelY(q.lat, size) - oy).toFloat() }
                a to when { l.state == Search.WAITING -> 1; l.state != Search.FOUND -> 2; l.straight -> 3; else -> 0 }
            }
        }
        private fun pen(c: Int, w: Float, dash: FloatArray? = null) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c; style = Paint.Style.STROKE; strokeWidth = w * dp; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; dash?.let { d -> pathEffect = android.graphics.DashPathEffect(FloatArray(d.size) { d[it] * dp }, 0f) } }
        private val edge = pen(0xCCFFFFFF.toInt(), 8f); private val pens = listOf(pen(0xFF8E24AA.toInt(), 5f), pen(0xFFB57BC6.toInt(), 4f, floatArrayOf(2f, 9f)), pen(0xFFD9480F.toInt(), 4f, floatArrayOf(10f, 9f)), pen(0xFF8E24AA.toInt(), 4f, floatArrayOf(10f, 9f)))
        override fun paint(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point) {
            val p = plan; val lines = all; if (lines.size != p.legs.size || lines.isEmpty()) return
            val c = AndroidGraphicFactory.getCanvas(canvas); val k = MercatorProjection.getMapSize(z, displayModel.tileSize).toFloat() / MercatorProjection.getMapSize(0, 256)
            val paths = lines.mapIndexed { n, (a, _) -> val (x, y) = pixel(p.legs[n].points.first().lat, p.legs[n].points.first().lon, z, tl); Path().apply { moveTo(x, y); for (i in 2 until a.size step 2) lineTo(x + a[i] * k, y + a[i + 1] * k) } }
            paths.forEach { c.drawPath(it, edge) }; paths.forEachIndexed { i, path -> c.drawPath(path, pens[lines[i].second]) }
        }
    }
    private inner class Stops : Dots() {
        private var middles: List<GeoPoint> = emptyList()
        var plan = Plan(); set(v) { field = v; middles = v.legs.map(Edits::middle) }
        @Volatile var picked: Int? = null
        private fun paint(c: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c }
        private val fill = paint(0xFF8E24AA.toInt()); private val hot = paint(0xFFD9480F.toInt()); private val first = paint(0xFF1B7F3B.toInt()); private val white = paint(-1)
        private val ring = paint(-1).apply { style = Paint.Style.STROKE; strokeWidth = 2 * dp }; private val thin = paint(0xFF8E24AA.toInt()).apply { style = Paint.Style.STROKE; strokeWidth = 2 * dp }
        private val text = paint(-1).apply { textSize = 12 * dp; textAlign = Paint.Align.CENTER; isFakeBoldText = true }
        private val flag = Path().apply { moveTo(-4 * dp, 6 * dp); lineTo(-4 * dp, -6 * dp); lineTo(6 * dp, -3 * dp); lineTo(-2.4f * dp, 0f); lineTo(-2.4f * dp, 6 * dp); close() }
        private val play = Path().apply { moveTo(-3.5f * dp, -5 * dp); lineTo(5.5f * dp, 0f); lineTo(-3.5f * dp, 5 * dp); close() }
        override fun onTap(at: LatLong, layerXY: Point?, tapXY: Point?): Boolean { if (hands == null) onTap(GeoPoint(at.latitude, Globe.lon(at.longitude))); return true }
        override fun onLongPress(at: LatLong, layerXY: Point?, tapXY: Point?): Boolean { if (hands == null) onHold(GeoPoint(at.latitude, Globe.lon(at.longitude))); return true }
        private fun screen(p: GeoPoint) = view.mapViewProjection.toPixels(LatLong(p.lat, p.lon))?.let { Offset(it.x.toFloat(), it.y.toFloat()) }
        /** A handle only shows where there is room for it between two points. */
        private fun roomy(a: Offset, m: Offset, b: Offset) = (m - a).getDistance() > 34 * dp && (m - b).getDistance() > 34 * dp
        fun grab(x: Float, y: Float): Grab? {
            val at = Offset(x, y); fun near(p: Offset?, reach: Float) = p?.let { (it - at).getDistance() }?.takeIf { it <= reach * dp }
            plan.stops.indices.mapNotNull { i -> near(screen(plan.stops[i]), 24f)?.let { i to it } }.minByOrNull { it.second }?.let { return Grab.Stop(it.first) }
            return plan.legs.indices.mapNotNull { i -> val m = screen(middles[i]); near(m, 22f)?.takeIf { roomy(screen(plan.stops[i])!!, m!!, screen(plan.stops[i + 1])!!) }?.let { i to it } }.minByOrNull { it.second }?.let { Grab.Bend(it.first) }
        }
        fun line(x: Float, y: Float): Grab? {
            val l = view.mapViewProjection.fromPixels(x.toDouble(), y.toDouble()) ?: return null; val (i, m) = Edits.nearest(plan, GeoPoint(l.latitude, Globe.lon(l.longitude))) ?: return null
            return if (m <= 20 * dp * MercatorProjection.calculateGroundResolution(l.latitude, MercatorProjection.getMapSize(view.model.mapViewPosition.zoomLevel, view.model.displayModel.tileSize))) Grab.Bend(i) else null
        }
        fun ends(g: Grab): List<Offset> = when (g) {
            is Grab.Bend -> listOf(g.leg, g.leg + 1)
            is Grab.Stop -> if (plan.loop && (g.i == 0 || g.i == plan.stops.lastIndex)) listOf(1, plan.stops.lastIndex - 1) else listOf(g.i - 1, g.i + 1)
        }.mapNotNull { plan.stops.getOrNull(it)?.let(::screen) }
        override fun paint(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point) {
            val c = AndroidGraphicFactory.getCanvas(canvas); val p = plan; val at = p.stops.map { s -> pixel(s.lat, s.lon, z, tl).let { Offset(it.first, it.second) } }; val mid = middles
            if (hands != null && mid.size == p.legs.size) mid.forEachIndexed { i, s -> val m = pixel(s.lat, s.lon, z, tl).let { Offset(it.first, it.second) }; if (roomy(at[i], m, at[i + 1])) { c.drawCircle(m.x, m.y, 7 * dp, white); c.drawCircle(m.x, m.y, 7 * dp, thin) } }
            for (i in at.indices.reversed()) {
                if (i > 0 && i == at.lastIndex && p.loop) continue
                val (x, y) = at[i]; val r = if (i == picked) 16 * dp else 12 * dp; c.drawCircle(x, y, r, if (i == picked) hot else if (i == 0) first else fill); c.drawCircle(x, y, r, ring)
                if (i == 0 || i == at.lastIndex) { c.save(); c.translate(x, y); c.drawPath(if (i == 0) play else flag, white); c.restore() } else c.drawText("$i", x, y + 4.5f * dp, text)
            }
        }
    }
    /** Where your finger is on the height profile. */
    private inner class Mark : Dots() {
        @Volatile var at: GeoPoint? = null
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0E1512.toInt() }; private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF59A3C.toInt(); style = Paint.Style.STROKE; strokeWidth = 4 * dp }; private val edge = Paint(ring).apply { color = -1; strokeWidth = 7 * dp }
        override fun paint(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point) { val p = at ?: return; val c = AndroidGraphicFactory.getCanvas(canvas); val (x, y) = pixel(p.lat, p.lon, z, tl); c.drawCircle(x, y, 8 * dp, edge); c.drawCircle(x, y, 8 * dp, fill); c.drawCircle(x, y, 8 * dp, ring) }
    }

    /**
     * Touches while you draw a route. The map library waits a moment after each tap, in case it becomes a double tap. That feels slow,
     * so here a tap counts at once, and is taken back when a second one follows. Everything else still goes to the map.
     */
    private inner class PlanTouch : View.OnTouchListener {
        private val slop = ViewConfiguration.get(ctx).scaledTouchSlop; private var down: MotionEvent? = null; private var grab: Grab? = null
        private var dragging = false; private var moved = false; private var many = false; private var tapAt = 0L; private var tapX = 0f; private var tapY = 0f
        /** Holding the line anywhere picks it up there. */
        private val hold = Runnable {
            val d = down ?: return@Runnable; val g = stops.line(d.x, d.y) ?: return@Runnable; grab = g; dragging = true; view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            val stop = MotionEvent.obtain(d).apply { action = MotionEvent.ACTION_CANCEL }; view.onTouchEvent(stop); stop.recycle(); to(d.x, d.y)
        }
        private fun place(x: Float, y: Float) = view.mapViewProjection.fromPixels(x.toDouble(), y.toDouble())?.let { GeoPoint(it.latitude, Globe.lon(it.longitude)) }
        /** The further you drag, the more the point rises above your finger, or you could not see where it goes. */
        private fun to(x: Float, y: Float) { val d = down ?: return; val g = grab ?: return; val lift = minOf(52 * dp, hypot(x - d.x, y - d.y) * 0.8f); drag = Drag(Offset(x, y - lift), stops.ends(g)) }
        private fun end() { main.removeCallbacks(hold); grab = null; dragging = false; drag = null; down?.recycle(); down = null }
        override fun onTouch(v: View, e: MotionEvent): Boolean {
            val h = hands ?: run { if (down != null) end(); return false }
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    end(); moved = false; many = false; down = MotionEvent.obtain(e)
                    if (e.eventTime - tapAt < 300 && hypot(e.x - tapX, e.y - tapY) < 40 * dp) { tapAt = 0; many = true; h.zoomed(); return false }
                    grab = stops.grab(e.x, e.y); if (grab == null) main.postDelayed(hold, 380)
                    return grab != null
                }
                MotionEvent.ACTION_POINTER_DOWN -> { main.removeCallbacks(hold); many = true; if (grab != null && !dragging) { grab = null; down?.let(view::onTouchEvent) } }
                MotionEvent.ACTION_MOVE -> { val d = down ?: return false; if (hypot(e.x - d.x, e.y - d.y) > slop) { moved = true; main.removeCallbacks(hold); if (grab != null) dragging = true }; if (dragging) to(e.x, e.y) }
                MotionEvent.ACTION_UP -> {
                    val g = grab; val at = drag?.at; val long = e.eventTime - e.downTime > 350
                    if (g != null) { if (dragging && at != null) place(at.x, at.y)?.let { h.drop(g, it) } else if (g is Grab.Stop) h.pick(g.i); end(); return true }
                    end(); if (!moved && !many && !long) { tapAt = e.eventTime; tapX = e.x; tapY = e.y; place(e.x, e.y)?.let(h.tap) }
                    return false
                }
                MotionEvent.ACTION_CANCEL -> { val had = grab != null; end(); return had }
            }
            return grab != null
        }
    }
    /** Masts, towers and chimneys with their height, also on top of the online map. */
    private inner class Towers : Dots() {
        @Volatile var index: TallIndex? = null; @Volatile var on = true; @Volatile var hidden: Set<String> = emptySet(); private var pen: Pair<MapStyle, TallPen>? = null
        private var at: Triple<Byte, BoundingBox, List<Tall>>? = null
        override fun paint(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point) {
            val i = index; if (!on || i == null || z < Tall.FIRST || web.showing == MapChoice.Show.OVERVIEW) return
            val old = at?.takeIf { it.first == z && it.second.contains(b.minLatitude, b.minLongitude) && it.second.contains(b.maxLatitude, b.maxLongitude) }
            val all = old?.third ?: run { val la = b.latitudeSpan / 3; val lo = b.longitudeSpan / 3; val box = BoundingBox(b.minLatitude - la, b.minLongitude - lo, b.maxLatitude + la, b.maxLongitude + lo); i.find(box.minLatitude, box.minLongitude, box.maxLatitude, box.maxLongitude, z.toInt()).also { at = Triple(z, box, it) } }
            val some = if (hidden.isEmpty()) all else all.filter { it.kind.symbol !in hidden }; if (some.isEmpty()) return; val s = style; val p = pen?.takeIf { it.first == s }?.second ?: TallPen(dp, s).also { pen = s to it }
            p.draw(AndroidGraphicFactory.getCanvas(canvas), Tall.fit(some, dp) { pixel(it.lat, it.lon, z, tl) })
        }
    }
    /** The most important landmarks of the world on the online map, which is only a picture. Your own map already has them. */
    private inner class Marks : Dots() {
        @Volatile var kinds: List<MarkKind> = emptyList(); @Volatile var drawn: List<Landmark> = emptyList(); private var at: Triple<Byte, BoundingBox, List<Landmark>>? = null
        private val symbols by lazy { val all = WhatIs.symbols.all.associateBy { it.id }; MarkKind.entries.associateWith { all[it.symbol] } }; private val picture = Paint(Paint.FILTER_BITMAP_FLAG)
        fun shows(z: Byte) = kinds.isNotEmpty() && z >= 12 && web.showing != MapChoice.Show.OWN && web.showing != MapChoice.Show.OVERVIEW
        fun forget() { at = null }
        override fun paint(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point) {
            if (!shows(z)) { drawn = emptyList(); return }; val old = at?.takeIf { it.first == z && it.second.contains(b.minLatitude, b.minLongitude) && it.second.contains(b.maxLatitude, b.maxLongitude) }
            val all = old?.third ?: run { val la = b.latitudeSpan / 3; val lo = b.longitudeSpan / 3; val box = BoundingBox((b.minLatitude - la).coerceAtLeast(-85.0), (b.minLongitude - lo).coerceAtLeast(-180.0), (b.maxLatitude + la).coerceAtMost(85.0), (b.maxLongitude + lo).coerceAtMost(180.0))
                Outdoors.marks?.find(box.minLatitude, box.minLongitude, box.maxLatitude, box.maxLongitude, kinds.filter { z >= it.from }).orEmpty().also { at = Triple(z, box, it) } }
            val c = AndroidGraphicFactory.getCanvas(canvas); val fit = MarkIndex.fit(all, dp, emptyList()) { pixel(it.lat, it.lon, z, tl) }; drawn = fit.map { it.first }
            for ((m, x, y) in fit) { val h = m.kind.size * dp; if (x < -h || y < -h || x > canvas.width + h || y > canvas.height + h) continue
                symbols[m.kind]?.let { WhatIs.picture(it, h.roundToInt(), style) }?.let { p -> val w = h * p.width / p.height; c.drawBitmap(p, null, RectF(x - w / 2, y - h / 2, x + w / 2, y + h / 2), picture) } }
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
        override fun paint(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point) {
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
        @Volatile var data: Overview? = null; @Volatile var landmarks = Prefs.options.value.style == MapStyle.LANDMARKS
        private val sea = 0xFFC9E2F2.toInt()
        private fun stroke(c: Int, w: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c; style = Paint.Style.STROKE; strokeWidth = w * dp; strokeJoin = Paint.Join.BEVEL }
        private val paints = mapOf(Overview.Kind.LAKE to Paint(Paint.ANTI_ALIAS_FLAG).apply { color = sea }, Overview.Kind.RIVER to stroke(sea, 1f), Overview.Kind.ROAD to stroke(0xFFDAD2C7.toInt(), 1f),
            Overview.Kind.MAIN to stroke(0xFFE9C49C.toInt(), 1.7f), Overview.Kind.BORDER to stroke(0xFFA9A39C.toInt(), 1.1f))
        /** The same inks as the landmark style, so nothing changes colour when you zoom in. */
        private val inks = mapOf(Overview.Kind.LAKE to Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF9DBAD6.toInt() }, Overview.Kind.RIVER to stroke(0xFF7FA3C8.toInt(), 1f), Overview.Kind.ROAD to stroke(0xFF8A1C35.toInt(), 0.8f),
            Overview.Kind.MAIN to stroke(0xFFA3203B.toInt(), 1.5f), Overview.Kind.BORDER to stroke(0xFF2A2456.toInt(), 1.6f))
        private val order = listOf(Overview.Kind.LAKE, Overview.Kind.RIVER, Overview.Kind.ROAD, Overview.Kind.MAIN, Overview.Kind.BORDER)
        private val band = stroke(0x558C7FC0, 4f)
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
            val e = world / (1 shl z); val tiles = Tiles.visible(z, tl.x, tl.y, w, h, e); val now = SystemClock.elapsedRealtime(); val missing = tiles.map { it.first }.distinct().filter { Slopes.ready(it) == null }
            if (askedAt != z) { askedAt = z; askedSince = now }
            Slopes.want(missing)
            // The level before this one is a good stand-in until then.
            val whole = missing.all { Slopes.ready(it.parent) != null }; if (missing.isEmpty()) sharpAt = z
            main.removeCallbacks(look); val left = askedSince + MapChoice.PATIENCE_MS - now
            if (!whole && sharpAt != z && left > 0) { main.postDelayed(look, left + 50); return false }
            for ((t, col) in tiles) {
                val l = (col * e - tl.x).toFloat(); val y = (t.y * e - tl.y).toFloat(); val to = RectF(l, y, l + e.toFloat(), y + e.toFloat()); val own = Slopes.ready(t)
                if (own != null) repeat(if (landmarks) 2 else 1) { c.drawBitmap(own, null, to, hill) }
                else Slopes.ready(t.parent)?.let { p -> val s = p.width / 2; val sx = (t.x and 1) * s; val sy = (t.y and 1) * s; c.drawBitmap(p, Rect(sx, sy, sx + s, sy + s), to, hill) }
            }
            return tiles.any { (t, _) -> Slopes.ready(t) != null || Slopes.ready(t.parent) != null }
        }

        private var slopes = false
        override fun draw(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point, r: Rotation) {
            if (!wanted(z)) return
            slopes = drawn?.dark != true && z <= Overview.LAST && sharp(AndroidGraphicFactory.getCanvas(canvas), z.toInt(), tl, canvas.width, canvas.height, MercatorProjection.getMapSize(z, displayModel.tileSize).toDouble())
            super.draw(b, z, canvas, tl, r)
        }
        override fun paint(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point) {
            val c = AndroidGraphicFactory.getCanvas(canvas); val world = MercatorProjection.getMapSize(z, displayModel.tileSize).toDouble(); val w = canvas.width; val h = canvas.height
            if (drawn?.dark != true && z <= Overview.LAST) {
                // From 8 on the picture in the app is only a grey blur. Then rather no mountains than those.
                if (!slopes && z < 8) {
                    val (name, n) = if (z <= 3) "a" to 4 else "b" to 16; val e = world / n
                    for (y in maxOf(0, (tl.y / e).toInt())..minOf(n - 1, ((tl.y + h) / e).toInt())) for (x in maxOf(0, (tl.x / e).toInt())..minOf(n - 1, ((tl.x + w) / e).toInt())) {
                        val p = "${name}_${x}_$y"; if ("$p.webp" !in known) continue; val l = (x * e - tl.x).toFloat(); val t = (y * e - tl.y).toFloat()
                        picture(p)?.let { h -> repeat(if (landmarks) 2 else 1) { c.drawBitmap(h, null, RectF(l, t, l + e.toFloat(), t + e.toFloat()), hill) } }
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
                if (landmarks && k == Overview.Kind.BORDER) c.drawPath(path, band)
                c.drawPath(path, (if (landmarks) inks else paints).getValue(k))
            }
            if (z > Overview.LAST) return
            val used = ArrayList<RectF>()
            fun label(p: Overview.Place, size: Float, bold: Boolean, dot: Boolean) {
                val x = (p.x * world - tl.x).toFloat(); val y = (p.y * world - tl.y).toFloat(); if (x < 0 || y < 0 || x > w || y > h) return
                town.textSize = size * dp; town.color = if (landmarks) 0xFF111111.toInt() else 0xFF4A5560.toInt(); town.isFakeBoldText = bold || landmarks; val half = town.measureText(p.name) / 2; val base = if (dot) y + (size + 4) * dp else y + size * dp / 3
                val box = RectF(x - half - 4 * dp, (if (dot) y - 4 * dp else base - size * dp), x + half + 4 * dp, base + 5 * dp); if (used.any { RectF.intersects(it, box) }) return
                used.add(box); halo.textSize = town.textSize; halo.isFakeBoldText = bold
                if (dot) { c.drawCircle(x, y, 3.4f * dp, halo.apply { style = Paint.Style.FILL }); halo.style = Paint.Style.STROKE; c.drawCircle(x, y, 2.2f * dp, town) }
                c.drawText(p.name, x, base, halo); c.drawText(p.name, x, base, town)
            }
            if (z in 3..6) d.countries.take(when { z <= 3 -> 40; z <= 4 -> 130; else -> 400 }).forEach { label(it, if (z <= 4) 12f else 14f, true, false) }
            if (z >= 5) d.towns.forEach { if (Overview.shows(it.from, z.toInt())) label(it, if (it.capital) 13f else 12f, it.capital, true) }
        }
    }
    /** Puts the middle of the map at this part of the height, to leave room for a panel. */
    fun sit(y: Float) { view.model.mapViewPosition.mapViewCenterY = y; view.layerManager.redrawLayers() }
    /** Zooms so that [p] fits above the panel, and goes there when [move] is set. */
    fun fit(p: List<GeoPoint>, move: Boolean) {
        if (p.isEmpty() || view.width == 0) return; val lons = Globe.along(p); val b = BoundingBox(p.minOf { it.lat }, lons.min(), p.maxOf { it.lat }, lons.max())
        if (move) view.setCenter(b.centerPoint.let { LatLong(it.latitude, Globe.lon(it.longitude)) })
        view.setZoomLevel(LatLongUtils.zoomForBounds(Dimension(view.width * 9 / 10, view.height * 2 / 5), b, view.model.displayModel.tileSize).coerceIn(4, 16))
    }
    /** Shows which part of the map goes on paper or to a Garmin. [make] gets the middle of the screen, so the frames move along with the map. */
    fun showFrames(make: ((GeoPoint) -> List<List<GeoPoint>>)?) { frames.make = make; frames.requestRedraw() }
    private inner class Frames : Dots() {
        @Volatile var make: ((GeoPoint) -> List<List<GeoPoint>>)? = null
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x1FF59A3A }
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFD9690D.toInt(); style = Paint.Style.STROKE; strokeWidth = 2 * dp; strokeJoin = Paint.Join.ROUND }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF8A3D00.toInt(); textSize = 16 * dp; isFakeBoldText = true; textAlign = Paint.Align.CENTER }
        private val halo = Paint(text).apply { color = 0xFFFFFFFF.toInt(); style = Paint.Style.STROKE; strokeWidth = 4 * dp }
        override fun paint(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point) {
            val all = (make ?: return)(center()); val c = AndroidGraphicFactory.getCanvas(canvas)
            all.forEachIndexed { i, f ->
                val p = Path(); var x = 0f; var y = 0f; var wide = 0f; var first = 0f
                f.forEachIndexed { k, g -> val (px, py) = pixel(g.lat, g.lon, z, tl); if (k == 0) { p.moveTo(px, py); first = px } else p.lineTo(px, py); x += px / f.size; y += py / f.size; wide = maxOf(wide, px - first) }
                p.close(); c.drawPath(p, fill); c.drawPath(p, edge); if (all.size in 2..60 && wide > 26 * dp) { c.drawText("${i + 1}", x, y + 6 * dp, halo); c.drawText("${i + 1}", x, y + 6 * dp, text) }
            }
        }
    }
    fun showGrid(on: Boolean) { if (grid.on != on) { grid.on = on; grid.requestRedraw() } }
    /** Lines of the kilometre grid. They lean a little, because the grid is straight on paper and the earth is round. */
    private inner class Grid : Dots() {
        @Volatile var on = false
        private val thin = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x8C161616.toInt(); style = Paint.Style.STROKE; strokeWidth = 0.8f * dp }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF161616.toInt(); textSize = 11 * dp; isFakeBoldText = true; textAlign = Paint.Align.CENTER }
        private val halo = Paint(text).apply { color = 0xE6FFFFFF.toInt(); style = Paint.Style.STROKE; strokeWidth = 3 * dp }
        override fun paint(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point) {
            if (!on || z < 11) return
            val step = if (z < 14) 10_000 else 1_000; val c = AndroidGraphicFactory.getCanvas(canvas); val mid = b.centerPoint
            // Each zone has a grid of its own. On the edge between two you see both, each on its own side.
            val zones = setOf(Utm.zone(GeoPoint(mid.latitude, b.minLongitude)), Utm.zone(GeoPoint(mid.latitude, b.maxLongitude)))
            for (zone in zones) {
                val north = mid.latitude >= 0; val corners = listOf(b.minLatitude, b.maxLatitude).flatMap { la -> listOf(b.minLongitude, b.maxLongitude).map { Utm.of(GeoPoint(la, it), zone, north) } }
                val e0 = corners.minOf { it.e }; val e1 = corners.maxOf { it.e }; val n0 = corners.minOf { it.n }; val n1 = corners.maxOf { it.n }
                if (zones.size > 1) { c.save(); val at = pixel(mid.latitude, (maxOf(zones.first(), zones.last()) - 1) * 6.0 - 180, z, tl).first; if (zone == zones.min()) c.clipRect(0f, 0f, at, canvas.height.toFloat()) else c.clipRect(at, 0f, canvas.width.toFloat(), canvas.height.toFloat()) }
                fun at(e: Double, n: Double) = Utm.back(Utm(zone, north, e, n)).let { pixel(it.lat, it.lon, z, tl) }
                fun line(x: Double, y: Double, x2: Double, y2: Double) { val p = Path(); for (i in 0..4) { val (px, py) = at(x + (x2 - x) * i / 4, y + (y2 - y) * i / 4); if (i == 0) p.moveTo(px, py) else p.lineTo(px, py) }; c.drawPath(p, thin) }
                fun label(km: Long, x: Float, y: Float) { val t = String.format(java.util.Locale.ROOT, "%02d", km % 100); c.drawText(t, x, y, halo); c.drawText(t, x, y, text) }
                var e = Math.ceil(e0 / step) * step; while (e < e1) { line(e, n0, e, n1); label((e / 1000).toLong(), at(e, (n0 + n1) / 2).first, canvas.height * 0.25f); e += step }
                var n = Math.ceil(n0 / step) * step; while (n < n1) { line(e0, n, e1, n); label((n / 1000).toLong(), canvas.width * 0.14f, at((e0 + e1) / 2, n).second - 3 * dp); n += step }
                if (zones.size > 1) c.restore()
            }
        }
    }
    private inner class Spots : Dots() {
        @Volatile var items: List<Waypoint> = emptyList()
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1769E0.toInt() }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = -1; style = Paint.Style.STROKE; strokeWidth = 2 * dp }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0B2E66.toInt(); textSize = 12 * dp; textAlign = Paint.Align.CENTER; isFakeBoldText = true }
        private val halo = Paint(text).apply { color = -1; style = Paint.Style.STROKE; strokeWidth = 3 * dp }
        override fun paint(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point) {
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
        override fun paint(b: BoundingBox, z: Byte, canvas: Canvas, tl: Point) {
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
