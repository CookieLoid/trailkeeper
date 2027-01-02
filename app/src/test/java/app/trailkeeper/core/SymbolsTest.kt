package app.trailkeeper.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

class SymbolsTest {
    @After fun metric() { Format.imperial = false }
    private val symbols by lazy { Symbols(File("src/main/assets/symbols.json").readText()) }
    private val at = GeoPoint(50.1, 5.8); private val all = { _: String -> true }
    private fun name(vararg t: Pair<String, String>, node: Boolean = true, zoom: Int = 17, style: String = "CALM", on: (String) -> Boolean = all) = symbols.of(mapOf(*t), node, zoom, style, on = on)?.name

    @Test fun `every symbol has a meaning and a picture`() {
        val files = ZipFile(File("src/main/assets/style.zip")).use { z -> z.entries().asSequence().map { it.name.substringAfterLast('/') }.toSet() }
        assertTrue(symbols.all.size > 150); assertEquals(symbols.all.size, symbols.all.map { it.name }.toSet().size)
        symbols.all.forEach { assertTrue(it.id, it.icon.isEmpty() || it.icon in files); assertTrue(it.id, it.group in symbols.groups && it.name.isNotBlank()); assertTrue(it.id, symbols.shows(it, "CALM", all) || symbols.shows(it, "LANDMARKS", all)) }
    }
    @Test fun `places get the symbol the map draws`() {
        assertEquals("Drinking water", name("amenity" to "drinking_water")); assertNull(name("amenity" to "drinking_water", "drinking_water" to "no"))
        assertEquals("Shelter", name("amenity" to "shelter")); assertEquals("Shelter", name("amenity" to "shelter", "shelter_type" to "lean_to")); assertNull(name("amenity" to "shelter", "shelter_type" to "public_transport"))
        assertEquals("Mountain hut", name("tourism" to "alpine_hut", "name" to "Rifugio")); assertEquals("Mountain hut with winter room", name("tourism" to "alpine_hut", "name" to "Rifugio", "winter_room" to "wr_yes"))
        assertEquals("Paid parking", name("amenity" to "parking", "parking" to "surface", "fee" to "fee_yes", node = false)); assertEquals("Trail sign", name("osmc" to "osmc_yes")); assertEquals("Spring", name("natural" to "spring"))
        assertEquals(setOf("camp_site", "caravan_site", "alpine_hut", "alpine_hut_winter", "alpine_hut_private", "wilderness_hut", "wilderness_hut_private", "shelter_basic_hut", "shelter", "shelter_rock", "shelter_picnic"), symbols.all.filter { it.sleep }.map { it.id }.toSet())
        assertNull(name("building" to "yes", node = false)); assertNull(name())
    }
    @Test fun `only what is drawn now can be tapped`() {
        assertNull(name("amenity" to "bench", zoom = 14)); assertEquals("Bench", name("amenity" to "bench", zoom = 15))
        assertNull(name("shop" to "bakery", on = { it != "elv-shops-h" })); assertFalse(symbols.shows(symbols.all.first { it.id == "bakery" }, "CALM") { it != "elv-shops-h" })
        assertEquals("Cliff", symbols.along(mapOf("natural" to "cliff"), 16, "CALM", on = all)?.name); assertNull(name("natural" to "cliff", node = false))
    }
    @Test fun `landmarks have their own symbols`() {
        fun lm(vararg t: Pair<String, String>, zoom: Int = 16) = symbols.of(mapOf(*t), true, zoom, "LANDMARKS", on = all)?.name
        assertEquals("Radio or phone mast", lm("man_made" to "tower", "tower" to "communication")); assertEquals("Water tower", lm("man_made" to "water_tower")); assertEquals("Church or chapel", lm("amenity" to "place_of_worship", "religion" to "christian"))
        assertEquals("Castle", lm("historic" to "castle", zoom = 12)); assertEquals("Wind turbine", lm("power" to "generator", "generator:source" to "wind")); assertNull(lm("power" to "generator", "generator:source" to "solar"))
        assertEquals("Power line", symbols.along(mapOf("power" to "line"), 14, "LANDMARKS", on = all)?.name); assertNull(symbols.along(mapOf("power" to "line"), 14, "CALM", on = all)); assertEquals("Direction of a river", symbols.along(mapOf("waterway" to "river"), 15, "LANDMARKS", on = all)?.name)
        assertEquals("Spring", lm("natural" to "spring")); assertTrue(symbols.used("LANDMARKS").size > 90)
    }
    @Test fun `answers in words`() {
        val r = Symbols.place(symbols.all.first { it.id == "emergency_access_point" }, mapOf("ref" to "KH-12", "ele" to "431"), at); assertEquals(listOf("Number: KH-12", "Height: 431\u00a0m"), r.facts); assertEquals("Rescue point", r.title)
        assertEquals("La Source", Symbols.place(symbols.all.first { it.id == "spring" }, mapOf("name" to "La Source"), at).title)
        val t = Symbols.trail(mapOf("highway" to "path", "sac_scale" to "T3", "hknetwork" to "nwn", "ref_hike" to "GR15", "trail_visibility" to "bad"), at)!!
        assertEquals("Path", t.title); assertEquals("Part of a marked national hiking route: GR15.", t.about); assertTrue(t.facts[0].startsWith("T3, Demanding")); assertEquals("Hard to see in places", t.facts[1])
        assertTrue(Symbols.trail(mapOf("highway" to "path"), at)!!.facts.single().startsWith("Difficulty not known")); assertNull(Symbols.trail(mapOf("highway" to "residential"), at)); assertEquals("Road", Symbols.trail(mapOf("highway" to "residential", "hknetwork" to "lwn"), at)!!.title)
    }
}
