package app.trailkeeper.core

import org.json.JSONArray
import org.json.JSONObject

enum class CampStatus(private val text: String) { ALLOWED(key("Often allowed, with rules")), LIMITED(key("Only in some places")), FORBIDDEN(key("Not allowed in the wild")); val label get() = tr(text) }
data class Source(val title: String, val url: String)
data class CampLaw(
    val code: String, /** In English, as in the names of the maps. */ val english: String, val name: String, val at: GeoPoint, val status: CampStatus, val short: String,
    val can: List<String>, val cannot: List<String>, val note: String, val sources: List<Source>, /** high, medium or low */ val confidence: String,
)

/** Camping rules per country, researched by hand and shipped with the app. */
class Laws(json: String) {
    val checked: String; val all: List<CampLaw>
    init {
        val o = JSONObject(json); checked = Words.content(o.getString("checked"))
        fun JSONArray.texts() = (0 until length()).map { Words.content(getString(it)) }
        val a = o.getJSONArray("countries")
        all = (0 until a.length()).map { i ->
            val c = a.getJSONObject(i); val s = c.getJSONArray("sources")
            CampLaw(c.getString("code"), c.getString("name"), Words.content(c.getString("name")), GeoPoint(c.getDouble("lat"), c.getDouble("lon")), CampStatus.valueOf(c.getString("status").uppercase()), Words.content(c.getString("short")),
                c.getJSONArray("can").texts(), c.getJSONArray("cannot").texts(), Words.content(c.optString("note")),
                (0 until s.length()).map { k -> s.getJSONObject(k).let { Source(it.getString("title"), it.getString("url")) } }, c.getString("confidence"))
        }.sortedBy { Fold.of(it.name) }
    }
    fun of(codes: Collection<String>) = codes.distinct().mapNotNull { c -> all.find { it.code == c } }

    /** Countries in a downloaded map, from its file name without the ending. Some maps cross borders. */
    fun codes(map: String): List<String> {
        special[map]?.let { return it.split(' ') }
        starts.firstOrNull { map.startsWith(it.first) }?.let { return it.second.split(' ') }
        fun plain(s: String) = s.lowercase().filter { it.isLetter() }
        return all.filter { plain(it.english) == plain(map) }.map { it.code }
    }
    private companion object {
        val special = mapOf(
            "Alps" to "FR CH IT AT DE SI LI", "Alps-East" to "AT IT DE SI CH LI", "Alps-West" to "FR CH IT AT DE LI", "Azores" to "PT", "Balkan" to "SI HR BA RS ME AL MK XK BG",
            "BalticStates" to "EE LV LT", "CanaryIslands" to "ES", "Corse" to "FR", "Czech-Republic" to "CZ", "FaroeIslands" to "FO", "Great-Britain" to "GB", "Ireland" to "IE GB",
            "Madeira" to "PT", "Mallorca-Ibiza" to "ES", "Pyrenees" to "FR ES AD", "Sardegna" to "IT", "Sicilia" to "IT", "Scandinavia-NorthEast" to "NO SE FI", "Scandinavia-SouthWest" to "NO SE DK",
            "Spain-Portugal" to "ES PT AD", "Korea-South" to "KR", "LaReunion" to "RE", "SouthAfrica" to "ZA", "NewZealand" to "NZ", "ChathamIslands" to "NZ", "CostaRica" to "CR", "Peru-Ecuador" to "PE EC",
            "Galapagos" to "EC", "Easter-Island" to "CL", "Middle-America" to "CR", "UK-Ascension" to "", "UK-SaintHelena" to "", "UK-IsleOfMan" to "",
        )
        val starts = listOf("France-" to "FR", "Italy-" to "IT", "Greenland-" to "GL", "Norway-" to "NO", "UK-" to "GB", "India-" to "IN", "Australia-" to "AU", "Brasil-" to "BR", "Chile-Argentina" to "CL AR", "Germany" to "DE") +
            ("Alberta British-Columbia HudsonBay Manitoba NW-Territories NewBrunswick Newfoundland Ontario Quebec Saskatchewan Vancouver Yukon").split(' ').map { it to "CA" } +
            ("Alaska Arizona California Carolina Colorado Dakota Florida Hawaii Idaho Illinois Indiana Maine Minnesota Montana Nebraska Nevada NewYork Oregon Pensylv South-Mid Texas Utah Virg-Maryl Washington Wisconsin Wyoming Yellowstone").split(' ').map { it to "US" } +
            ("Baden Bayern Berlin Brandenburg Bremen Hamburg Harz Hessen Mecklenburg Niedersachsen Nordrhein Rheinland Saarland Ruegen Sachsen Schleswig Thueringen Thuringia").split(' ').map { it to "DE" }
    }
}
