package app.trailkeeper.core

import java.util.Locale

data class MapEntry(val region: String, val file: String, val date: String, val size: String) {
    val title get() = file.removeSuffix(".zip").replace('_', ' ').replace('-', ' ')
    val url get() = "${MapCatalog.BASE}/$region/$file"
    val bytes: Long get() {
        val n = size.dropLast(1).toDoubleOrNull() ?: return size.toLongOrNull() ?: 0
        return (n * when (size.last()) { 'G' -> 1L shl 30; 'M' -> 1L shl 20; 'K' -> 1L shl 10; else -> 1L }).toLong()
    }
}

object MapCatalog {
    private var names: Pair<Lang, List<Pair<Regex, String>>>? = null
    /** The maps have English names. This puts the country in your own language, so you can find it the way you call it. */
    fun local(title: String): String {
        val l = Words.lang; if (l == Lang.EN) return title
        val n = names?.takeIf { it.first == l } ?: (l to Locale.getISOCountries().map { Locale.Builder().setRegion(it).build() }.map { it.getDisplayCountry(Locale.ENGLISH) to it.getDisplayCountry(l.locale) }.filter { it.first != it.second }.sortedByDescending { it.first.length }.map { Regex("\\b" + Regex.escape(it.first) + "\\b") to it.second }).also { names = it }
        for ((en, own) in n.second) if (en.containsMatchIn(title)) return title.replace(en, Regex.escapeReplacement(own)); return title
    }
    fun matches(title: String, typed: String) = Fold.of(typed).let { q -> q in Fold.of(title) || q in Fold.of(local(title)) }
    const val BASE = "https://osm.mathematik.tu-darmstadt.de/pub/openstreetmap/openandromaps/mapsV5"
    val regions = listOf(
        "europe" to key("Europe"), "germany" to key("Germany"), "africa" to key("Africa"), "asia" to key("Asia"), "china" to key("China"),
        "russia" to key("Russia"), "usa" to key("USA"), "canada" to key("Canada"), "southamerica" to key("Latin America"), "oceania" to key("Oceania"),
    )
    private val row = Regex("""href="([A-Za-z0-9_.\-]+\.zip)".*?(\d{4}-\d\d-\d\d) .*?>\s*([\d.]+[KMG]?)\s*</td>""")
    fun parse(region: String, html: String): List<MapEntry> =
        html.lineSequence().mapNotNull { row.find(it) }
            .map { MapEntry(region, it.groupValues[1], it.groupValues[2], it.groupValues[3]) }.toList()
}
