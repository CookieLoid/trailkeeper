package app.trailkeeper.core

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ProfilePlacesTest {
    @After fun english() { Words.use(Lang.EN) { "{}" } }
    private val degree = distanceM(GeoPoint(50.0, 5.0), GeoPoint(51.0, 5.0))
    /** A walk straight north, with a height for each distance. */
    private fun walk(m: Int, h: (Double) -> Double?) = (0..m / 20).map { GeoPoint(50.0 + it * 20 / degree, 5.0, h(it * 20.0)) }

    @Test fun `up, flat and down again`() {
        val p = Profile.of(walk(6000) { m -> if (m < 2000) 200 + m / 5 else if (m < 4000) 600.0 else 600 - (m - 4000) / 10 })!!
        assertEquals(6000.0, p.lengthM, 1.0); assertEquals(600.0, p.high, 0.5); assertEquals(200.0, p.low, 0.5); assertEquals(400.0, p.height(1000.0), 1.0); assertEquals(20, p.slope(1000.0)); assertEquals(0, p.slope(3000.0)); assertEquals(-10, p.slope(5000.0))
        assertEquals(listOf(Steep.STEEP, Steep.GENTLE, Steep.MEDIUM), listOf(1000.0, 3000.0, 5000.0).map { Steep.of(p.slope(it)) })
        val (up, down) = p.climbs; assertEquals(2, p.climbs.size); assertEquals(400.0, up.riseM, 5.0); assertEquals(20.0, up.percent.toDouble(), 1.0); assertEquals(-200.0, down.riseM, 5.0); assertFalse(down.up)
        assertSame(up, p.next(500.0)); assertNull(p.next(2500.0)); assertEquals(50 + 3000 / degree, p.at(3000.0).point.lat, 1e-6); assertEquals(6000.0, p.at(9999.0).m, 1.0); assertEquals(0.0, p.at(-5.0).m, 0.0)
    }
    @Test fun `a dip does not split a climb, and a flat walk has none`() {
        assertEquals(1, Profile.of(walk(5000) { m -> 100 + m / 8 - if (m in 2000.0..2200.0) 12.0 else 0.0 })!!.climbs.size); assertTrue(Profile.of(walk(5000) { m -> 20 + 4 * Math.sin(m / 200) })!!.climbs.isEmpty())
    }
    @Test fun `no profile without enough heights`() { assertNull(Profile.of(walk(3000) { null })); assertNull(Profile.of(walk(3000) { if (it < 1500) 100.0 else null })); assertNotNull(Profile.of(walk(3000) { if (it == 1500.0) null else 100.0 })); assertNull(Profile.of(emptyList())) }
    @Test fun `round numbers along the side`() { assertEquals(listOf(200.0, 400.0, 600.0), Profile.ticks(150.0, 700.0, 4)); assertEquals(listOf(0.0, 2.0, 4.0, 6.0, 8.0), Profile.ticks(0.0, 9.3, 5)) }

    private val places by lazy { PlaceIndex(File("src/main/assets/places.bin").readBytes()) }
    private val ardennes = GeoPoint(50.2, 5.6)
    @Test fun `places by name, however you type them`() {
        val t = System.nanoTime(); places.size; val t1 = System.nanoTime()
        fun first(q: String, at: GeoPoint? = ardennes) = places.find(q, at).first()
        for (q in listOf("liege", "Liège", "LIEGE", "luik", "lüttich")) assertEquals(q, "Liège", first(q).name); assertEquals("Luik", first("luik").alias)
        assertEquals("La Roche-en-Ardenne", first("la roche").name); assertEquals("La Roche-en-Ardenne", first("roche en ard").name); assertEquals("La Roche-en-Ardenne", first("roche").name); assertEquals("Dochamps", first("dochamp").name); for (q in listOf("alpe dhuez", "alpe d'huez", "l'alpe d'huez", "L’Alpe-d’Huez", "lalpe dhuez")) assertTrue(q, "Huez" in first(q).name && "Alpe" in first(q).name)
        first("matterhorn").let { assertEquals(PlaceKind.PEAK, it.kind); assertEquals("CH", it.country); assertTrue(it.size in 4400..4500) }; assertEquals("Grimselpass", first("grimselpas").name); assertEquals("Zermatt", first("zermatt").name); assertEquals("Mont Blanc", first("mont blanc", GeoPoint(45.9, 6.8)).name)
        assertTrue(places.find("x", null).isEmpty()); assertTrue(places.find("qqqzzz", null).isEmpty())
        val t2 = System.nanoTime(); repeat(20) { places.find("san", ardennes) }; println("places: ${places.size}, read in ${(t1 - t) / 1000000} ms, search ${(System.nanoTime() - t2) / 20000000} ms")
    }
    @Test fun `the nearest village names a route`() { assertEquals("Dochamps", places.near(GeoPoint(50.2335, 5.6297), 3000.0, PlaceKind.TOWN)!!.name); assertNull(places.near(GeoPoint(40.0, -40.0), 5000.0, PlaceKind.TOWN)) }
    @Test fun `positions as people write them`() {
        for (s in listOf("50.2, 5.57", "50.2 5.57", "50,2 5,57", "50.2N 5.57E", " 50.2000 ; 5.5700 ")) assertEquals(s, GeoPoint(50.2, 5.57), PlaceIndex.position(s)); assertEquals(GeoPoint(-33.5, -70.5), PlaceIndex.position("33.5S, 70.5W")); for (s in listOf("Genk", "50", "95.5, 5.5", "")) assertNull(PlaceIndex.position(s))
    }
    @Test fun `spelling does not matter`() { assertEquals("saint hubert", Fold.of("Saint-Hubert")); assertEquals("strasse", Fold.of("Straße")); assertEquals("lalpe dhuez", Fold.of("L'Alpe d'Huez")); assertEquals("lodz", Fold.of("Łódź")) }

    private fun dir() = File.createTempFile("keep", "").let { it.delete(); it.mkdirs(); it.deleteOnExit(); it }
    @Test fun `a back-up brings back what is missing and replaces nothing`() {
        val a = dir(); val r = File(a, "routes").apply { mkdirs() }; val t = File(a, "tracks").apply { mkdirs() }; val set = File(a, "settings.json").apply { writeText("{}") }
        File(r, "1.gpx").writeText("one"); File(r, "1.json").writeText("plan"); File(r, "2.gpx").writeText("two"); File(t, "3.csv").writeText("track"); File(t, "3.name").writeText("Sunday"); File(t, "9.csv").writeText("busy"); File(r, "1.gpx.new").writeText("x")
        val out = ByteArrayOutputStream(); assertEquals(6, Archive.write(out, mapOf("routes" to r, "tracks" to t), mapOf("settings.json" to set)) { it.nameWithoutExtension != "9" }); assertEquals(6, Archive.list(out.toByteArray().inputStream()))
        val b = dir(); val r2 = File(b, "routes").apply { mkdirs() }; val t2 = File(b, "tracks").apply { mkdirs() }; File(r2, "1.gpx").writeText("mine"); val part = dir()
        Archive.read(out.toByteArray().inputStream(), part, setOf("routes", "tracks"), setOf("settings.json")); val new = Archive.merge(part, mapOf("routes" to r2, "tracks" to t2))
        assertEquals(setOf("2.gpx", "3.csv", "3.name"), new.toSet()); assertEquals("mine", File(r2, "1.gpx").readText()); assertFalse(File(r2, "1.json").exists()); assertEquals("Sunday", File(t2, "3.name").readText())
        for (bad in listOf(out.toByteArray().copyOf(out.size() / 2), "no zip".toByteArray())) assertThrows(Exception::class.java) { Archive.read(bad.inputStream(), dir(), setOf("routes"), emptySet()) }
    }
    @Test fun `a hostile back-up cannot write elsewhere`() {
        val out = ByteArrayOutputStream(); ZipOutputStream(out).use { z -> for (n in listOf("trailkeeper.txt", "../evil.gpx", "routes/../../1.gpx", "routes/evil.gpx", "routes/1.sh", "/etc/1.gpx", "routes/5.gpx")) { z.putNextEntry(ZipEntry(n)); z.write(1); z.closeEntry() } }
        val to = dir(); Archive.read(out.toByteArray().inputStream(), to, setOf("routes"), emptySet()); assertEquals(listOf("5.gpx"), to.walk().filter { it.isFile }.map { it.name }.toList()); assertFalse(File(to.parentFile, "evil.gpx").exists())
    }

    private fun lang(n: String) = File("src/main/assets/lang/$n").readText()
    @Test fun `every language fills in the same places`() {
        val holes = Regex("""\{\d\}"""); 
        fun map(n: String) = JSONObject(lang(n)).let { o -> o.keys().asSequence().associateWith { o.getString(it) } }
        val all = listOf("nl", "fr", "de").map { it to (map("$it.json") + map("$it-content.json")) }
        for ((l, m) in all) { assertEquals(l, all[0].second.keys, m.keys); m.forEach { (k, v) -> assertEquals("$l: $k", holes.findAll(k).map { it.value }.toSet(), holes.findAll(v).map { it.value }.toSet()); assertTrue("$l: $k", v.isNotBlank()) } }
    }
    @Test fun `rules, guide and symbols in every language`() {
        fun asset(n: String) = File("src/main/assets/$n").readText()
        val en = Laws(asset("laws.json")); val ticks = Guide(asset("guide.json")).packs.flatMap { p -> p.items.map { it.id } }
        for (l in listOf(Lang.NL, Lang.FR, Lang.DE)) {
            Words.use(l, ::lang); val w = Laws(asset("laws.json")); assertEquals(en.all.map { it.code }.toSet(), w.all.map { it.code }.toSet()); assertEquals(listOf("BE"), w.codes("Belgium")); assertNotEquals("Belgium", w.of(listOf("BE")).single().name)
            val g = Guide(asset("guide.json")); assertEquals(ticks, g.packs.flatMap { p -> p.items.map { it.id } }); assertNotEquals("Call for help", g.articles.flatMap { it.keys }.first()); Symbols(asset("symbols.json")).let { s -> assertTrue(s.all.all { it.group in s.groups }) }
            assertNotEquals("Belgium", MapCatalog.local("Belgium")); assertTrue(MapCatalog.matches("France North", mapOf(Lang.NL to "frankrijk", Lang.FR to "france", Lang.DE to "frankreich")[l]!!)); assertEquals("Alps West", MapCatalog.local("Alps West")); assertEquals("4,4\u00a0km", Format.distance(4400.0)); assertEquals("50.20000, 5.57000", Format.decimal(50.2, 5.57))
        }
    }
}
