package app.trailkeeper.data

import app.trailkeeper.core.GeoPoint
import app.trailkeeper.core.Kind
import app.trailkeeper.core.Kinds
import app.trailkeeper.core.Place
import app.trailkeeper.core.PlaceKind
import app.trailkeeper.core.Symbols
import app.trailkeeper.core.distanceM
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import org.mapsforge.core.model.Tag
import org.mapsforge.core.util.MercatorProjection
import kotlin.math.abs
import kotlin.math.cos
import org.mapsforge.core.model.Tile as MapTile

/** The closest places of one kind: on your downloaded maps, and from the worldwide lists in the app. Without signal, and only while you look at the answer. */
object Nearby {
    /** [withinM] is how far around you everything has been read. [world] is true when a worldwide list has this kind, and [maps] when a downloaded map reaches there. */
    class Found(val places: List<Place>, val withinM: Double, val done: Boolean, val world: Boolean, val maps: Boolean)
    private const val WANT = 15; private const val FAR = 25_000.0; private const val PATIENCE = 20_000L

    fun find(k: Kind, p: GeoPoint): Flow<Found> = flow {
        val out = ArrayList<Place>()
        fun add(name: String?, at: GeoPoint, facts: List<String>, line: Boolean = false) {
            // A place can be on two maps and in a list as well, and a building is cut in pieces at the edge of a square.
            val title = name?.ifBlank { null } ?: k.name; val i = out.indexOfFirst { abs(it.point.lat - at.lat) < 0.01 && distanceM(it.point, at) < if (line && it.name == title) 1000 else if (it.name == title && title != k.name) 150 else 30 }
            val new = Place(title, null, at, PlaceKind.MAP, detail = (listOfNotNull(k.name.takeIf { it != title }) + facts).joinToString(", "))
            // A cable or a path comes in many pieces. One line in the list is enough, for the point that is closest to you.
            if (i < 0) out.add(new) else if (line && out[i].name == title) { if (distanceM(p, at) < distanceM(p, out[i].point)) out[i] = new } else if (out[i].name == k.name && title != k.name) out[i] = new
        }
        k.spot?.let { s -> Outdoors.spots.value?.closest(p, s, WANT)?.forEach { add(it.name, it.point, it.facts()) } }
        k.tall?.let { t -> Outdoors.tall.value?.closest(p, t, WANT)?.forEach { add(null, it.point, it.facts) } }
        k.mark?.let { m -> Outdoors.marks?.closest(p, m, WANT)?.forEach { add(null, it.point, emptyList()) } }
        val world = out.isNotEmpty(); val maps = Maps.installed.value; val s = k.symbol; val z: Byte = 14; val n = 1 shl z.toInt(); val size = 40_075_016.0 * cos(Math.toRadians(p.lat)) / n
        fun now(within: Double, done: Boolean, read: Boolean) = Found(out.sortedBy { distanceM(p, it.point) }.take(WANT * 2), within, done, world, read)
        if (s == null || maps.isEmpty()) { emit(now(0.0, true, false)); return@flow }
        if (world) emit(now(0.0, false, false))
        val store = OwnMaps(maps); val symbols = WhatIs.symbols; val now = Prefs.options.value.style.name; val style = if (symbols.layers(now, s.id).isNotEmpty()) now else MapStyle.entries.first { it.name != now }.name
        val fits = symbols.finder(s, style); val until = System.currentTimeMillis() + PATIENCE; var read = false
        fun tags(l: List<Tag>) = l.associate { it.key to it.value }
        try {
            val x0 = MercatorProjection.longitudeToTileX(p.lon, z); val y0 = MercatorProjection.latitudeToTileY(p.lat, z); var r = 0
            while (true) {
                for (j in -r..r) for (i in -r..r) {
                    if (maxOf(abs(i), abs(j)) != r) continue; val x = Math.floorMod(x0 + i, n); val y = y0 + j; if (y !in 0 until n) continue
                    val at = GeoPoint(MercatorProjection.tileYToLatitude(y.toLong(), z) * 0.5 + MercatorProjection.tileYToLatitude(y + 1L, z) * 0.5, (x + 0.5) / n * 360 - 180); if (maps.none { it.covers(at) }) continue
                    // Level 17 has everything, and eight by eight of those squares are one of ours.
                    val d = runCatching { store.readMapData(MapTile(x * 8, y * 8, 17, 256), MapTile(x * 8 + 7, y * 8 + 7, 17, 256)) }.getOrNull() ?: continue; read = true
                    for (o in d.pois) { val t = tags(o.tags); if (fits(t, 'n')) add(t["name"], GeoPoint(o.position.latitude, o.position.longitude), Symbols.facts(t)) }
                    for (w in d.ways) { val t = tags(w.tags); val line = fits(t, 'l'); if (!line && !fits(t, 'w')) continue
                        val c = w.latLongs.firstOrNull()?.takeIf { it.isNotEmpty() } ?: continue
                        val g = if (line) c.map { GeoPoint(it.latitude, it.longitude) }.minBy { distanceM(p, it) } else w.labelPosition?.let { GeoPoint(it.latitude, it.longitude) } ?: GeoPoint((c.minOf { it.latitude } + c.maxOf { it.latitude }) / 2, (c.minOf { it.longitude } + c.maxOf { it.longitude }) / 2)
                        add(t["name"], g, Symbols.facts(t), line) }
                }
                // Around the middle square everything up to this far has been read now, so nothing closer can follow.
                val sure = r * size; val done = out.count { distanceM(p, it.point) <= sure } >= WANT || sure >= FAR || System.currentTimeMillis() > until
                emit(now(sure, done, read)); if (done) break; r++
            }
        } finally { store.close() }
    }.flowOn(Dispatchers.IO)
}
