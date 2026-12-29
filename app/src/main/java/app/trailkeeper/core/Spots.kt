package app.trailkeeper.core

import java.nio.ByteBuffer

enum class SpotKind(val label: String, val plural: String) {
    BIVOUAC("Bivouac or basic campsite", "Bivouacs and basic campsites"), SHELTER("Basic hut or shelter", "Basic huts and shelters"), HUT("Mountain hut", "Mountain huts")
}

data class Spot(val point: GeoPoint, val kind: SpotKind, val name: String, private val flags: Int) {
    private fun known(bit: Int): Boolean? = if (flags and bit != 0) true else if (flags and (bit shl 1) != 0) false else null
    val fee get() = known(1); val fire get() = known(4); val water get() = known(16)
    val booking get() = flags and 64 != 0; val permit get() = flags and 128 != 0
    /** Only what the map data really says. Silence is not a promise. */
    fun facts(): List<String> = listOfNotNull(
        if (booking) "Booking required" else null, if (permit) "Only with a permit, or for customers" else null,
        fee?.let { if (it) "Costs money" else "Free" }, fire?.let { if (it) "Campfire allowed at the site" else "No campfires" },
        water?.let { if (it) "Drinking water" else "No drinking water" },
    )
}

/** Every known bivouac, shelter and hut in the world, sorted by longitude and read straight from bytes to save memory. */
class SpotIndex(bytes: ByteArray) {
    private val b = ByteBuffer.wrap(bytes)
    val size: Int
    private val lat: Int; private val off: Int; private val kind: Int; private val flag: Int; private val text: Int
    init {
        require(b.getInt(0) == 0x544B5331) { "not a spots file" }
        size = b.getInt(4); lat = LON + 4 * size; off = lat + 4 * size; kind = off + 4 * (size + 1); flag = kind + size; text = flag + size
    }
    private fun lon(i: Int) = b.getInt(LON + 4 * i) / 1e5
    private fun firstFrom(v: Double): Int { var lo = 0; var hi = size; while (lo < hi) { val m = (lo + hi) ushr 1; if (lon(m) < v) lo = m + 1 else hi = m }; return lo }
    private fun get(i: Int): Spot {
        val from = b.getInt(off + 4 * i); val to = b.getInt(off + 4 * i + 4)
        return Spot(GeoPoint(b.getInt(lat + 4 * i) / 1e5, lon(i)), SpotKind.entries[b.get(kind + i).toInt()], String(b.array(), text + from, to - from), b.get(flag + i).toInt() and 0xFF)
    }
    fun find(south: Double, west: Double, north: Double, east: Double, kinds: Set<SpotKind>, max: Int = Int.MAX_VALUE): List<Spot> {
        val out = ArrayList<Spot>(); var i = firstFrom(west)
        while (i < size && lon(i) <= east && out.size < max) {
            val la = b.getInt(lat + 4 * i) / 1e5
            if (la in south..north && SpotKind.entries[b.get(kind + i).toInt()] in kinds) out.add(get(i)); i++
        }
        return out
    }
    fun near(p: GeoPoint, meters: Double, kinds: Set<SpotKind>): Spot? {
        val dLat = meters / 111_000; val dLon = dLat / Math.cos(Math.toRadians(p.lat)).coerceAtLeast(0.05)
        return find(p.lat - dLat, p.lon - dLon, p.lat + dLat, p.lon + dLon, kinds).minByOrNull { distanceM(it.point, p) }?.takeIf { distanceM(it.point, p) <= meters }
    }
    private companion object { const val LON = 8 }
}
