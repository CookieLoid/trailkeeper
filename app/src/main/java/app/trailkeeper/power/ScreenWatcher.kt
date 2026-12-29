package app.trailkeeper.power

import android.app.Activity
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Surface
import android.view.WindowManager
import app.trailkeeper.core.GeoPoint
import app.trailkeeper.core.ScreenAttention
import app.trailkeeper.data.Prefs
import app.trailkeeper.track.LocationEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs

/**
 * Saves power the moment you stop looking: the map stops, the page goes black (black pixels are
 * off on an OLED screen), brightness drops, and Android is free to turn the screen off.
 */
class ScreenWatcher(private val activity: Activity) : SensorEventListener {
    private val sm = activity.getSystemService(SensorManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val attention = ScreenAttention(true)
    private val face = FaceCheck(activity)
    private var checkingFace = false
    private var onMap = true; private var stayOn = false; private var gps = true; private var compass = true
    private val auto get() = onMap && Prefs.options.value.autoScreen
    private var running = false
    private val _looking = MutableStateFlow(true)
    val looking: StateFlow<Boolean> = _looking
    /** Why the screen last went dark, shown in Settings. */
    val lastDark = MutableStateFlow<String?>(null)
    val heading = MutableStateFlow<Float?>(null)
    private var headingOn = false
    /** Cheaper phones have no gyroscope, but usually still a compass. Without either, the arrow follows your walking direction. */
    private val direction = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) ?: sm.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
    private val rot = FloatArray(9); private val turned = FloatArray(9); private val ori = FloatArray(3)
    @Suppress("DEPRECATION")
    private val proximityLock = activity.getSystemService(PowerManager::class.java).let {
        if (it.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK))
            it.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "trailkeeper:pocket") else null
    }
    private fun now() = SystemClock.elapsedRealtime()

    fun start() {
        running = true; attention.touch(now()); optionsChanged()
    }
    fun stop() {
        running = false; main.removeCallbacks(ticker); sm.unregisterListener(this); headingOn = false
        if (proximityLock?.isHeld == true) proximityLock.release()
        face.cancel(); checkingFace = false; LocationEngine.setDemand("screen", null)
    }
    fun optionsChanged() {
        if (!running) return
        val o = Prefs.options.value
        attention.automatic = auto; attention.idleMs = o.idleSeconds * 1000L
        sm.unregisterListener(this); headingOn = false; main.removeCallbacks(ticker)
        if (auto) {
            main.post(ticker)
            sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
            sm.getDefaultSensor(Sensor.TYPE_PROXIMITY)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
        }
        publish(true)
    }
    /** Dimming by itself is only for the map. Planning at a table must not go dark, and SOS stays lit. */
    fun screen(map: Boolean, sos: Boolean, position: Boolean, direction: Boolean) {
        if (map == onMap && sos == stayOn && gps == position && compass == direction) return
        onMap = map; stayOn = sos; gps = position; compass = direction; attention.touch(now()); optionsChanged()
    }
    fun touched() { attention.touch(now()); publish() }
    fun dim() { attention.dim(); publish() }

    private val ticker = object : Runnable {
        override fun run() {
            val t = now()
            if (auto && Prefs.options.value.faceCheck && attention.idleSoon(t) && !checkingFace) {
                checkingFace = true
                face.check { seen -> main.post { if (seen) attention.faceSeen(now()); checkingFace = false } }
            }
            if (!checkingFace) attention.tick(t)
            publish(); if (auto && running) main.postDelayed(this, 1000)
        }
    }

    private fun publish(force: Boolean = false) {
        val on = attention.looking
        if (!force && on == _looking.value) return
        _looking.value = on
        if (!on) lastDark.value = attention.reason.label
        // This lets Android switch the panel off by itself when covered, so only hold it once you stopped looking.
        if (!on && auto && running) { if (proximityLock?.isHeld == false) proximityLock.acquire() } else if (proximityLock?.isHeld == true) proximityLock.release()
        val w = activity.window
        w.attributes = w.attributes.apply { screenBrightness = if (on) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE else 0.01f }
        if (on && (auto || stayOn)) w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        LocationEngine.setDemand("screen", if (on && running && gps) 2000 else null)
        val s = direction
        // Five times a second is plenty for an arrow, and each change redraws the map.
        if (on && running && compass && !headingOn && s != null) { sm.registerListener(this, s, 200_000); headingOn = true }
        if (!on && headingOn) { sm.unregisterListener(this, s); headingOn = false }
    }

    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_PROXIMITY -> attention.proximity(e.values[0] < minOf(e.sensor.maximumRange, 5f), now())
            Sensor.TYPE_ACCELEROMETER -> attention.accelerometer(e.values[0], e.values[1], e.values[2], now())
            Sensor.TYPE_ROTATION_VECTOR, Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rot, e.values)
                val (x, y) = when (turn()) {
                    Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X; Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
                    Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X; else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
                }
                SensorManager.remapCoordinateSystem(rot, x, y, turned); SensorManager.getOrientation(turned, ori)
                val deg = (Math.toDegrees(ori[0].toDouble()).toFloat() + declination() + 720) % 360
                val old = heading.value
                if (old == null || Math.abs((deg - old + 540) % 360 - 180) > 4) heading.value = deg
                return
            }
        }
        publish()
    }
    /** Which way up the screen is, so the arrow is also right when you hold the phone sideways. */
    @Suppress("DEPRECATION")
    private fun turn() = (if (Build.VERSION.SDK_INT >= 30) activity.display else activity.windowManager.defaultDisplay)?.rotation ?: Surface.ROTATION_0

    /** A compass points to magnetic north, which is over 15 degrees off in parts of the world. Maps use true north. */
    private fun declination(): Float {
        val f = LocationEngine.fix.value ?: return 0f; val at = declinedAt
        if (at == null || abs(at.lat - f.lat) > 0.3 || abs(at.lon - f.lon) > 0.3) {
            declinedAt = f.point; declined = GeomagneticField(f.lat.toFloat(), f.lon.toFloat(), (f.ele ?: 0.0).toFloat(), System.currentTimeMillis()).declination
        }
        return declined
    }
    private var declinedAt: GeoPoint? = null; private var declined = 0f

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
}
