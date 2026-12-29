package app.trailkeeper.core

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class Hour(
    val at: Long, val temp: Double, val feels: Double?, val rainChance: Int?, val rainMm: Double, val snowCm: Double,
    val code: Int, val windKmh: Double, val gustKmh: Double, val freezingM: Double?,
)
data class Sun(val rise: Long, val set: Long)
data class Risk(val text: String, val at: Long)
data class ForecastPlace(val name: String, val ele: Double?, val point: GeoPoint, val zone: ZoneId, val hours: List<Hour>, val suns: List<Sun>) {
    fun day(h: Long): LocalDate = Instant.ofEpochMilli(h).atZone(zone).toLocalDate()
    fun days(now: Long): Map<LocalDate, List<Hour>> = hours.filter { it.at > now - 3_600_000 }.groupBy { day(it.at) }
    fun sun(d: LocalDate) = suns.find { day(it.rise) == d }

    /** First time each danger shows up in the coming [forHours]. Limits are cautious, for walking on open ground. */
    fun risks(now: Long, forHours: Int): List<Risk> {
        val h = hours.filter { it.at > now - 3_600_000 && it.at <= now + forHours * 3_600_000L }
        fun first(text: String, test: (Hour) -> Boolean) = h.firstOrNull(test)?.let { Risk(text, it.at) }
        return listOfNotNull(
            first("Thunderstorms") { it.code >= 95 },
            first("Strong gusts, over ${Format.speed(60.0)}") { it.gustKmh >= 60 },
            first("Heavy rain") { it.rainMm >= 5 },
            first("Fresh snow") { it.snowCm >= 1 },
            first("Feels colder than ${Format.temp(-10.0)}") { (it.feels ?: it.temp) <= -10 },
            first("Freezing, so paths may be icy") { it.temp <= 0 || (ele != null && it.freezingM != null && it.freezingM < ele) },
        )
    }
}
data class SavedForecast(val fetchedAt: Long, val places: List<ForecastPlace>) {
    /** False when the forecast was saved for another route or place. */
    fun covers(asks: List<Forecast.Ask>) = asks.all { a ->
        places.any { distanceM(it.point, a.point) < 10_000 && (it.ele == null || a.point.ele == null || Math.abs(it.ele - a.point.ele) < 400) }
    }
}

object Forecast {
    data class Ask(val name: String, val point: GeoPoint)

    /** Start, highest point and finish, leaving out places close to one already chosen. */
    fun places(route: List<GeoPoint>): List<Ask> {
        val top = route.filter { it.ele != null }.maxByOrNull { it.ele!! }
        val out = ArrayList<Ask>()
        for (a in listOfNotNull(Ask("Start", route.first()), top?.let { Ask("Highest point", it) }, Ask("Finish", route.last())))
            if (out.none { distanceM(it.point, a.point) < 5000 && Math.abs((it.point.ele ?: 0.0) - (a.point.ele ?: 0.0)) < 200 }) out.add(a)
        return out
    }

    /** Positions are rounded to about a kilometre, so the weather service never gets your exact spot. */
    fun url(a: List<Ask>): String {
        fun r(v: Double) = String.format(java.util.Locale.US, "%.2f", v)
        val ele = if (a.all { it.point.ele != null }) "&elevation=" + a.joinToString(",") { Math.round(it.point.ele!!).toString() } else ""
        return "https://api.open-meteo.com/v1/forecast?latitude=${a.joinToString(",") { r(it.point.lat) }}&longitude=${a.joinToString(",") { r(it.point.lon) }}$ele" +
            "&hourly=temperature_2m,apparent_temperature,precipitation_probability,precipitation,snowfall,weather_code,wind_speed_10m,wind_gusts_10m,freezing_level_height" +
            "&daily=sunrise,sunset&forecast_days=7&timezone=auto&timeformat=unixtime"
    }

    fun wrap(body: String, asks: List<Ask>, now: Long): String = JSONObject().put("at", now)
        .put("names", JSONArray(asks.map { it.name })).put("lat", JSONArray(asks.map { it.point.lat })).put("lon", JSONArray(asks.map { it.point.lon }))
        .put("data", body.trim().let { if (it.startsWith("[")) JSONArray(it) else JSONArray().put(JSONObject(it)) }).toString()

    fun parse(saved: String): SavedForecast {
        val o = JSONObject(saved); val data = o.getJSONArray("data"); val names = o.getJSONArray("names")
        require(data.length() == names.length() && data.length() > 0)
        return SavedForecast(o.getLong("at"), (0 until data.length()).map { i ->
            val p = data.getJSONObject(i); val h = p.getJSONObject("hourly"); val d = p.getJSONObject("daily"); val t = h.getJSONArray("time")
            fun num(n: String, k: Int): Double? = h.optJSONArray(n)?.let { if (it.isNull(k)) null else it.getDouble(k) }
            val hours = (0 until t.length()).mapNotNull { k ->
                Hour(t.getLong(k) * 1000, num("temperature_2m", k) ?: return@mapNotNull null, num("apparent_temperature", k),
                    num("precipitation_probability", k)?.toInt(), num("precipitation", k) ?: 0.0, num("snowfall", k) ?: 0.0,
                    num("weather_code", k)?.toInt() ?: 0, num("wind_speed_10m", k) ?: 0.0, num("wind_gusts_10m", k) ?: 0.0, num("freezing_level_height", k))
            }
            require(hours.isNotEmpty())
            val up = d.getJSONArray("sunrise"); val down = d.getJSONArray("sunset")
            ForecastPlace(names.getString(i), if (p.isNull("elevation")) null else p.getDouble("elevation"),
                GeoPoint(o.getJSONArray("lat").getDouble(i), o.getJSONArray("lon").getDouble(i)), ZoneId.of(p.getString("timezone")), hours,
                (0 until up.length()).filter { !up.isNull(it) && !down.isNull(it) && up.getLong(it) > 0 }.map { Sun(up.getLong(it) * 1000, down.getLong(it) * 1000) })
        })
    }

    fun describe(code: Int) = when (code) {
        0 -> "Clear"; 1, 2 -> "Some cloud"; 3 -> "Cloudy"; 45, 48 -> "Fog"; in 51..57 -> "Drizzle"; 61, 80 -> "Light rain"; 63, 81 -> "Rain"
        65, 82 -> "Heavy rain"; 66, 67 -> "Freezing rain"; 71, 77, 85 -> "Light snow"; 73 -> "Snow"; 75, 86 -> "Heavy snow"; in 95..99 -> "Thunderstorm"; else -> "Unknown"
    }
}
