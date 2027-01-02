package app.trailkeeper.core

import java.text.Normalizer

enum class PlaceKind { TOWN, PEAK, PASS, SPOT, MAP }
/** Something you can search for. [alias] is its name in the language you typed, when that is another one. [detail] is a country code, a height or what kind of place it is. */
data class Place(val name: String, val alias: String?, val point: GeoPoint, val kind: PlaceKind, val country: String = "", /** Inhabitants in steps, or the height of a mountain in metres. */ val size: Int = 0, val detail: String = "")

/** Makes different spellings equal: "Liège", "liege" and "LIEGE" are the same for someone typing on a cold mountain. */
object Fold {
    private val special = mapOf('ß' to "ss", 'æ' to "ae", 'œ' to "oe", 'ø' to "o", 'đ' to "d", 'ł' to "l", 'þ' to "th", 'ð' to "d", 'ı' to "i", 'ħ' to "h")
    private fun slow(c: Char): String { val l = c.lowercaseChar(); special[l]?.let { return it }; return Normalizer.normalize(l.toString(), Normalizer.Form.NFD).filter { it.isLetterOrDigit() }.ifEmpty { " " } }
    private val table = Array(0x250) { slow(it.toChar()) }
    fun of(c: Char): String = if (c.code < 0x250) table[c.code] else slow(c)
    fun of(s: String): String = buildString { s.forEach { c -> if (c != '\'' && c != '’') append(of(c)) } }.trim().replace(Regex(" +"), " ")
}

/**
 * Towns, villages, mountains and passes from GeoNames, all in the app. Every search simply goes through all of them: that takes a few hundredths of a second
 * and needs no index that would double the size. Names are kept as bytes, in the spelling that [Fold] makes.
 */
class PlaceIndex(private val data: ByteArray) {
    val size: Int; private val countries: List<String>
    private val at: IntArray; private val lat: IntArray; private val lon: IntArray
    /** All names folded, each after a zero. [owner] says which place each belongs to. */
    private val text: ByteArray; private val from: IntArray; private val owner: IntArray
    private var end = 0; private var names = 0

    init {
        require(data.size > 12 && String(data, 0, 4) == "TKP1") { "not a places file" }
        fun int(i: Int) = ((data[i].toInt() and 255) shl 24) or ((data[i + 1].toInt() and 255) shl 16) or ((data[i + 2].toInt() and 255) shl 8) or (data[i + 3].toInt() and 255)
        size = int(4); val n = int(8); countries = List(n) { String(data, 12 + 2 * it, 2) }; var p = 12 + 2 * n
        fun number(): Int { var v = 0; var s = 0; while (true) { val b = data[p++].toInt(); v = v or ((b and 127) shl s); if (b >= 0) return v; s += 7 } }
        fun signed() = number().let { if (it and 1 == 0) it ushr 1 else -((it + 1) ushr 1) }
        at = IntArray(size); lat = IntArray(size); lon = IntArray(size); var t = ByteArray(data.size + data.size / 4); var o = IntArray(size + size / 4); var f = IntArray(o.size); var la = 0; var lo = 0
        for (i in 0 until size) {
            at[i] = p; val more = (data[p].toInt() and 255) ushr 2; p += 2; la += signed(); lo += signed(); lat[i] = la; lon[i] = lo; number()
            repeat(more + 1) {
                val len = data[p++].toInt() and 255; if (names == o.size) { o = o.copyOf(names * 2); f = f.copyOf(names * 2) }; if (end + len * 3 + 2 > t.size) t = t.copyOf(t.size * 2)
                o[names] = i; f[names++] = end; end = fold(p, len, t, end); p += len
            }
        }
        check(p == data.size) { "places do not end where they should" }; text = t; owner = o; from = f
    }
    /** Straight from bytes to bytes, as making a text for each of these names would take seconds. */
    private fun fold(p: Int, len: Int, out: ByteArray, start: Int): Int {
        var e = start; var i = p; val stop = p + len; var space = true
        while (i < stop) {
            val b = data[i].toInt(); val c: Int
            if (b >= 0) { c = b; i++ } else if (b and 0xE0 == 0xC0) { c = ((b and 31) shl 6) or (data[i + 1].toInt() and 63); i += 2 } else { c = ((b and 15) shl 12) or ((data[i + 1].toInt() and 63) shl 6) or (data[i + 2].toInt() and 63); i += if (b and 0xF8 == 0xF0) 4 else 3 }
            if (c in 'a'.code..'z'.code || c in '0'.code..'9'.code) { out[e++] = c.toByte(); space = false; continue }
            if (c in 'A'.code..'Z'.code) { out[e++] = (c + 32).toByte(); space = false; continue }
            // Remembered as a mark of its own: then both "alpe d'huez" and "lalpe dhuez" find L'Alpe d'Huez.
            if (c == '\''.code || c == '’'.code) { if (e > start && !space) { out[e++] = QUOTE; space = false }; continue }
            for (x in Fold.of(c.toChar())) if (x == ' ') { if (!space) { out[e++] = 32; space = true } } else { out[e++] = x.code.toByte(); space = false }
        }
        if (e > start && out[e - 1] == 32.toByte()) e--; out[e++] = 0; return e
    }
    private fun lived(i: Int): Boolean { var p = at[i] + 2; repeat(2) { while (data[p++] < 0) Unit }; return data[p].toInt() != 0 }
    private fun read(i: Int, alias: Int): Place {
        var p = at[i]; val kind = data[p].toInt() and 3; val country = countries[data[p + 1].toInt() and 255]; p += 2
        fun number(): Int { var v = 0; var s = 0; while (true) { val b = data[p++].toInt(); v = v or ((b and 127) shl s); if (b >= 0) return v; s += 7 } }
        number(); number(); val size = number(); fun name(): String { val n = data[p++].toInt() and 255; return String(data, p, n).also { p += n } }
        val main = name(); var other: String? = null; repeat(alias) { other = name() }
        return Place(main, other, GeoPoint(lat[i] / 5000.0, lon[i] / 5000.0), PlaceKind.entries[kind], country, size)
    }

