package app.trailkeeper.core

import org.json.JSONArray
import org.json.JSONObject

/** One symbol of the hiking map and what it means. [icon] is a file in the map style, or empty when the map draws a plain dot. */
data class MapSymbol(val id: String, val icon: String, val name: String, val about: String, val group: String) {
    /** A place where someone may want to spend the night, so the camping rules matter. */
    val sleep get() = listOf("camp_site", "caravan", "alpine_hut", "wilderness_hut", "shelter").any { id.startsWith(it) }
}

/** Something on the map that you tapped. */
data class Tapped(val at: GeoPoint, val title: String, val symbol: MapSymbol?, val about: String, val facts: List<String>)

/** Knows which symbol the map style gives to a place. The conditions are taken from the style, so this always says what you see. */
class Symbols(json: String) {
    /** [keys] are alternatives, and so are [values]. A "~" means the place has none of the keys, and "*" that any value will do. */
    private class Condition(val keys: List<String>, val values: Set<String>) {
        fun fits(tags: Map<String, String>) = if ("~" in values && keys.none { it in tags }) true else keys.any { k -> tags[k]?.let { "*" in values || it in values } == true }
    }
    private class Rule(val style: String, val symbol: MapSymbol, val zoom: Int, val layer: String, val kind: Char, val conditions: List<Condition>)

    val groups: List<String>; val all: List<MapSymbol>; private val rules: List<Rule>; private val layers: Map<Pair<String, String>, Set<String>>
    init {
        val o = JSONObject(json); fun <T> JSONArray.map(f: (Int) -> T) = (0 until length()).map(f)
        groups = o.getJSONArray("groups").let { a -> a.map { Words.content(a.getString(it)) } }
        all = o.getJSONArray("symbols").let { a -> a.map { a.getJSONObject(it).let { s -> MapSymbol(s.getString("id"), s.getString("icon"), Words.content(s.getString("name")), Words.content(s.getString("about")), Words.content(s.getString("group"))) } } }
        val byId = all.associateBy { it.id }
        rules = o.getJSONArray("rules").let { a -> a.map { i ->
            val r = a.getJSONObject(i); val w = r.getJSONArray("when")
            Rule(r.getString("style"), byId.getValue(r.getString("id")), r.getInt("zoom"), r.getString("layer"), r.getString("kind")[0], w.map { n -> w.getJSONArray(n).let { Condition(it.getString(0).split('|'), it.getString(1).split('|').toSet()) } })
        } }
        layers = rules.groupBy({ it.style to it.symbol.id }, { it.layer }).mapValues { it.value.toSet() }
    }

    /** The symbols that one style of map uses. */
    fun used(style: String) = all.filter { style to it.id in layers }
    /** The layers of the style that draw this symbol. */
    fun layers(style: String, id: String): Set<String> = layers[style to id].orEmpty()
    /** [node] is true for a single point, false for a line or area. [on] tells if a layer of the style is switched on, and [hidden] are symbols that are not drawn. */
    fun of(tags: Map<String, String>, node: Boolean, zoom: Int, style: String, hidden: Set<String> = emptySet(), on: (String) -> Boolean): MapSymbol? = match(tags, zoom, style, hidden, on) { it == 'a' || it == if (node) 'n' else 'w' }
    /** For symbols that repeat along a line, such as a cliff or a cable car. */
    fun along(tags: Map<String, String>, zoom: Int, style: String, hidden: Set<String> = emptySet(), on: (String) -> Boolean): MapSymbol? = match(tags, zoom, style, hidden, on) { it == 'l' }
    private fun match(tags: Map<String, String>, zoom: Int, style: String, hidden: Set<String>, on: (String) -> Boolean, kind: (Char) -> Boolean) = rules.firstOrNull { r -> r.style == style && zoom >= r.zoom && kind(r.kind) && on(r.layer) && r.symbol.id !in hidden && r.conditions.all { it.fits(tags) } }?.symbol
    /** Tells quickly whether a place has the symbol [s]. Kind 'n' is a point, 'w' an area and 'l' along a line. Most places fail the few rules of this symbol, so only the rest needs them all. */
    fun finder(s: MapSymbol, style: String): (Map<String, String>, Char) -> Boolean { val own = rules.filter { it.style == style && it.symbol.id == s.id }
        return { t, kind -> own.any { r -> (r.kind == kind || (r.kind == 'a' && kind != 'l')) && r.conditions.all { it.fits(t) } } && match(t, 99, style, emptySet(), { true }) { it == kind || (it == 'a' && kind != 'l') }?.id == s.id } }
    /** False when every layer that shows this symbol is switched off. */
    fun shows(s: MapSymbol, style: String, on: (String) -> Boolean) = layers[style to s.id].orEmpty().any(on)

