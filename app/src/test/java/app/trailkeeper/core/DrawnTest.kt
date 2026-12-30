package app.trailkeeper.core

import app.trailkeeper.data.Drawn
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DrawnTest {
    @get:Rule val tmp = TemporaryFolder()
    private val belgium = Area(49.4, 2.1, 51.6, 6.6); private val scotland = Area(54.6, -7.7, 59.4, -0.7); private val hills = Area(50.0, 5.0, 51.0, 6.0)
    /** The square of zoom 12 at a place. */
    private fun square(dir: File, lat: Double, lon: Double): File {
        val n = 1 shl 12; val s = Math.sin(Math.toRadians(lat)); val y = ((0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI)) * n).toInt(); val x = ((lon + 180) / 360 * n).toInt()
        return File(dir, "12/$x/$y.tile").apply { parentFile!!.mkdirs(); writeText("x") }
    }
    @Test fun `new maps and relief only cost the squares they change`() {
        val d = tmp.newFolder(); Drawn.update(d, mapOf("be" to belgium)); val ghent = square(d, 51.05, 3.72); val ardennes = square(d, 50.25, 5.35); val highlands = square(d, 57.0, -4.5)
        Drawn.update(d, mapOf("be" to belgium)); assertEquals(listOf(true, true, true), listOf(ghent, ardennes, highlands).map { it.exists() })
        Drawn.update(d, mapOf("be" to belgium, "hills" to hills)); assertEquals(listOf(true, false, true), listOf(ghent, ardennes, highlands).map { it.exists() })
        Drawn.update(d, mapOf("be" to belgium, "hills" to hills, "sc" to scotland)); assertEquals(listOf(true, false), listOf(ghent, highlands).map { it.exists() })
        Drawn.update(d, mapOf("hills" to hills, "sc" to scotland)); assertEquals(false, ghent.exists())
    }
}