    /**
     * Best first. The start of a name beats a later word, a whole name beats a longer one, and big or near places beat others.
     * [around] is the middle of the map: who looks at the Ardennes means La Roche there.
     */
    fun find(query: String, around: GeoPoint?, max: Int = 30): List<Place> {
        val q = Fold.of(query).toByteArray(); if (q.size < 2) return emptyList()
        val first = q[0]; val scores = HashMap<Int, Pair<Double, Int>>(); var i = 0; val last = end - q.size
        while (i < last) {
            if (text[i] != first || (i > 0 && text[i - 1] > 32)) { i++; continue }
            var k = 1; var j = i + 1; while (k < q.size) { val c = text[j]; if (c == q[k]) { j++; k++ } else if (c == QUOTE) j++ else break }
            if (k < q.size) { i++; continue }
            var n = java.util.Arrays.binarySearch(from, 0, names, i); val begin = n >= 0; if (n < 0) n = -n - 2
            val who = owner[n]; val after = text[j].toInt(); val the = !begin && article(from[n], i); var alias = 0; while (n - alias > 0 && owner[n - alias - 1] == who) alias++
            val s = (if (begin) 40.0 else if (the) 36.0 else 0.0) + (if (after == 0) 30.0 else if (after <= 32) 12.0 else 0.0) + weight(who, around) - if (alias > 0) 1 else 0
            val old = scores[who]; if (old == null || old.first < s) scores[who] = s to alias
            i = j
        }
        return scores.entries.sortedByDescending { it.value.first }.take(max * 2).map { read(it.key, it.value.second) }.distinctBy { "${it.name} ${(it.point.lat * 20).toInt()} ${(it.point.lon * 20).toInt()}" }.take(max)
    }
    /** Nobody types the "La" of La Roche, so what follows it counts as the start of the name. */
    private fun article(a: Int, b: Int): Boolean = b - a <= 4 && String(text, a, b - a, Charsets.ISO_8859_1).dropLast(1) in ARTICLES
    private fun weight(i: Int, around: GeoPoint?): Double {
        var p = at[i]; val kind = data[p].toInt() and 3; p += 2; repeat(2) { while (data[p++] < 0) { } }; var v = 0; var s = 0; while (true) { val b = data[p++].toInt(); v = v or ((b and 127) shl s); if (b >= 0) break; s += 7 }
        val big = if (kind == 0) v * 3.0 else v / 250.0
        // Ten kilometres away is as good as next door. From there, each doubling of the distance counts less.
        val near = if (around == null) 0.0 else { val km = distanceM(around, GeoPoint(lat[i] / 5000.0, lon[i] / 5000.0)) / 1000; 36 - 6 * (Math.log(maxOf(10.0, km) / 10) / Math.log(2.0)).coerceAtMost(7.0) }
        return big + near
    }

    /** The closest place of these kinds, to give a route a name. A village people live in beats the name of a few farms a little closer by. */
    fun near(p: GeoPoint, meters: Double, vararg kinds: PlaceKind): Place? {
        val dLat = (meters / 111_000 * 5000).toInt(); val dLon = (dLat / Math.cos(Math.toRadians(p.lat)).coerceAtLeast(0.05)).toInt(); val la = (p.lat * 5000).toInt(); val lo = (p.lon * 5000).toInt(); var best = -1; var d = meters
        for (i in 0 until size) if (Math.abs(lat[i] - la) <= dLat && Math.abs(lon[i] - lo) <= dLon && kinds.any { it.ordinal == (data[at[i]].toInt() and 3) }) { val m = distanceM(p, GeoPoint(lat[i] / 5000.0, lon[i] / 5000.0)) * if (kinds[0] == PlaceKind.TOWN && lived(i)) 1 else if (kinds[0] == PlaceKind.TOWN) 4 else 1; if (m < d) { d = m; best = i } }
        return if (best < 0) null else read(best, 0)
    }

    companion object {
        private const val QUOTE: Byte = 1
        private val ARTICLES = setOf("la", "le", "les", "l", "de", "het", "t", "den", "der", "die", "das", "el", "los", "las", "il", "lo", "the", "am", "im")
        /** "50.2, 5.57" or "50.2 5.57", as on a rescue sign or in a guide book. */
        fun position(s: String): GeoPoint? {
            val m = Regex("""^\s*([+-]?\d{1,2}[.,]\d+)\s*[°]?\s*([NSns])?\s*[,; ]\s*([+-]?\d{1,3}[.,]\d+)\s*[°]?\s*([EWOewo])?\s*$""").find(s) ?: return null
            val lat = m.groupValues[1].replace(',', '.').toDouble() * if (m.groupValues[2].equals("s", true)) -1 else 1; val lon = m.groupValues[3].replace(',', '.').toDouble() * if (m.groupValues[4].equals("w", true)) -1 else 1
            return if (lat in -90.0..90.0 && lon in -180.0..180.0) GeoPoint(lat, lon) else null
        }
    }
}
