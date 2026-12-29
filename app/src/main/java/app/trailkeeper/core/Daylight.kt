package app.trailkeeper.core

import java.time.LocalDate
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/** Sunrise and sunset worked out on the phone, so it needs no signal. NOAA's method for a flat horizon: in a valley it gets dark earlier. */
object Daylight {
    /** Both are null when the sun does not rise or set that day, near the poles. */
    data class Day(val rise: Long?, val set: Long?)

    fun of(p: GeoPoint, date: LocalDate): Day = Day(event(p, date, true), event(p, date, false))

    private fun event(p: GeoPoint, date: LocalDate, rise: Boolean): Long? {
        val lat = Math.toRadians(p.lat); var minutes = 720 - 4 * p.lon
        repeat(3) {
            val t = (date.toEpochDay() + 2440587.5 + minutes / 1440 - 2451545) / 36525
            val l0 = Math.toRadians((280.46646 + t * (36000.76983 + t * 0.0003032)) % 360); val m = Math.toRadians(357.52911 + t * (35999.05029 - 0.0001537 * t))
            val e = 0.016708634 - t * (0.000042037 + 0.0000001267 * t)
            val c = sin(m) * (1.914602 - t * (0.004817 + 0.000014 * t)) + sin(2 * m) * (0.019993 - 0.000101 * t) + sin(3 * m) * 0.000289
            val om = Math.toRadians(125.04 - 1934.136 * t); val sun = l0 + Math.toRadians(c - 0.00569 - 0.00478 * sin(om))
            val tilt = Math.toRadians(23.439291 - 0.0130042 * t + 0.00256 * cos(om)); val decl = asin(sin(tilt) * sin(sun))
            val y = tan(tilt / 2) * tan(tilt / 2)
            val eq = 4 * Math.toDegrees(y * sin(2 * l0) - 2 * e * sin(m) + 4 * e * y * sin(m) * cos(2 * l0) - 0.5 * y * y * sin(4 * l0) - 1.25 * e * e * sin(2 * m))
            val x = cos(Math.toRadians(90.833)) / (cos(lat) * cos(decl)) - tan(lat) * tan(decl)
            if (x < -1 || x > 1) return null
            val ha = Math.toDegrees(acos(x)); minutes = 720 - 4 * (p.lon + if (rise) ha else -ha) - eq
        }
        return date.toEpochDay() * 86_400_000L + (minutes * 60_000).toLong()
    }
}
