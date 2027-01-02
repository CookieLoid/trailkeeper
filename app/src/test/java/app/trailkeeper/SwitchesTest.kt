package app.trailkeeper

import app.trailkeeper.core.StyleFilter
import app.trailkeeper.core.Symbols
import app.trailkeeper.data.MapLayer
import app.trailkeeper.data.MapStyle
import app.trailkeeper.data.Options
import app.trailkeeper.data.Switches
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

class SwitchesTest {
    private val all by lazy { Symbols(File("src/main/assets/symbols.json").readText()) }
    private fun on(o: Options) = all.used(o.style.name).filter { Switches.on(it, all, o.style, o) }.map { it.id }.toSet()
    private fun xml(s: MapStyle) = ZipFile(File("src/main/assets/style.zip")).use { z -> z.getInputStream(z.getEntry(s.file)).readBytes().decodeToString() }

    @Test fun `everything is on at first`() { MapStyle.entries.forEach { s -> val o = Options(style = s); assertEquals(all.used(s.name).map { it.id }.toSet(), on(o)) } }
    @Test fun `each symbol goes off and on by itself`() {
        MapStyle.entries.forEach { s -> val o = Options(style = s); val full = on(o)
            full.forEach { id -> val off = Switches.set(setOf(id), false, all, o); assertEquals(id, full - id, on(off)); assertEquals(id, full, on(Switches.set(setOf(id), true, all, off))) } }
    }
    @Test fun `one symbol of a layer that was off brings only itself`() {
        MapStyle.entries.forEach { s -> val o = Options(style = s, layers = MapLayer.trekking - MapLayer.SHOPS); val before = on(o); assertFalse("bakery" in before); assertEquals(before + "bakery", on(Switches.set(setOf("bakery"), true, all, o))) }
    }
    @Test fun `a layer never comes back empty`() {
        val o = Options(); val shops = on(o) - on(o.copy(layers = o.layers - MapLayer.SHOPS)); assertTrue(shops.size > 3)
        val none = all.all.filter { s -> MapStyle.entries.any { m -> "elv-shops-h" in all.layers(m.name, s.id) } }.fold(o) { a, s -> Switches.set(setOf(s.id), false, all, a) }; assertTrue(shops.none { it in on(none) })
        assertEquals(on(o), on(Switches.set(MapLayer.SHOPS, true, all, Switches.set(MapLayer.SHOPS, false, all, none)))); assertEquals(on(o), on(Switches.everything(none.copy(layers = emptySet()))))
    }
    @Test fun `the map leaves out exactly the hidden symbol`() {
        MapStyle.entries.forEach { s -> val x = xml(s); assertSame(x, StyleFilter.without(x, emptySet())); assertEquals(x.replace(Regex("<!--(\\{[\\w-]+|})-->"), ""), StyleFilter.without(x, setOf("nothing")))
            fun pictures(t: String) = Regex("/s_([\\w-]+)\\.svg").findAll(t).groupingBy { it.groupValues[1] }.eachCount()
            val full = pictures(x)
            // Small versions and turned saddles are the same symbol in another size or direction.
            fun same(id: String, p: String) = p == id || p == "${id}_lz" || p == "${id}_small" || (id == "saddle_0" && p.startsWith("saddle")) || (id == "mast" && p == "tower_communication")
            all.used(s.name).forEach { m -> assertEquals("${s.name} ${m.id}", full.filterKeys { !same(m.id, it) }, pictures(StyleFilter.without(x, setOf(m.id)))) }
            // With every symbol off it is still a proper map style, and no name points to a symbol that is gone.
            val none = StyleFilter.without(x, all.all.map { it.id }.toSet()); val d = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(none.byteInputStream())
            val left = Regex("<symbol id=\"([^\"]+)\"|<symbol[^>]* id=\"([^\"]+)\"").findAll(none).map { it.groupValues[1] + it.groupValues[2] }.toSet(); val names = d.getElementsByTagName("caption")
            (0 until names.length).mapNotNull { names.item(it).attributes.getNamedItem("symbol-id")?.nodeValue }.forEach { assertTrue("${s.name} $it", it in left) }; assertTrue(d.getElementsByTagName("line").length > 50)
        }
    }
}
