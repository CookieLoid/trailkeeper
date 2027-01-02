package app.trailkeeper.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import app.trailkeeper.core.Experience
import app.trailkeeper.core.Format
import app.trailkeeper.core.Lang
import app.trailkeeper.core.Level
import app.trailkeeper.core.Words
import app.trailkeeper.core.key
import app.trailkeeper.core.tr
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class GpsMode(private val text: String, private val about: String, val intervalMs: Long) {
    DETAILED(key("Detailed"), key("Every 3 seconds"), 3_000),
    BALANCED(key("Balanced"), key("Every 10 seconds"), 10_000),
    LONG_LIFE(key("Long life"), key("Every 30 seconds"), 30_000);
    val label get() = tr(text); val detail get() = tr(about)
}

enum class OnlineUse(private val text: String) { OFF(key("Off")), WIFI(key("Wi-Fi")), ALWAYS(key("Wi-Fi and mobile")); val label get() = tr(text) }

/** Extra details on downloaded maps. The ids are switches in the hiking part of the Elevate map style. */
enum class MapLayer(private val text: String, private val about: String, val ids: List<String>) {
    MARKED(key("Marked hiking routes"), key("Highlights routes such as the GR trails."), listOf("elv-h_routes", "elv-h_s_routes")),
    WAYMARKS(key("Trail signs"), key("Shows the painted sign you will see along the way."), listOf("elv-waymarks")),
    EMERGENCY(key("Emergency points"), key("Rescue points, first aid and phones."), listOf("elv-emergency-h")),
    SURFACES(key("Path surfaces"), key("Shows more detail about how rough a path is."), listOf("elv-road_surfaces-h")),
    BUS(key("Buses and trains"), key("Stops and stations to get to or leave a trail."), listOf("elv-pubtrans-h")),
    FOOD(key("Restaurants and bars"), key("Places to eat."), listOf("elv-restaurants-h")),
    SHOPS(key("Shops"), key("Supermarkets and other shops for supplies."), listOf("elv-shops-h")),
    SIGHTS(key("Sights"), key("Viewpoints, castles and museums."), listOf("elv-tourism-h")),
    CAR(key("Car details"), key("Parking and petrol stations."), listOf("elv-car-h")),
    SPORTS(key("Sports"), key("Pitches, pools and ski lifts."), listOf("elv-sports-h")),
    TALL(key("Masts and towers"), key("With their height, also on the online map."), listOf("lm-tall")),
    POWER(key("Power lines and pipelines"), key("Visible from far away, so good to find out where you are."), listOf("lm-power")),
    BUILDINGS(key("Buildings"), key("The shape of every house and barn."), listOf("lm-buildings"));
    val label get() = tr(text); val detail get() = tr(about)
    /** The calm style draws buildings always and power lines never. */
    val landmarksOnly get() = this == POWER || this == BUILDINGS
    companion object { val trekking = entries.toSet() - SURFACES }
}

/** How downloaded maps look. [file] is a style inside style.zip, and [icons] the folder with its symbols. */
enum class MapStyle(private val text: String, private val about: String, val file: String, val icons: String, val world: String) {
    LANDMARKS(key("Landmarks"), key("Strong relief, and everything you can recognise around you: masts, churches, power lines, buildings."), "Landmarks.xml", "lm-res", "world-landmarks.xml"),
    CALM(key("Calm"), key("Soft colours with the trails in front."), "Elevate.xml", "ele-res", "world.xml");
    val label get() = tr(text); val detail get() = tr(about)
}