    companion object {
        /** Everything worth knowing from the map file, in words. */
        fun facts(tags: Map<String, String>): List<String> = buildList {
            tags["ele"]?.toDoubleOrNull()?.let { add(tr("Height: {0}", Format.height(it))) }
            tags["access"]?.let { ACCESS[it] }?.let { add(tr(it)) }; if (tags["fee"] == "fee_yes") add(tr("You have to pay"))
            if (tags["drinking_water"] == "no") add(tr("Not drinking water")); if (tags["seasonal"] == "seas_yes" || tags["intermittent"] == "wwi_yes") add(tr("Can be dry part of the year"))
        }
        private val ACCESS = mapOf("private" to key("Private"), "acc_no" to key("No access"), "permit" to key("Only with a permit"), "destination" to key("Only for visitors"), "members_only" to key("Only for members"), "forestry" to key("Only for forestry"), "discouraged" to key("Access discouraged"))
        private val GRADES = mapOf("T1" to key("Hiking: clear and mostly gentle"), "T2" to key("Mountain hiking: can be steep"), "T3" to key("Demanding: exposed places, you may need your hands"), "T4" to key("Alpine: often no path, simple climbing"), "T5" to key("Demanding alpine: climbing and steep ground"), "T6" to key("Difficult alpine: very exposed climbing"))
        private val SEEN = mapOf("bad" to key("Hard to see in places"), "horrible" to key("Often not visible"), "no" to key("Not visible, you need to find your own way"))
        private val GROUND = mapOf("asphalt" to key("Asphalt"), "paved" to key("Paved"), "smooth_paved" to key("Paved"), "rough_paved" to key("Rough paving"), "compacted" to key("Firm gravel"), "gravel" to key("Gravel"), "raw" to key("Natural ground"), "unpaved" to key("Unpaved"))
        private val NETWORK = mapOf("iwn" to key("Part of a marked international hiking route"), "nwn" to key("Part of a marked national hiking route"), "rwn" to key("Part of a marked regional hiking route"), "lwn" to key("Part of a marked local hiking route"), "own" to key("Part of a marked local hiking route"))
        private val WAYS = mapOf("path" to key("Path"), "footway" to key("Footpath"), "track" to key("Track"), "steps" to key("Steps"), "bridleway" to key("Bridle path"), "via_ferrata" to key("Via ferrata"), "ladder" to key("Ladder"), "cycleway" to key("Cycle path"), "pedestrian" to key("Pedestrian street"))
        /** A trail in words, or null when this line is nothing for walkers. Roads only count when a marked route uses them. */
        fun trail(tags: Map<String, String>, at: GeoPoint): Tapped? {
            val route = tags["hknetwork"]?.let { NETWORK[it] }; val kind = WAYS[tags["highway"]] ?: if (route != null && "highway" in tags) key("Road") else return null
            val grade = tags["sac_scale"]
            return Tapped(at, tags["name"]?.ifBlank { null } ?: tr(kind), null, if (route != null) tr(route) + (tags["ref_hike"]?.ifBlank { null }?.let { ": $it" } ?: "") + "." else "", buildList {
                if (tags["name"] != null) add(tr(kind))
                if (grade != null) add("$grade, ${GRADES[grade]?.let { tr(it) }}") else if (kind == "Path" || kind == "Via ferrata") add(tr("Difficulty not known. That does not mean it is easy."))
                SEEN[tags["trail_visibility"]]?.let { add(tr(it)) }; GROUND[tags["surface"]]?.let { add(tr(it)) }; if (tags["safety_rope"] == "sr_yes") add(tr("Has a rope or cable")); if (tags["ladder"] == "ld_yes") add(tr("Has a ladder")); if (tags["ford"] == "fd_yes") add(tr("Goes through water"))
                addAll(facts(tags))
            })
        }
        fun place(s: MapSymbol, tags: Map<String, String>, at: GeoPoint): Tapped {
            val number = tags["ref"] ?: tags["addr:housenumber"]; val name = tags["name"]?.ifBlank { null }
            return Tapped(at, name ?: s.name, s, s.about, buildList {
                if (number != null) when (s.id) { "emergency_access_point" -> add(tr("Number: {0}", number)); "junction" -> add(tr("Number: {0}", number)); "guidepost", "sign" -> add(number) }
                addAll(facts(tags))
            })
        }
    }
}
