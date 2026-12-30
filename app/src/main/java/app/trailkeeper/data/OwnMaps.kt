package app.trailkeeper.data

import app.trailkeeper.core.Area
import app.trailkeeper.core.Tile
import org.mapsforge.map.datastore.MapDataStore
import org.mapsforge.map.datastore.MapReadResult
import org.mapsforge.map.datastore.MultiMapDataStore
import org.mapsforge.map.reader.MapFile
import java.io.File
import org.mapsforge.core.model.Tile as MapTile

/**
 * All downloaded maps as one. Country maps overlap for tens of kilometres, and reading them all for every square costs a multiple of the time.
 * So a square comes from a single map whenever one has all of it. Only squares on a border are put together.
 */
class OwnMaps(maps: List<InstalledMap>) : MultiMapDataStore(DataPolicy.DEDUPLICATE) {
    /** The smallest map first: usually the one someone downloaded for that place. */
    private val all = maps.sortedBy { it.box.latitudeSpan * it.box.longitudeSpan }.mapNotNull { m -> runCatching { m to MapFile(m.file) }.getOrNull() }
    init { all.forEach { (_, f) -> addMapDataStore(f, false, false) } }

    private fun pick(first: MapTile, last: MapTile): List<MapDataStore> {
        val a = Tile(first.zoomLevel.toInt(), first.tileX, first.tileY).area; val b = Tile(last.zoomLevel.toInt(), last.tileX, last.tileY).area; val touched = ArrayList<MapDataStore>()
        for ((m, f) in all) {
            var hit = 0
            for (i in 0..STEPS) for (j in 0..STEPS) if (m.covers(b.south + (a.north - b.south) * i / STEPS, a.west + (b.east - a.west) * j / STEPS)) hit++
            if (hit == (STEPS + 1) * (STEPS + 1)) return listOf(f); if (hit > 0) touched.add(f)
        }
        return touched
    }
    private fun read(first: MapTile, last: MapTile, from: (MapDataStore) -> MapReadResult?): MapReadResult {
        val maps = pick(first, last); if (maps.size == 1) return from(maps[0]) ?: MapReadResult()
        val out = MapReadResult(); var water = maps.isNotEmpty()
        for (m in maps) { val r = from(m) ?: continue; water = water && r.isWater; out.add(r) }
        // Both maps have the land around their border, and drawing it twice would make it look bold.
        val ways = LinkedHashSet(out.ways); val places = LinkedHashSet(out.pois); return MapReadResult().apply { this.ways.addAll(ways); pois.addAll(places); isWater = water }
    }
    override fun readMapData(t: MapTile) = read(t, t) { it.readMapData(t) }
    override fun readMapData(a: MapTile, b: MapTile) = read(a, b) { it.readMapData(a, b) }
    override fun readNamedItems(t: MapTile) = read(t, t) { it.readNamedItems(t) }
    override fun readNamedItems(a: MapTile, b: MapTile) = read(a, b) { it.readNamedItems(a, b) }
    override fun readPoiData(t: MapTile) = read(t, t) { it.readPoiData(t) }
    override fun readPoiData(a: MapTile, b: MapTile) = read(a, b) { it.readPoiData(a, b) }
    private companion object { const val STEPS = 6 }
}

/** Squares that were drawn before, on the phone's storage. */
object Drawn {
    const val KEEP = 1500
    /**
     * Throws away only the squares that a new map or new relief changes. [parts] says what the picture is made of, and where on earth each part lies.
     * Anything else that changes the look gets a folder of its own.
     */
    fun update(dir: File, parts: Map<String, Area>) {
        dir.mkdirs(); val list = File(dir, "made-of.txt")
        // Where each part lies is kept too, as a deleted map can no longer tell.
        val before = runCatching { list.readLines().associate { l -> val p = l.split('\t'); p[0] to Area(p[1].toDouble(), p[2].toDouble(), p[3].toDouble(), p[4].toDouble()) } }.getOrDefault(emptyMap())
        val changed = (parts - before.keys).values + (before - parts.keys).values
        if (changed.isNotEmpty()) dir.walkTopDown().filter { it.extension == "tile" }.toList().forEach { f -> val t = tile(f); if (t == null || changed.any { touches(t.area, it) }) f.delete() }
        if (changed.isNotEmpty() || !list.exists()) list.writeText(parts.entries.joinToString("\n") { (k, a) -> "$k\t${a.south}\t${a.west}\t${a.north}\t${a.east}" })
    }
    internal fun tile(f: File): Tile? { val x = f.parentFile ?: return null; return Tile(x.parentFile?.name?.toIntOrNull() ?: return null, x.name.toIntOrNull() ?: return null, f.nameWithoutExtension.toIntOrNull() ?: return null) }
    /** With some room, as names and shading reach over the edge. */
    internal fun touches(t: Area, a: Area): Boolean { val h = (t.north - t.south) / 4; val w = (t.east - t.west) / 4; return t.south - h < a.north && t.north + h > a.south && t.west - w < a.east && t.east + w > a.west }
}
