package app.trailkeeper.core

import java.nio.ByteBuffer

enum class SpotKind(private val one: String, private val many: String) {
    BIVOUAC(key("Bivouac or basic campsite"), key("Bivouacs and basic campsites")), SHELTER(key("Basic hut or shelter"), key("Basic huts and shelters")), HUT(key("Mountain hut"), key("Mountain huts"));
    val label get() = tr(one); val plural get() = tr(many)
}

data class Spot(val point: GeoPoint, val kind: SpotKind, val name: String, private val flags: Int) {
    private fun known(bit: Int): Boolean? = if (flags and bit != 0) true else if (flags and (bit shl 1) != 0) false else null
    val fee get() = known(1); val fire get() = known(4); val water get() = known(16)
    val booking get() = flags and 64 != 0; val permit get() = flags and 128 != 0
    /** Only what the map data really says. Silence is not a promise. */
    fun facts(): List<String> = listOfNotNull(
        if (booking) tr("Booking required") else null, if (permit) tr("Only with a permit, or for customers") else null,
        fee?.let { if (it) tr("Costs money") else tr("Free") }, fire?.let { if (it) tr("Campfire allowed at the site") else tr("No campfires") },
        water?.let { if (it) tr("Drinking water") else tr("No drinking water") },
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
    fun closest(p: GeoPoint, k: SpotKind, n: Int): List<Spot> = Kinds.closest(p, n, size, { b.getInt(lat + 4 * it) / 1e5 }, { lon(it) }) { b.get(kind + it).toInt() == k.ordinal }.map { get(it) }
    fun near(p: GeoPoint, meters: Double, kinds: Set<SpotKind>): Spot? {
        val dLat = meters / 111_000; val dLon = dLat / Math.cos(Math.toRadians(p.lat)).coerceAtLeast(0.05)
        return find(p.lat - dLat, p.lon - dLon, p.lat + dLat, p.lon + dLon, kinds).minByOrNull { distanceM(it.point, p) }?.takeIf { distanceM(it.point, p) <= meters }
    }
    /** Places whose name has a word that starts with [folded], see [Fold]. The closest to [around] first. */
    fun named(folded: String, around: GeoPoint?, max: Int): List<Spot> {
        if (folded.length < 2) return emptyList()
        // Most names fail on the first letter. Only the rest is worth making a text for.
        val first = folded[0]; val out = ArrayList<Spot>()
        for (i in 0 until size) {
            val from = b.getInt(off + 4 * i); val to = b.getInt(off + 4 * i + 4); if (to - from < folded.length) continue; var hit = false; var start = true
            for (k in from until to) { val c = b.get(text + k).toInt(); if (c < 0 || (start && (c or 32) == first.code) || (start && c == first.code)) { hit = true; break }; start = c == 32 || c == 45 || c == 40 || c == 39 || c == 47 }
            if (!hit) continue; val n = Fold.of(String(b.array(), text + from, to - from)); if (n.startsWith(folded) || " $folded" in n) out.add(get(i))
        }
        return (if (around == null) out else out.sortedBy { distanceM(around, it.point) }).take(max)
    }
    private companion object { const val LON = 8 }
}
