package app.trailkeeper.core

data class MapEntry(val region: String, val file: String, val date: String, val size: String) {
    val title get() = file.removeSuffix(".zip").replace('_', ' ').replace('-', ' ')
    val url get() = "${MapCatalog.BASE}/$region/$file"
    val bytes: Long get() {
        val n = size.dropLast(1).toDoubleOrNull() ?: return size.toLongOrNull() ?: 0
        return (n * when (size.last()) { 'G' -> 1L shl 30; 'M' -> 1L shl 20; 'K' -> 1L shl 10; else -> 1L }).toLong()
    }
}

object MapCatalog {
    const val BASE = "https://osm.mathematik.tu-darmstadt.de/pub/openstreetmap/openandromaps/mapsV5"
    val regions = listOf(
        "europe" to "Europe", "germany" to "Germany", "africa" to "Africa", "asia" to "Asia", "china" to "China",
        "russia" to "Russia", "usa" to "USA", "canada" to "Canada", "southamerica" to "Latin America", "oceania" to "Oceania",
    )
    private val row = Regex("""href="([A-Za-z0-9_.\-]+\.zip)".*?(\d{4}-\d\d-\d\d) .*?>\s*([\d.]+[KMG]?)\s*</td>""")
    fun parse(region: String, html: String): List<MapEntry> =
        html.lineSequence().mapNotNull { row.find(it) }
            .map { MapEntry(region, it.groupValues[1], it.groupValues[2], it.groupValues[3]) }.toList()
}
