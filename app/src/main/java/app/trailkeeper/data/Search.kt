package app.trailkeeper.data

import android.content.Context
import app.trailkeeper.core.Fold
import app.trailkeeper.core.GeoPoint
import app.trailkeeper.core.Place
import app.trailkeeper.core.PlaceIndex
import app.trailkeeper.core.PlaceKind
import app.trailkeeper.core.Plan
import app.trailkeeper.core.distanceM
import app.trailkeeper.core.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.mapsforge.core.util.MercatorProjection
import java.lang.ref.SoftReference
import org.mapsforge.core.model.Tile as MapTile

/** Finds places by name without signal: in the list inside the app, among the huts and bivouacs, and on your downloaded maps around where you look. */
object Search {
    private lateinit var ctx: Context
    fun init(c: Context) { ctx = c.applicationContext }
    /** Tens of megabytes, and only needed while you search. Android may take them back at any time. */
    private var kept: SoftReference<PlaceIndex>? = null
    @Synchronized private fun index() = kept?.get() ?: PlaceIndex(ctx.assets.open("places.bin").use { it.readBytes() }).also { kept = SoftReference(it) }
    /** Gets the list ready while the keyboard opens. */
    suspend fun warm() { withContext(Dispatchers.Default) { runCatching { index() } } }

    suspend fun places(q: String, around: GeoPoint?): List<Place> = withContext(Dispatchers.Default) {
        PlaceIndex.position(q)?.let { return@withContext listOf(Place(app.trailkeeper.core.Format.decimal(it.lat, it.lon), null, it, PlaceKind.SPOT, detail = tr("Position"))) }
        val huts = Outdoors.spots.value?.named(Fold.of(q), around, 12).orEmpty().map { Place(it.name, null, it.point, PlaceKind.SPOT, detail = it.kind.label) }
        val all = index().find(q, around)
        // Huts close by are what a walker looks for. Those on another continent go to the end.
        val (near, far) = huts.partition { around != null && distanceM(around, it.point) < 60_000 }; (near.take(4) + all + near.drop(4) + far.take(4)).distinctBy { "${Fold.of(it.name)} ${(it.point.lat * 50).toInt()} ${(it.point.lon * 50).toInt()}" }
    }
    /** Names on the downloaded map, which has every hamlet, spring and rock. Reads the squares around [p], about ten kilometres each way. */
    suspend fun onMap(q: String, p: GeoPoint): List<Place> = withContext(Dispatchers.IO) {
        val f = Fold.of(q); val maps = Maps.installed.value.filter { it.covers(p) }; if (f.length < 2 || maps.isEmpty()) return@withContext emptyList()
        runCatching {
            val store = OwnMaps(maps); val out = LinkedHashMap<String, Place>()
            try {
                val z: Byte = 14; val x = MercatorProjection.longitudeToTileX(p.lon, z); val y = MercatorProjection.latitudeToTileY(p.lat, z); val symbols = WhatIs.symbols; val on: (String) -> Boolean = { true }; val style = Prefs.options.value.style.name
                for (r in 0..3) for (i in -r..r) for (j in -r..r) {
                    if (maxOf(Math.abs(i), Math.abs(j)) != r) continue
                    val n = (1 shl z.toInt()) - 1; if (x + i * 2 !in 0 until n || y + j * 2 !in 0 until n) continue
                    val d = store.readNamedItems(MapTile(x + i * 2, y + j * 2, z, 256), MapTile(x + i * 2 + 1, y + j * 2 + 1, z, 256))
                    fun add(tags: List<org.mapsforge.core.model.Tag>, lat: Double, lon: Double, node: Boolean) {
                        val name = tags.firstOrNull { it.key == "name" }?.value ?: return; val t = Fold.of(name); if (!t.startsWith(f) && " $f" !in t) return
                        val map = tags.associate { it.key to it.value }; val what = symbols.of(map, node, 17, style, on = on)?.name ?: (if ("place" in map) tr("Village or hamlet") else if ("natural" in map) tr("In nature") else if ("highway" in map) tr("Road or path") else tr("On the map"))
                        out.putIfAbsent("$t $what", Place(name, null, GeoPoint(lat, lon), PlaceKind.MAP, detail = what))
                    }
                    d.pois.forEach { add(it.tags, it.position.latitude, it.position.longitude, true) }
                    d.ways.forEach { w -> val c = w.labelPosition ?: w.latLongs.firstOrNull()?.let { l -> l.getOrNull(l.size / 2) } ?: return@forEach; add(w.tags, c.latitude, c.longitude, false) }
                    if (out.size > 40) break
                }
            } finally { store.close() }
            out.values.sortedBy { distanceM(p, it.point) }.take(15)
        }.getOrDefault(emptyList())
    }

