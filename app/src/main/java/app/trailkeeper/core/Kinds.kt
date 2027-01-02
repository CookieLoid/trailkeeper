package app.trailkeeper.core

import java.util.PriorityQueue

/** A kind of place you can search for, such as drinking water. [spot], [tall] and [mark] are the worldwide lists in the app that also have it. */
class Kind(val name: String, val symbol: MapSymbol?, val spot: SpotKind?, val tall: TallKind?, val mark: MarkKind?)

object Kinds {
    private val SPOTS = mapOf("alpine_hut" to SpotKind.HUT, "shelter" to SpotKind.SHELTER)
    fun all(symbols: List<MapSymbol>): List<Kind> = symbols.map { s -> Kind(s.name, s, SPOTS[s.id], TallKind.entries.find { it.symbol == s.id }, MarkKind.entries.find { it.symbol == s.id }) } + Kind(SpotKind.BIVOUAC.label, null, SpotKind.BIVOUAC, null, null)

    /** The kinds that fit what someone typed, the best first. "drink water", "water drinking" and "drinkwater" all find drinking water. English words work in every language. */
    fun find(q: String, all: List<Kind>): List<Kind> {
        val f = Fold.of(q); if (f.length < 3) return emptyList(); val words = f.split(' '); val tight = f.replace(" ", "")
        fun rank(name: String): Int { val own = name.split(' ')
            return when { name == f -> 0; name.startsWith(f) -> 1; words.all { w -> own.any { it.startsWith(w) } } -> 2; tight.length > 3 && tight in name.replace(" ", "") -> 3; else -> 9 } }
        return all.map { k -> k to minOf(rank(Fold.of(k.name)), (k.symbol?.let { rank(it.id.removePrefix("pt_").replace('_', ' ')) } ?: 9).let { if (it == 9) 9 else it + 4 }) }.filter { it.second < 9 }.sortedBy { it.second }.map { it.first }.distinctBy { it.name }
    }

    /** The [n] closest of a long list, as positions in that list. */
    internal inline fun closest(p: GeoPoint, n: Int, size: Int, lat: (Int) -> Double, lon: (Int) -> Double, fits: (Int) -> Boolean): List<Int> {
        val best = PriorityQueue<Pair<Double, Int>>(compareByDescending { it.first }); val k = Math.cos(Math.toRadians(p.lat))
        for (i in 0 until size) { if (!fits(i)) continue
            var x = Math.abs(lon(i) - p.lon); if (x > 180) x = 360 - x; x *= k; val y = lat(i) - p.lat; val d = x * x + y * y
            if (best.size < n) best.add(d to i) else if (d < best.peek()!!.first) { best.poll(); best.add(d to i) } }
        return best.sortedBy { it.first }.map { it.second }
    }
}
