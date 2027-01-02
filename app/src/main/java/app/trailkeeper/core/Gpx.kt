package app.trailkeeper.core

import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.io.Writer
import java.time.Instant
import java.time.OffsetDateTime

data class Waypoint(val name: String, val point: GeoPoint)
data class Gpx(val name: String?, val points: List<GeoPoint>, val waypoints: List<Waypoint>)

class GpxException(message: String) : Exception(message)

object GpxIo {
    fun read(input: InputStream, parser: XmlPullParser): Gpx {
        val track = ArrayList<GeoPoint>(); val route = ArrayList<GeoPoint>(); val wpts = ArrayList<Waypoint>()
        var fileName: String? = null; var trackName: String? = null
        var lat = Double.NaN; var lon = Double.NaN
        var ele: Double? = null; var time: Long? = null; var wptName: String? = null
        val path = ArrayDeque<String>(); val text = StringBuilder()
        try {
            parser.setInput(input, null)
            var ev = parser.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                when (ev) {
                    XmlPullParser.START_TAG -> {
                        val tag = parser.name.substringAfter(':')
                        path.addLast(tag); text.setLength(0)
                        if (tag == "trkpt" || tag == "rtept" || tag == "wpt") {
                            lat = parser.getAttributeValue(null, "lat")?.toDoubleOrNull() ?: Double.NaN
                            lon = parser.getAttributeValue(null, "lon")?.toDoubleOrNull() ?: Double.NaN
                            ele = null; time = null; wptName = null
                        }
                    }
                    XmlPullParser.TEXT -> text.append(parser.text)
                    XmlPullParser.END_TAG -> {
                        val tag = path.removeLast(); val parent = path.lastOrNull()
                        val inPoint = parent == "trkpt" || parent == "rtept" || parent == "wpt"
                        val value = text.toString().trim()
                        when {
                            tag == "ele" && inPoint -> ele = value.toDoubleOrNull()?.takeIf { it.isFinite() }
                            tag == "time" && inPoint -> time = parseTime(value)
                            tag == "name" && parent == "wpt" -> wptName = value
                            tag == "name" && parent == "metadata" -> fileName = value
                            tag == "name" && (parent == "trk" || parent == "rte") && trackName == null -> trackName = value
                            tag == "trkpt" || tag == "rtept" || tag == "wpt" ->
                                if (lat in -90.0..90.0 && lon in -180.0..180.0) {
                                    val p = GeoPoint(lat, lon, ele, time)
                                    when (tag) {
                                        "trkpt" -> track.add(p)
                                        "rtept" -> route.add(p)
                                        else -> wpts.add(Waypoint(wptName.orEmpty(), p))
                                    }
                                }
                        }
                        text.setLength(0)
                    }
                }
                ev = parser.next()
            }
        } catch (e: Exception) {
            throw GpxException(tr("This file is damaged or is not a GPX file."))
        }
        val points = if (track.size >= 2) track else route
        if (points.size < 2) throw GpxException(tr("This GPX file has no route in it."))
        return Gpx(trackName?.ifBlank { null } ?: fileName?.ifBlank { null }, points, wpts)
    }

    private fun parseTime(s: String): Long? = try {
        OffsetDateTime.parse(s).toInstant().toEpochMilli()
    } catch (e: Exception) { null }

    fun write(out: Writer, name: String, points: List<GeoPoint>, waypoints: List<Waypoint> = emptyList()) {
        out.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        out.write("<gpx version=\"1.1\" creator=\"Trailkeeper\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        for (w in waypoints) {
            out.write("<wpt lat=\"${w.point.lat}\" lon=\"${w.point.lon}\"><name>${esc(w.name)}</name></wpt>\n")
        }
        out.write("<trk><name>${esc(name)}</name><type>hiking</type><trkseg>\n")
        for (p in points) {
            out.write("<trkpt lat=\"${p.lat}\" lon=\"${p.lon}\">")
            p.ele?.let { out.write("<ele>$it</ele>") }
            p.time?.let { out.write("<time>${Instant.ofEpochMilli(it)}</time>") }
            out.write("</trkpt>\n")
        }
        out.write("</trkseg></trk>\n</gpx>\n")
        out.flush()
    }

    /** As a route: a list of turns, which is what devices without a map screen navigate by. */
    fun writeRoute(out: Writer, name: String, points: List<GeoPoint>) {
        out.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<gpx version=\"1.1\" creator=\"Trailkeeper\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n<rte><name>${esc(name)}</name>\n")
        for (p in points) out.write("<rtept lat=\"${p.lat}\" lon=\"${p.lon}\">${p.ele?.let { "<ele>$it</ele>" } ?: ""}</rtept>\n")
        out.write("</rte>\n</gpx>\n"); out.flush()
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