data class Options(
    val autoScreen: Boolean = true,
    val faceCheck: Boolean = false,
    val idleSeconds: Int = 60,
    val gpsMode: GpsMode = GpsMode.BALANCED,
    val offRouteM: Int = 50,
    val darkMap: Boolean = false,
    val w3wKey: String = "",
    val onlineMap: OnlineUse = OnlineUse.ALWAYS,
    val onlineRoaming: Boolean = false,
    val layers: Set<MapLayer> = MapLayer.trekking,
    /** Symbols you turned off, as ids of symbols.json. */
    val hidden: Set<String> = emptySet(),
    /** Our own landmarks on top of the online map. */
    val onlineMarks: Boolean = true,
    /** Shaded hills and valleys on downloaded maps. */
    val relief: Boolean = true,
    val style: MapStyle = MapStyle.LANDMARKS,
    /** Lines of the worldwide kilometre grid, as on paper maps. */
    val grid: Boolean = true,
    /** Where you have a downloaded map, it wins from the online one. */
    val ownFirst: Boolean = true,
    val showBivouacs: Boolean = true,
    val showShelters: Boolean = true,
    val showHuts: Boolean = true,
    val planLevel: Level = Level.MOUNTAIN,
    val walkKmh: Int = 4,
    val mobileDownloads: Boolean = false,
    val sosNumber: String = "112",
    /** Null until someone chooses, on the welcome page. */
    val experience: Experience? = null,
    val miles: Boolean = java.util.Locale.getDefault().country in setOf("US", "LR"),
    val lang: Lang = Lang.phone(),
    /** The height profile under the route you follow. */
    val profile: Boolean = true,
    /** Lets Android keep a copy of your routes and treks in your own Google account, when the phone is set up for that. */
    val phoneBackup: Boolean = true,
) {
    /** Extra explanations for people who are new to this. */
    val tips get() = experience == Experience.NEW
}

object Prefs {
    private lateinit var sp: SharedPreferences
    private val _options = MutableStateFlow(Options())
    val options: StateFlow<Options> = _options

    private lateinit var ctx: Context
    fun init(c: Context) {
        ctx = c.applicationContext; sp = c.getSharedPreferences("options", Context.MODE_PRIVATE)
        // On a new phone Android can bring back your settings, but never what was going on at that moment on the old one.
        if (sp.all.isEmpty()) runCatching { copy.takeIf { it.exists() }?.let { restore(JSONObject(it.readText())) } }
        use(from(sp.all)); packed.value = sp.getStringSet("packed", null).orEmpty().toSet()
    }
    private fun use(o: Options) { Format.imperial = o.miles; if (Words.lang != o.lang) Words.use(o.lang) { n -> ctx.assets.open("lang/$n").bufferedReader().use { it.readText() } }; _options.value = o }
    fun update(change: (Options) -> Options) {
        val o = change(_options.value); if (o == _options.value) return; use(o); store(o)
        kotlin.concurrent.thread(isDaemon = true) { runCatching { keepCopy() } }
    }
    private fun store(o: Options) = sp.edit { map(o).forEach { (k, v) -> when (v) { is Boolean -> putBoolean(k, v); is Int -> putInt(k, v); is Set<*> -> putStringSet(k, v.map { it.toString() }.toSet()); else -> putString(k, v?.toString()) } } }

