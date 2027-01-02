package app.trailkeeper.core

import kotlin.math.abs
import kotlin.math.floor

/** The map goes round the world. East of New Zealand comes America again, so the same place can be on the map more than once. */
object Globe {
    /** Which copies of the world are on a screen from [left], in map pixels. 0 is the usual one, -1 the one to its west. */
    fun copies(left: Double, width: Int, world: Double): IntRange = floor(left / world).toInt()..floor((left + width - 1) / world).toInt()
    /** The same meridian between -180 and 180. */
    fun lon(l: Double): Double = if (l in -180.0..180.0) l else (l + 180).mod(360.0) - 180
    /** The same meridian, on the side that is closest to [to]. */
    fun near(l: Double, to: Double): Double = when { l - to > 180 -> near(l - 360, to); l - to < -180 -> near(l + 360, to); else -> l }
    /** Longitudes that go on past 180, so a line over the date line does not run back around the whole world. */
    fun along(points: List<GeoPoint>, from: Double? = null): List<Double> { var last = from; return points.map { p -> (last?.let { near(p.lon, it) } ?: p.lon).also { last = it } } }
    /** A place on the way from [a] to [b], with [t] from 0 to 1. It takes the short way round. */
    fun between(a: GeoPoint, b: GeoPoint, t: Double) = GeoPoint(a.lat + t * (b.lat - a.lat), lon(a.lon + t * (near(b.lon, a.lon) - a.lon)))
    fun crosses(l: Double) = abs(l) > 180
}
