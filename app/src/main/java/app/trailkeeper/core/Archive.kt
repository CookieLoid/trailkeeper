package app.trailkeeper.core

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** The zip file behind a back-up: a few folders with plain files. The GPX files in it also open in other apps. */
object Archive {
    private val KINDS = setOf("gpx", "csv", "json", "name")
    private const val MARK = "trailkeeper.txt"
    /** No back-up is ever this big. A damaged or hostile file must not fill the phone. */
    private const val MOST = 1L shl 30

    fun write(to: OutputStream, folders: Map<String, File>, files: Map<String, File>, keep: (File) -> Boolean): Int = ZipOutputStream(to.buffered()).use { z ->
        var n = 0
        fun put(name: String, f: File) { z.putNextEntry(ZipEntry(name).apply { time = f.lastModified() }); f.inputStream().use { it.copyTo(z) }; z.closeEntry(); n++ }
        z.putNextEntry(ZipEntry(MARK)); z.write("Trailkeeper back-up 1\n".toByteArray()); z.closeEntry()
        folders.forEach { (name, dir) -> dir.listFiles().orEmpty().filter { it.isFile && it.extension in KINDS && keep(it) }.sortedBy { it.name }.forEach { put("$name/${it.name}", it) } }
        files.forEach { (name, f) -> if (f.exists()) put(name, f) }; n
    }
    /** How many files are in it. Reads everything, so damage shows. */
    fun list(from: InputStream): Int = ZipInputStream(from.buffered()).use { z -> var n = 0; val b = ByteArray(1 shl 16); while (true) { val e = z.nextEntry ?: break; while (z.read(b) >= 0) { }; if (e.name != MARK) n++ }; n }
    /** Unpacks into an empty folder. Names we did not write ourselves are left out, so a file can never land anywhere else. */
    fun read(from: InputStream, into: File, folders: Set<String>, files: Set<String>) {
        var ours = false; var left = MOST; val b = ByteArray(1 shl 16)
        ZipInputStream(from.buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break; if (e.name == MARK) { ours = true; continue }
                val p = e.name.split('/'); val good = (p.size == 1 && p[0] in files) || (p.size == 2 && p[0] in folders && Regex("""[0-9]{1,20}\.[a-z]+""").matches(p[1]) && p[1].substringAfter('.') in KINDS); if (!good) continue
                val f = File(into, e.name); f.parentFile!!.mkdirs(); f.outputStream().use { o -> while (true) { val n = z.read(b); if (n < 0) break; left -= n; check(left > 0) { "too big" }; o.write(b, 0, n) } }
            }
        }
        check(ours) { "not a back-up of this app" }
    }
    /** Moves over what is not there yet, and says what that was. A route keeps its plan and a trek its name only when it is new itself. */
    fun merge(from: File, to: Map<String, File>): List<String> {
        val out = ArrayList<String>()
        for ((name, dir) in to) File(from, name).listFiles().orEmpty().groupBy { it.nameWithoutExtension }.forEach { (id, list) ->
            val main = list.find { it.extension == "gpx" || it.extension == "csv" } ?: return@forEach; if (File(dir, main.name).exists()) return@forEach
            for (f in list.sortedBy { it == main }) { val part = File(dir, "${f.name}.part"); f.copyTo(part, true); check(part.renameTo(File(dir, f.name))) { "could not save $id" }; out.add(f.name) }
        }
        return out
    }
}
