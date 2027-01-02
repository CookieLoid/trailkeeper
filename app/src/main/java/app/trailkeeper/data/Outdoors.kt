package app.trailkeeper.data

import android.content.Context
import app.trailkeeper.core.CampLaw
import app.trailkeeper.core.GeoPoint
import app.trailkeeper.core.Guide
import app.trailkeeper.core.Lang
import app.trailkeeper.core.Laws
import app.trailkeeper.core.MarkIndex
import app.trailkeeper.core.Overview
import app.trailkeeper.core.SpotIndex
import app.trailkeeper.core.SpotKind
import app.trailkeeper.core.TallIndex
import app.trailkeeper.core.Words
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import kotlin.concurrent.thread

/** Places to sleep, the camping rules, the guide and the simple world map. All of it is inside the app, so it never needs a signal. */
object Outdoors {
    private lateinit var ctx: Context
    val spots = MutableStateFlow<SpotIndex?>(null)
    val tall = MutableStateFlow<TallIndex?>(null)
    private fun text(name: String) = ctx.assets.open(name).bufferedReader().use { it.readText() }
    /** Something in your language. Made again only when you choose another one. */
    class Said<T : Any>(private val make: () -> T) {
        @Volatile private var kept: Pair<Lang, T>? = null
        fun get(): T { val l = Words.lang; kept?.let { if (it.first == l) return it.second }; return synchronized(this) { kept?.takeIf { it.first == l }?.second ?: make().also { kept = l to it } } }
    }
    private val lawsIn = Said { Laws(text("laws.json")) }; private val guideIn = Said { Guide(text("guide.json")) }
    val laws: Laws get() = lawsIn.get(); val guide: Guide get() = guideIn.get()
    /** Read in the background, together with the world map. */
    val overview: Overview by lazy { Overview(ctx.assets.open("overview.bin").use { it.readBytes() }) }
    /** Landmarks for the online map and for search. Android reads the part it needs straight from the app file. */
    val marks: MarkIndex? by lazy { runCatching { ctx.assets.openFd("landmarks.pack").use { f -> java.io.FileInputStream(f.fileDescriptor).use { MarkIndex(it.channel.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, f.startOffset, f.length)) } } }.getOrNull() }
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
        thread(isDaemon = true) { laws; guide; spots.value = SpotIndex(ctx.assets.open("spots.bin").use { it.readBytes() }); tall.value = TallIndex(ctx.assets.open("tall.bin").use { it.readBytes() }) }
    }
    private val SHELTERS = setOf("wilderness_hut", "wilderness_hut_private", "shelter_basic_hut", "shelter", "shelter_rock"); private val HUTS = setOf("alpine_hut", "alpine_hut_winter", "alpine_hut_private")
    fun kinds(o: Options) = buildSet {
        // The worldwide list and the map both show huts, so turning those symbols off turns off both.
        if (o.showBivouacs) add(SpotKind.BIVOUAC); if (o.showShelters && !o.hidden.containsAll(SHELTERS)) add(SpotKind.SHELTER); if (o.showHuts && !o.hidden.containsAll(HUTS)) add(SpotKind.HUT)
    }
    /** Rules for the downloaded maps around [p], or for all downloaded maps when none reaches it. */
    fun lawsAt(p: GeoPoint?): List<CampLaw> {
        val maps = Maps.installed.value; val here = maps.filter { p != null && it.covers(p) }.ifEmpty { maps }
        return laws.of(here.sortedBy { it.box.latitudeSpan * it.box.longitudeSpan }.flatMap { laws.codes(it.file.nameWithoutExtension) })
    }
}
