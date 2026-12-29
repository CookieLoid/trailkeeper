package app.trailkeeper.core

import java.io.Closeable
import java.io.File
import java.io.FileOutputStream

/**
 * Append-only track file. Each reading is one line, handed to Android as it arrives, so an app crash
 * loses nothing. Only a dead battery can cost the last half minute, and reading skips damaged lines.
 * Forcing it to the chip more often than that keeps the storage awake for no real gain.
 */
class TrackJournal(private val file: File, private val syncEveryMs: Long = 30_000) : Closeable {
    private val out: FileOutputStream
    private var lastSync = 0L

    init {
        val torn = file.exists() && file.length() > 0 &&
            java.io.RandomAccessFile(file, "r").use { it.seek(it.length() - 1); it.read() != '\n'.code }
        out = FileOutputStream(file, true)
        if (torn) out.write('\n'.code)
    }

    fun append(p: GeoPoint, accuracy: Float, nowMs: Long) {
        out.write("${p.time ?: nowMs},${p.lat},${p.lon},${p.ele ?: ""},$accuracy;\n".toByteArray())
        if (nowMs - lastSync >= syncEveryMs || nowMs < lastSync) { out.fd.sync(); lastSync = nowMs }
    }

    override fun close() { runCatching { out.fd.sync() }; out.close() }

    companion object {
        fun read(file: File): List<Pair<GeoPoint, Float>> {
            if (!file.exists()) return emptyList()
            return file.useLines { lines -> lines.mapNotNull(::parse).toList() }
        }
        private fun parse(line: String): Pair<GeoPoint, Float>? {
            if (!line.endsWith(";")) return null
            val f = line.dropLast(1).split(',')
            if (f.size != 5) return null
            val t = f[0].toLongOrNull() ?: return null
            val lat = f[1].toDoubleOrNull()?.takeIf { it in -90.0..90.0 } ?: return null
            val lon = f[2].toDoubleOrNull()?.takeIf { it in -180.0..180.0 } ?: return null
            return GeoPoint(lat, lon, f[3].toDoubleOrNull(), t) to (f[4].toFloatOrNull() ?: return null)
        }
    }
}

/** Running totals that ignore the wobble GPS shows while you stand still. */
class TrackStats {
    var distanceM = 0.0; private set
    var ascentM = 0.0; private set
    var startMs: Long? = null; private set
    var endMs: Long? = null; private set
    private var anchor: GeoPoint? = null
    private var refEle: Double? = null

    fun add(p: GeoPoint, accuracy: Float) {
        if (startMs == null) startMs = p.time
        endMs = p.time
        if (accuracy > 40) return
        val a = anchor
        if (a == null) anchor = p
        else {
            val d = distanceM(a, p)
            if (d < maxOf(5.0, accuracy * 0.5)) return
            distanceM += d; anchor = p
        }
        val e = p.ele ?: return
        val r = refEle
        if (r == null) refEle = e
        else if (e - r >= 10) { ascentM += e - r; refEle = e }
        else if (r - e >= 10) refEle = e
    }
}
