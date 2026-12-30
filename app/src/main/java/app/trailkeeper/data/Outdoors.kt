package app.trailkeeper.data

import android.content.Context
import app.trailkeeper.core.CampLaw
import app.trailkeeper.core.GeoPoint
import app.trailkeeper.core.Guide
import app.trailkeeper.core.Laws
import app.trailkeeper.core.Overview
import app.trailkeeper.core.SpotIndex
import app.trailkeeper.core.SpotKind
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import kotlin.concurrent.thread

/** Places to sleep, the camping rules, the guide and the simple world map. All of it is inside the app, so it never needs a signal. */
object Outdoors {
    private lateinit var ctx: Context
    val spots = MutableStateFlow<SpotIndex?>(null)
    private fun text(name: String) = ctx.assets.open(name).bufferedReader().use { it.readText() }
    val laws: Laws by lazy { Laws(text("laws.json")) }
    val guide: Guide by lazy { Guide(text("guide.json")) }
    /** Read in the background, together with the world map. */
    val overview: Overview by lazy { Overview(ctx.assets.open("overview.bin").use { it.readBytes() }) }
    /** The map engine needs a real file, so it is copied out of the app once. */
    val world: File by lazy {
        val f = File(ctx.filesDir, "world.map"); val size = ctx.assets.openFd("world.map").use { it.length }
        if (f.length() != size) ctx.assets.open("world.map").use { i -> f.outputStream().use { i.copyTo(it) } }
        f
    }

    fun init(c: Context) { ctx = c.applicationContext }
    private var warm = false
    /** Loaded when someone opens the app, in the background. A recording that restarts by itself does not need any of it. */
    fun load() {
        if (warm) return; warm = true
        thread(isDaemon = true) { laws; guide; spots.value = SpotIndex(ctx.assets.open("spots.bin").use { it.readBytes() }) }
    }
    fun kinds(o: Options) = buildSet {
        if (o.showBivouacs) add(SpotKind.BIVOUAC); if (o.showShelters) add(SpotKind.SHELTER); if (o.showHuts) add(SpotKind.HUT)
    }
    /** Rules for the downloaded maps around [p], or for all downloaded maps when none reaches it. */
    fun lawsAt(p: GeoPoint?): List<CampLaw> {
        val maps = Maps.installed.value; val here = maps.filter { p != null && it.covers(p) }.ifEmpty { maps }
        return laws.of(here.sortedBy { it.box.latitudeSpan * it.box.longitudeSpan }.flatMap { laws.codes(it.file.nameWithoutExtension) })
    }
}
