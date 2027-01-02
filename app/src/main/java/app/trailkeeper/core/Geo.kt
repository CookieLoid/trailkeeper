package app.trailkeeper.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

const val EARTH_M = 6_371_008.8

data class GeoPoint(val lat: Double, val lon: Double, val ele: Double? = null, val time: Long? = null)

/** One GPS reading. [elapsedMs] is time since boot, so its age stays right if the clock changes. */
data class Fix(
    val lat: Double, val lon: Double, val ele: Double?, val eleIsSeaLevel: Boolean,
    val accuracy: Float, val speed: Float?, val bearing: Float?, val time: Long, val elapsedMs: Long,
) {
    val point get() = GeoPoint(lat, lon, ele, time)
}

fun distanceM(a: GeoPoint, b: GeoPoint): Double {
    val p1 = Math.toRadians(a.lat); val p2 = Math.toRadians(b.lat)
    val s1 = sin((p2 - p1) / 2); val s2 = sin(Math.toRadians(b.lon - a.lon) / 2)
    return 2 * EARTH_M * asin(sqrt((s1 * s1 + cos(p1) * cos(p2) * s2 * s2).coerceAtMost(1.0)))
}

/** Compass direction from [a] to [b], in degrees from true north. */
fun bearing(a: GeoPoint, b: GeoPoint): Double {
    val p1 = Math.toRadians(a.lat); val p2 = Math.toRadians(b.lat); val d = Math.toRadians(b.lon - a.lon)
    return (Math.toDegrees(kotlin.math.atan2(sin(d) * cos(p2), cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(d))) + 360) % 360
}

/** Climb in metres. Changes under [threshold] are treated as noise. */
fun ascentM(elevations: List<Double>, threshold: Double = 5.0): Double {
    var ref = elevations.firstOrNull() ?: return 0.0
    var up = 0.0
    for (e in elevations) when {
        e - ref >= threshold -> { up += e - ref; ref = e }
        ref - e >= threshold -> ref = e
    }
    return up
}

object Format {
    fun decimal(lat: Double, lon: Double): String = String.format(Locale.US, "%.5f, %.5f", lat, lon)

    private fun dms(v: Double, pos: Char, neg: Char): String {
        val tenths = Math.round(abs(v) * 36000)
        return String.format(Locale.US, "%d° %02d' %04.1f\" %c",
            tenths / 36000, tenths % 36000 / 600, tenths % 600 / 10.0, if (v < 0) neg else pos)
    }
    fun dmsLat(lat: Double) = dms(lat, 'N', 'S')
    fun dmsLon(lon: Double) = dms(lon, 'E', 'W')

    /** Miles, feet and Fahrenheit instead of metric units. Follows the setting. */
    @Volatile var imperial = false
    private const val FT = 3.28084; private const val MI = 1609.344

    /** With a comma or a point, as people write it in your language. Positions always keep the point, as rescuers expect. */
    fun number(v: Double, digits: Int): String = String.format(if (Words.lang == Lang.EN) Locale.US else Words.lang.locale, "%.${digits}f", v)

    // A number and its unit stay together on one line.
    fun distance(m: Double): String = when {
        imperial -> if (m * FT < 1000) "${Math.round(m * FT)}\u00a0ft" else number(m / MI, 1) + "\u00a0mi"
        m < 1000 -> "${Math.round(m)}\u00a0m"
        else -> number(m / 1000, 1) + "\u00a0km"
    }
    fun height(m: Double) = if (imperial) "${Math.round(m * FT)}\u00a0ft" else "${Math.round(m)}\u00a0m"
    fun speed(kmh: Double) = if (imperial) "${Math.round(kmh * 1000 / MI)}\u00a0mph" else "${Math.round(kmh)}\u00a0km/h"
    /** Without the letter, for lists where the unit is clear. */
    fun degrees(c: Double) = Math.round(if (imperial) c * 9 / 5 + 32 else c)
    fun temp(c: Double) = "${degrees(c)}\u00a0°" + if (imperial) "F" else "C"
    fun rain(mm: Double): String = if (imperial) number(mm / 25.4, 2) + "\u00a0in" else number(mm, 1) + "\u00a0mm"
    fun snow(cm: Double): String = if (imperial) number(cm / 2.54, 1) + "\u00a0in" else number(cm, 1) + "\u00a0cm"

    private val winds = listOf(key("north"), key("north-east"), key("east"), key("south-east"), key("south"), key("south-west"), key("west"), key("north-west"))
    fun wind(degrees: Double) = tr(winds[Math.round(degrees / 45).toInt() % 8])
    private val hm = java.time.format.DateTimeFormatter.ofPattern("HH:mm")
    /** Clock time in the phone's own time zone. */
    fun clock(ms: Long): String = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).format(hm)

    fun duration(ms: Long): String {
        val min = ms / 60000
        return if (min < 60) "$min\u00a0min" else "${min / 60}\u00a0${tr("h")}\u00a0${String.format(Locale.US, "%02d", min % 60)}"
    }
    fun age(ms: Long): String = when {
        ms < 60_000 -> "${ms / 1000}\u00a0s"
        ms < 3_600_000 -> "${ms / 60_000}\u00a0min"
        else -> "${ms / 3_600_000}\u00a0${tr("h")}"
    }
}
