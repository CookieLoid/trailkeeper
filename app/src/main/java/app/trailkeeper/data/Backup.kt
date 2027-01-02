package app.trailkeeper.data

import android.content.Context
import android.net.Uri
import app.trailkeeper.core.Archive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/** Everything you made, in one file that you keep where you like: routes, treks, names, packing lists and settings. Maps are left out, as you can download those again. */
object Backup {
    private lateinit var ctx: Context
    fun init(c: Context) { ctx = c.applicationContext }
    data class Result(val routes: Int, val treks: Int, val settings: Boolean)
    private val folders get() = mapOf("routes" to Store.routesDir, "tracks" to Store.tracksDir)
    private val settings get() = File(ctx.filesDir, "settings.json")

    /** A name with the date, so a new back-up never lands on top of an old one by accident. */
    fun fileName() = "Trailkeeper-${java.time.LocalDate.now()}.zip"
    suspend fun write(to: Uri): Result? = withContext(Dispatchers.IO) {
        runCatching {
            Prefs.keepCopy(); val n = ctx.contentResolver.openOutputStream(to, "wt")!!.use { Archive.write(it, folders, mapOf("settings.json" to settings)) { f -> f.nameWithoutExtension != Prefs.activeTrack } }
            // Only a file that reads back counts as a back-up.
            val seen = ctx.contentResolver.openInputStream(to)!!.use { Archive.list(it) }; check(seen == n) { "written $n, read $seen" }
            Prefs.lastBackup = System.currentTimeMillis(); Result(Store.routesDir.count("gpx"), Store.tracksDir.count("csv") - if (Prefs.activeTrack != null) 1 else 0, true)
        }.getOrNull()
    }
    private fun File.count(type: String) = listFiles { f -> f.extension == type }.orEmpty().size
    /** Adds what is missing. Nothing you have is replaced, and settings only come along on a phone where you have not made anything yet. */
    suspend fun read(from: Uri): Result? = withContext(Dispatchers.IO) {
        runCatching {
            val fresh = Store.routesDir.count("gpx") + Store.tracksDir.count("csv") == 0; val part = File(ctx.cacheDir, "restore").apply { deleteRecursively(); mkdirs() }
            try {
                ctx.contentResolver.openInputStream(from)!!.use { Archive.read(it, part, folders.keys, setOf("settings.json")) }
                val new = Archive.merge(part, folders); val s = File(part, "settings.json").takeIf { fresh && it.exists() }?.let { runCatching { Prefs.restore(JSONObject(it.readText())) }.isSuccess } ?: false
                Store.refresh(); Result(new.count { it.endsWith(".gpx") }, new.count { it.endsWith(".csv") }, s)
            } finally { part.deleteRecursively() }
        }.getOrNull()
    }
}
