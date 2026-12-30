package app.trailkeeper.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import app.trailkeeper.core.Experience
import app.trailkeeper.core.Format
import app.trailkeeper.core.Level
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class GpsMode(val label: String, val detail: String, val intervalMs: Long) {
    DETAILED("Detailed", "Every 3 seconds", 3_000),
    BALANCED("Balanced", "Every 10 seconds", 10_000),
    LONG_LIFE("Long life", "Every 30 seconds", 30_000),
}

enum class OnlineUse(val label: String) { OFF("Off"), WIFI("Wi-Fi"), ALWAYS("Wi-Fi and mobile") }

/** Extra details on downloaded maps. The ids are switches in the hiking part of the Elevate map style. */
enum class MapLayer(val label: String, val detail: String, val ids: List<String>) {
    MARKED("Marked hiking routes", "Highlights routes such as the GR trails.", listOf("elv-h_routes", "elv-h_s_routes")),
    WAYMARKS("Trail signs", "Shows the painted sign you will see along the way.", listOf("elv-waymarks")),
    EMERGENCY("Emergency points", "Rescue points, first aid and phones.", listOf("elv-emergency-h")),
    SURFACES("Path surfaces", "Shows more detail about how rough a path is.", listOf("elv-road_surfaces-h")),
    BUS("Buses and trains", "Stops and stations to get to or leave a trail.", listOf("elv-pubtrans-h")),
    FOOD("Restaurants and bars", "Places to eat.", listOf("elv-restaurants-h")),
    SHOPS("Shops", "Supermarkets and other shops for supplies.", listOf("elv-shops-h")),
    SIGHTS("Sights", "Viewpoints, castles and museums.", listOf("elv-tourism-h")),
    CAR("Car details", "Parking and petrol stations.", listOf("elv-car-h")),
    SPORTS("Sports", "Pitches, pools and ski lifts.", listOf("elv-sports-h"));
    companion object { val trekking = setOf(MARKED, WAYMARKS, EMERGENCY, BUS, SIGHTS, SHOPS) }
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
    /** Shaded hills and valleys on downloaded maps. */
    val relief: Boolean = true,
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
) {
    /** Extra explanations for people who are new to this. */
    val tips get() = experience == Experience.NEW
}

object Prefs {
    private lateinit var sp: SharedPreferences
    private val _options = MutableStateFlow(Options())
    val options: StateFlow<Options> = _options

    fun init(c: Context) {
        sp = c.getSharedPreferences("options", Context.MODE_PRIVATE)
        val d = Options()
        _options.value = Options(
            sp.getBoolean("autoScreen", d.autoScreen), sp.getBoolean("faceCheck", d.faceCheck),
            sp.getInt("idleSeconds", d.idleSeconds),
            GpsMode.entries.find { it.name == sp.getString("gpsMode", null) } ?: d.gpsMode,
            sp.getInt("offRouteM", d.offRouteM), sp.getBoolean("darkMap", d.darkMap), sp.getString("w3wKey", "")!!,
            OnlineUse.entries.find { it.name == sp.getString("onlineMap", null) } ?: d.onlineMap, sp.getBoolean("onlineRoaming", d.onlineRoaming),
            sp.getStringSet("layers", null)?.mapNotNull { n -> MapLayer.entries.find { it.name == n } }?.toSet() ?: d.layers, sp.getBoolean("relief", d.relief), sp.getBoolean("ownFirst", d.ownFirst),
            sp.getBoolean("showBivouacs", true), sp.getBoolean("showShelters", true), sp.getBoolean("showHuts", true),
            Level.entries.find { it.name == sp.getString("planLevel", null) } ?: d.planLevel, sp.getInt("walkKmh", d.walkKmh),
            sp.getBoolean("mobileDownloads", d.mobileDownloads), sp.getString("sosNumber", d.sosNumber)!!,
            Experience.entries.find { it.name == sp.getString("experience", null) }, sp.getBoolean("miles", d.miles),
        )
        Format.imperial = _options.value.miles
        packed.value = sp.getStringSet("packed", null).orEmpty().toSet()
    }
    fun update(change: (Options) -> Options) {
        val o = change(_options.value); if (o == _options.value) return; Format.imperial = o.miles; _options.value = o
        sp.edit {
            putBoolean("autoScreen", o.autoScreen); putBoolean("faceCheck", o.faceCheck); putInt("idleSeconds", o.idleSeconds)
            putString("gpsMode", o.gpsMode.name); putInt("offRouteM", o.offRouteM); putBoolean("darkMap", o.darkMap); putString("w3wKey", o.w3wKey)
            putString("onlineMap", o.onlineMap.name); putBoolean("onlineRoaming", o.onlineRoaming)
            putStringSet("layers", o.layers.map { it.name }.toSet()); putBoolean("relief", o.relief); putBoolean("ownFirst", o.ownFirst); putBoolean("showBivouacs", o.showBivouacs); putBoolean("showShelters", o.showShelters); putBoolean("showHuts", o.showHuts)
            putString("planLevel", o.planLevel.name); putInt("walkKmh", o.walkKmh); putBoolean("mobileDownloads", o.mobileDownloads); putString("sosNumber", o.sosNumber); putString("experience", o.experience?.name); putBoolean("miles", o.miles)
        }
    }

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

    fun download(file: String): Long = sp.getLong("dl:$file", -1)
    fun setDownload(file: String, id: Long?) = sp.edit(commit = true) { if (id == null) remove("dl:$file") else putLong("dl:$file", id) }
    fun downloads(): Map<String, Long> = sp.all.filterKeys { it.startsWith("dl:") }.map { it.key.drop(3) to it.value as Long }.toMap()
    fun mapDate(file: String): String? = sp.getString("date:$file", null)
    fun setMapDate(file: String, date: String) = sp.edit { putString("date:$file", date) }
    var lastView: Triple<Double, Double, Int>?
        get() = sp.getString("view", null)?.split(',')?.takeIf { it.size == 3 }?.let { Triple(it[0].toDouble(), it[1].toDouble(), it[2].toInt()) }
        set(v) = sp.edit { putString("view", v?.let { "${it.first},${it.second},${it.third}" }) }
}