    private val WEIGHT = mapOf("city" to 0.8, "town" to 0.8, "village" to 1.0, "hamlet" to 1.6)
    /** The village nearest to [p] on a downloaded map, so a route gets a name you can read on that map. */
    private fun village(maps: List<InstalledMap>, p: GeoPoint): String? = runCatching {
        val own = maps.filter { it.covers(p) }; if (own.isEmpty()) return null; val store = OwnMaps(own)
        try {
            val z: Byte = 14; val n = (1 shl z.toInt()) - 1; val x = MercatorProjection.longitudeToTileX(p.lon, z); val y = MercatorProjection.latitudeToTileY(p.lat, z)
            store.readPoiData(MapTile((x - 2).coerceIn(0, n), (y - 2).coerceIn(0, n), z, 256), MapTile((x + 2).coerceIn(0, n), (y + 2).coerceIn(0, n), z, 256)).pois.mapNotNull { o ->
                val name = o.tags.firstOrNull { it.key == "name" }?.value ?: return@mapNotNull null; val w = WEIGHT[o.tags.firstOrNull { it.key == "place" }?.value] ?: return@mapNotNull null
                name to distanceM(p, GeoPoint(o.position.latitude, o.position.longitude)) * w
            }.minByOrNull { it.second }?.first
        } finally { store.close() }
    }.getOrNull()

    /** A name for a route you drew, such as "Round walk Dochamps". Empty when there is nothing near to name it after. */
    suspend fun nameFor(p: Plan): String = withContext(Dispatchers.Default) {
        runCatching {
            val line = p.line; if (line.size < 2) return@runCatching ""; val i = index()
            val maps = Maps.installed.value; fun town(q: GeoPoint) = village(maps, q) ?: i.near(q, 6000.0, PlaceKind.TOWN)?.name
            val round = p.loop; val far = if (round) line.maxBy { distanceM(line.first(), it) } else line.last()
            val top = line.filter { it.ele != null }.maxByOrNull { it.ele!! }?.let { i.near(it, 250.0, PlaceKind.PEAK, PlaceKind.PASS)?.name }
            val a = town(line.first()); val b = top ?: town(far)
            when { a == null && b == null -> ""; round && (b == null || a == b) -> tr("Round walk {0}", a ?: b); round && a != null -> tr("Round walk {0}, {1}", a, b); a == null || a == b -> b ?: a!!; else -> "$a – $b" }
        }.getOrDefault("")
    }
    /** Words for what a place is, for under its name. */
    fun about(p: Place): String = when (p.kind) {
        PlaceKind.TOWN -> java.util.Locale.Builder().setRegion(p.country.takeIf { it != "--" } ?: "").build().getDisplayCountry(app.trailkeeper.core.Words.lang.locale)
        PlaceKind.PEAK -> listOfNotNull(tr("Mountain"), if (p.size > 0) app.trailkeeper.core.Format.height(p.size.toDouble()) else null).joinToString(", ")
        PlaceKind.PASS -> listOfNotNull(tr("Mountain pass"), if (p.size > 0) app.trailkeeper.core.Format.height(p.size.toDouble()) else null).joinToString(", ")
        else -> p.detail
    }
}
