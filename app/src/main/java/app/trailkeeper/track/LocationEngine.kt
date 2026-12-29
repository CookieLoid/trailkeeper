package app.trailkeeper.track

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.location.altitude.AltitudeConverter
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import app.trailkeeper.core.Fix
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The phone's GPS chip, used directly: no Google services and no internet needed. */
@SuppressLint("MissingPermission")
object LocationEngine {
    private lateinit var ctx: Context
    private lateinit var lm: LocationManager
    private val thread = HandlerThread("gps").apply { start() }
    val handler = Handler(thread.looper)
    private val demand = HashMap<String, Long>()
    private var current: Long? = null
    private var converter: Any? = null
    private val _fix = MutableStateFlow<Fix?>(null)
    val fix: StateFlow<Fix?> = _fix
    var onFix: ((Fix) -> Unit)? = null

    fun init(c: Context) { ctx = c.applicationContext; lm = ctx.getSystemService(LocationManager::class.java) }

    fun allowed() = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    fun gpsOn() = runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)

    /** Each user of GPS says how often it needs a reading. The chip runs at the fastest rate asked for, or stops. */
    fun setDemand(who: String, intervalMs: Long?) = handler.post {
        if (intervalMs == null) demand.remove(who) else demand[who] = intervalMs
        apply()
    }

    private fun apply() {
        val want = if (allowed()) demand.values.minOrNull() else null
        if (want == current) return
        LocationManagerCompat.removeUpdates(lm, listener)
        current = null
        if (want == null) return
        val ok = runCatching {
            LocationManagerCompat.requestLocationUpdates(lm, LocationManager.GPS_PROVIDER,
                LocationRequestCompat.Builder(want).setMinUpdateIntervalMillis(want / 2)
                    .setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY).build(),
                listener, thread.looper)
        }.isSuccess
        if (ok) current = want
    }

    private val listener = object : LocationListenerCompat {
        override fun onLocationChanged(l: Location) {
            if (!l.hasAccuracy()) return
            var ele = if (l.hasAltitude()) l.altitude else null; var sea = false
            if (ele != null && Build.VERSION.SDK_INT >= 34) runCatching {
                // GPS measures height above an ellipsoid, up to 50 m off in Europe. Convert to sea level.
                val conv = (converter as? AltitudeConverter) ?: AltitudeConverter().also { converter = it }
                conv.addMslAltitudeToLocation(ctx, l)
                if (l.hasMslAltitude()) { ele = l.mslAltitudeMeters; sea = true }
            }
            val f = Fix(l.latitude, l.longitude, ele, sea, l.accuracy, if (l.hasSpeed()) l.speed else null,
                if (l.hasBearing()) l.bearing else null, l.time, l.elapsedRealtimeNanos / 1_000_000)
            _fix.value = f; onFix?.invoke(f)
        }
        override fun onProviderDisabled(provider: String) {}
        override fun onProviderEnabled(provider: String) {}
    }
    fun ageMs(f: Fix) = SystemClock.elapsedRealtime() - f.elapsedMs
}
