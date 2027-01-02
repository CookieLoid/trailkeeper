package app.trailkeeper.data

import android.content.Context
import android.graphics.Bitmap
import app.trailkeeper.core.GeoPoint
import app.trailkeeper.core.MapSymbol
import app.trailkeeper.core.Symbols
import app.trailkeeper.core.Tapped
import org.mapsforge.core.model.LatLong
import org.mapsforge.core.model.Tag
import org.mapsforge.core.util.MercatorProjection
import org.mapsforge.map.android.graphics.AndroidGraphicFactory
import java.util.zip.ZipInputStream
import kotlin.math.cos
import kotlin.math.hypot
import org.mapsforge.core.model.Tile as MapTile

/** Looks up what is under your finger in the downloaded map. Nothing is prepared or kept, so it costs nothing until you tap. */
object WhatIs {
    private lateinit var ctx: Context
    private val symbolsIn = Outdoors.Said { Symbols(ctx.assets.open("symbols.json").bufferedReader().use { it.readText() }) }
    val symbols: Symbols get() = symbolsIn.get()
    fun init(c: Context) { ctx = c.applicationContext }

    /** The symbol pictures of the map style, read once when a page or answer needs them. */
    private val drawings: Map<String, ByteArray> by lazy {
        val want = symbols.all.map { it.icon }.toSet(); val out = HashMap<String, ByteArray>()
        ZipInputStream(ctx.assets.open("style.zip").buffered()).use { z -> while (true) { val e = z.nextEntry ?: break; val n = e.name.substringAfterLast('/'); if (n in want) out[e.name] = z.readBytes() } }
        out
    }
    private val pictures = HashMap<String, Bitmap?>()
    /** [size] is the height in pixels. */
    fun picture(s: MapSymbol, size: Int, style: MapStyle): Bitmap? = synchronized(pictures) {
        pictures.getOrPut("${style.icons}/${s.icon} $size") { (drawings["${style.icons}/${s.icon}"] ?: drawings["ele-res/${s.icon}"] ?: drawings["lm-res/${s.icon}"])?.let { b -> runCatching { AndroidGraphicFactory.getBitmap(AndroidGraphicFactory.INSTANCE.renderSvg(b.inputStream(), 1f, 0, size, 100, (style.icons + s.icon).hashCode())) }.getOrNull() } }
    }

    private fun tags(l: List<Tag>) = l.associate { it.key to it.value }
    /** What is within [reach] metres of [p]: the nearest symbol, or else the nearest trail. */
    fun at(maps: OwnMaps, p: GeoPoint, zoom: Int, reach: Double, layers: Set<MapLayer>, hidden: Set<String>, style: MapStyle): Tapped? {
        val z = zoom.coerceAtMost(17).toByte(); val up = reach / 111_000; val side = up / cos(Math.toRadians(p.lat)); val on = Switches.layer(layers)
        val first = MapTile(MercatorProjection.longitudeToTileX(p.lon - side, z), MercatorProjection.latitudeToTileY(p.lat + up, z), z, 256); val last = MapTile(MercatorProjection.longitudeToTileX(p.lon + side, z), MercatorProjection.latitudeToTileY(p.lat - up, z), z, 256)
        val here = if (first == last) maps.readMapData(first) else maps.readMapData(first, last)
        // Metres on a flat piece of earth around your finger.
        val ky = 111_195.0; val kx = ky * cos(Math.toRadians(p.lat))
        fun x(l: LatLong) = (l.longitude - p.lon) * kx
        fun y(l: LatLong) = (l.latitude - p.lat) * ky
        fun line(w: Array<Array<LatLong>>): Double { var best = Double.MAX_VALUE
            for (part in w) for (i in 1 until part.size) { val ax = x(part[i - 1]); val ay = y(part[i - 1]); val dx = x(part[i]) - ax; val dy = y(part[i]) - ay; val n = dx * dx + dy * dy; val t = if (n == 0.0) 0.0 else (-(ax * dx + ay * dy) / n).coerceIn(0.0, 1.0); best = minOf(best, hypot(ax + t * dx, ay + t * dy)) }
            return best }
        var best: Tapped? = null; var near = reach
        for (n in here.pois) { val d = hypot(x(n.position), y(n.position)); if (d < near) { val t = tags(n.tags); symbols.of(t, true, zoom, style.name, hidden, on)?.let { near = d; best = Symbols.place(it, t, GeoPoint(n.position.latitude, n.position.longitude)) } } }
        for (w in here.ways) {
            val at = w.labelPosition ?: w.latLongs.firstOrNull()?.takeIf { it.isNotEmpty() }?.let { o -> LatLong((o.minOf { it.latitude } + o.maxOf { it.latitude }) / 2, (o.minOf { it.longitude } + o.maxOf { it.longitude }) / 2) } ?: continue
            val d = hypot(x(at), y(at)); if (d < near) { val t = tags(w.tags); symbols.of(t, false, zoom, style.name, hidden, on)?.let { near = d; best = Symbols.place(it, t, GeoPoint(at.latitude, at.longitude)) } }
        }
        // A finger right on a trail means the trail, not the bus stop beside it.
        val sure = best != null && near < reach * 0.55; if (sure) return best
        // A trail matters more than the cliff or cable car beside it, so it wins when both are about as close.
        var trail: Tapped? = null; var trailAt = reach * 0.7; var beside: Tapped? = null; var besideAt = reach * 0.5
        for (w in here.ways) {
            val t = tags(w.tags); if (zoom >= 13) Symbols.trail(t, p)?.let { val d = line(w.latLongs) - if ("hknetwork" in t || "sac_scale" in t) reach / 10 else 0.0; if (d < trailAt) { trailAt = d; trail = it } }
            symbols.along(t, zoom, style.name, hidden, on)?.let { val d = line(w.latLongs); if (d < besideAt) { besideAt = d; beside = Symbols.place(it, t, p) } }
        }
        return if (best != null && !(trail != null && trailAt < reach * 0.3)) best else trail ?: beside
    }
}
