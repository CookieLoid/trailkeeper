package app.trailkeeper.core

import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.atanh
import kotlin.math.cos
import kotlin.math.cosh
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan

/** A place in metres on the worldwide kilometre grid (UTM on WGS84), which paper maps, rescuers and GPS devices share. */
data class Utm(val zone: Int, val north: Boolean, val e: Double, val n: Double) {
    /** The same place as a military grid reference, such as 31U GR 05 57. [digits] is the number of digits for each direction. */
    fun mgrs(digits: Int = 4): String {
        val lat = back(this).lat; val band = "CDEFGHJKLMNPQRSTUVWX"[floor((lat + 80) / 8).toInt().coerceIn(0, 19)]
        val col = "ABCDEFGHJKLMNPQRSTUVWXYZ"[((zone - 1) % 3) * 8 + (e / 100_000).toInt() - 1]; val row = "ABCDEFGHJKLMNPQRSTUV"[((n / 100_000).toInt() + if (zone % 2 == 0) 5 else 0) % 20]
        val step = (1..5 - digits).fold(1) { a, _ -> a * 10 }; fun part(v: Double) = String.format(Locale.ROOT, "%0${digits}d", (v % 100_000).toInt() / step)
        return "$zone$band $col$row" + if (digits > 0) " ${part(e)} ${part(n)}" else ""
    }

    companion object {
        private const val A = 6378137.0; private const val F = 1 / 298.257223563; private const val K0 = 0.9996
        private val N = F / (2 - F); private val R = A / (1 + N) * (1 + N * N / 4 + N * N * N * N / 64); private val ECC = sqrt(F * (2 - F))
        private val ALPHA = doubleArrayOf(N / 2 - 2 * N * N / 3 + 5 * N * N * N / 16, 13 * N * N / 48 - 3 * N * N * N / 5, 61 * N * N * N / 240)
        private val BETA = doubleArrayOf(N / 2 - 2 * N * N / 3 + 37 * N * N * N / 96, N * N / 48 + N * N * N / 15, 17 * N * N * N / 480)
        private val DELTA = doubleArrayOf(2 * N - 2 * N * N / 3 - 2 * N * N * N, 7 * N * N / 3 - 8 * N * N * N / 5, 56 * N * N * N / 15)

        /** Zones are 6 degrees wide, except around Norway and Svalbard. */
        fun zone(p: GeoPoint): Int {
            val lon = ((p.lon + 180) % 360 + 360) % 360 - 180
            if (p.lat >= 56 && p.lat < 64 && lon >= 3 && lon < 12) return 32
            if (p.lat >= 72 && p.lat < 84) { if (lon in 0.0..<9.0) return 31; if (lon in 9.0..<21.0) return 33; if (lon in 21.0..<33.0) return 35; if (lon in 33.0..<42.0) return 37 }
            return (floor((lon + 180) / 6).toInt() + 1).coerceIn(1, 60)
        }
        private fun middle(zone: Int) = Math.toRadians(zone * 6.0 - 183)
        /** [zone] can be a neighbour's, to keep one straight grid on a sheet that crosses the edge of a zone. */
        fun of(p: GeoPoint, zone: Int = zone(p), north: Boolean = p.lat >= 0): Utm {
            val lat = Math.toRadians(p.lat); val dl = Math.toRadians(p.lon) - middle(zone); val s = sin(lat); val t = sinh(atanh(s) - ECC * atanh(ECC * s))
            val xi = atan2(t, cos(dl)); val eta = atanh(sin(dl) / sqrt(1 + t * t)); var x = eta; var y = xi
            for (j in 1..3) { x += ALPHA[j - 1] * cos(2 * j * xi) * sinh(2 * j * eta); y += ALPHA[j - 1] * sin(2 * j * xi) * cosh(2 * j * eta) }
            return Utm(zone, north, 500_000 + K0 * R * x, (if (north) 0.0 else 10_000_000.0) + K0 * R * y)
        }
        fun back(u: Utm): GeoPoint {
            val xi = (u.n - if (u.north) 0.0 else 10_000_000.0) / (K0 * R); val eta = (u.e - 500_000) / (K0 * R); var x = xi; var y = eta
            for (j in 1..3) { x -= BETA[j - 1] * sin(2 * j * xi) * cosh(2 * j * eta); y -= BETA[j - 1] * cos(2 * j * xi) * sinh(2 * j * eta) }
            val chi = asin(sin(x) / cosh(y)); var lat = chi; for (j in 1..3) lat += DELTA[j - 1] * sin(2 * j * chi)
            return GeoPoint(Math.toDegrees(lat), Math.toDegrees(middle(u.zone) + atan2(sinh(y), cos(x))))
        }
        /** How far grid north lies to the east of true north, in degrees. */
        fun convergence(p: GeoPoint, zone: Int = zone(p)) = Math.toDegrees(atan(tan(Math.toRadians(p.lon) - middle(zone)) * sin(Math.toRadians(p.lat))))
        fun angle(deg: Double) = String.format(Locale.ROOT, "%.1f° %s", abs(deg), if (deg < 0) "W" else "E")
    }
}