    private fun map(o: Options): Map<String, Any?> = mapOf(
        "autoScreen" to o.autoScreen, "faceCheck" to o.faceCheck, "idleSeconds" to o.idleSeconds, "gpsMode" to o.gpsMode.name, "offRouteM" to o.offRouteM, "darkMap" to o.darkMap, "w3wKey" to o.w3wKey,
        "onlineMap" to o.onlineMap.name, "onlineRoaming" to o.onlineRoaming, "layers" to o.layers.map { it.name }.toSet(), "layersFor" to 4, "onlineMarks" to o.onlineMarks, "hidden" to o.hidden, "relief" to o.relief, "style" to o.style.name, "grid" to o.grid, "ownFirst" to o.ownFirst, "showBivouacs" to o.showBivouacs, "showShelters" to o.showShelters, "showHuts" to o.showHuts,
        "planLevel" to o.planLevel.name, "walkKmh" to o.walkKmh, "mobileDownloads" to o.mobileDownloads, "sosNumber" to o.sosNumber, "experience" to o.experience?.name, "miles" to o.miles, "lang" to o.lang.code, "profile" to o.profile, "phoneBackup" to o.phoneBackup,
    )
    private fun from(m: Map<String, *>): Options {
        val d = Options()
        fun yes(k: String, other: Boolean) = m[k] as? Boolean ?: other
        fun number(k: String, other: Int) = (m[k] as? Number)?.toInt() ?: other
        fun text(k: String) = m[k] as? String
        return Options(yes("autoScreen", d.autoScreen), yes("faceCheck", d.faceCheck), number("idleSeconds", d.idleSeconds), GpsMode.entries.find { it.name == text("gpsMode") } ?: d.gpsMode, number("offRouteM", d.offRouteM), yes("darkMap", d.darkMap), text("w3wKey") ?: "",
            OnlineUse.entries.find { it.name == text("onlineMap") } ?: d.onlineMap, yes("onlineRoaming", d.onlineRoaming), (m["layers"] as? Set<*>)?.mapNotNull { n -> MapLayer.entries.find { it.name == n } }?.toSet()?.let { val since = number("layersFor", 1); (if (since < 2) it + MapLayer.POWER + MapLayer.BUILDINGS else it) + (if (since < 3) setOf(MapLayer.TALL) else emptySet()) + if (since < 4) setOf(MapLayer.FOOD, MapLayer.CAR, MapLayer.SPORTS) else emptySet() } ?: d.layers, (m["hidden"] as? Set<*>)?.map { it.toString() }?.toSet().orEmpty(), yes("onlineMarks", d.onlineMarks), yes("relief", d.relief), MapStyle.entries.find { it.name == text("style") } ?: d.style, yes("grid", d.grid), yes("ownFirst", d.ownFirst),
            yes("showBivouacs", true), yes("showShelters", true), yes("showHuts", true), Level.entries.find { it.name == text("planLevel") } ?: d.planLevel, number("walkKmh", d.walkKmh), yes("mobileDownloads", d.mobileDownloads), text("sosNumber") ?: d.sosNumber,
            Experience.entries.find { it.name == text("experience") }, yes("miles", d.miles), Lang.of(text("lang")) ?: d.lang, yes("profile", d.profile), yes("phoneBackup", d.phoneBackup))
    }
    private val copy get() = File(ctx.filesDir, "settings.json")
    /** Your settings as a plain file, for a back-up. The what3words key stays out, because it is a password of sorts. */
    @Synchronized fun keepCopy() {
        val o = JSONObject(); (map(_options.value) - "w3wKey" + ("packed" to packed.value)).forEach { (k, v) -> o.put(k, if (v is Set<*>) JSONArray(v) else v) }
        val part = File(ctx.filesDir, "settings.part"); part.writeText(o.toString()); part.renameTo(copy)
    }
    fun restore(o: JSONObject) {
        val m = o.keys().asSequence().associateWith { k -> o.get(k).let { v -> if (v is JSONArray) (0 until v.length()).map { v.getString(it) }.toSet() else v } }
        val new = from(m).copy(w3wKey = sp.getString("w3wKey", "")!!, faceCheck = false); store(new); use(new); (m["packed"] as? Set<*>)?.let { s -> pack(s.map { it.toString() }.toSet()) }
    }
    /** When you last saved a back-up file, or 0. */
    var lastBackup: Long
        get() = sp.getLong("lastBackup", 0)
        set(v) = sp.edit { putLong("lastBackup", v) }

    /** What is ticked on the packing lists. */
    val packed = MutableStateFlow<Set<String>>(emptySet())
    fun pack(items: Set<String>) { packed.value = items; sp.edit { putStringSet("packed", items) } }
    fun choose(e: Experience) = update { it.copy(experience = e, planLevel = e.level, walkKmh = e.walkKmh, layers = if (e == Experience.ALPINE) it.layers + MapLayer.SURFACES else it.layers) }

    /** Written straight to storage, so a restart after a crash knows what was going on. */
    var activeTrack: String?
        get() = sp.getString("activeTrack", null)
        set(v) = sp.edit(commit = true) { putString("activeTrack", v) }
    var activeRoute: String?
        get() = sp.getString("activeRoute", null)
        set(v) = sp.edit(commit = true) { putString("activeRoute", v) }
    /** You have been on the route you follow, so leaving it is worth a warning, also after the app was restarted. */
    var routeReached: Boolean
        get() = sp.getBoolean("routeReached", true)
        set(v) = sp.edit { putBoolean("routeReached", v) }

    fun download(file: String): Long = sp.getLong("dl:$file", -1)
    fun setDownload(file: String, id: Long?) = sp.edit(commit = true) { if (id == null) remove("dl:$file") else putLong("dl:$file", id) }
    fun downloads(): Map<String, Long> = sp.all.filterKeys { it.startsWith("dl:") }.map { it.key.drop(3) to it.value as Long }.toMap()
    fun mapDate(file: String): String? = sp.getString("date:$file", null)
    fun setMapDate(file: String, date: String) = sp.edit { putString("date:$file", date) }
    var lastView: Triple<Double, Double, Int>?
        get() = sp.getString("view", null)?.split(',')?.takeIf { it.size == 3 }?.let { Triple(it[0].toDouble(), it[1].toDouble(), it[2].toInt()) }
        set(v) = sp.edit { putString("view", v?.let { "${it.first},${it.second},${it.third}" }) }
}
