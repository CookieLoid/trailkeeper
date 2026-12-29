package app.trailkeeper.core

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Works out whether you are looking at the screen, from touch, the proximity sensor and how the
 * phone is held. It has no Android code in it, so every rule can be tested.
 */
class ScreenAttention(var automatic: Boolean, var idleMs: Long = 60_000) {
    enum class Reason(val label: String) {
        TOUCH("you touched it"), PICKED_UP("you picked it up"), COVERED("the proximity sensor was covered"), FACE_DOWN("the phone was face down"),
        HANGING("the phone was hanging down"), PUT_DOWN("the phone was lying flat and still"), IDLE("there was no touch for a while"), MANUAL("you tapped the moon button")
    }

    var looking = true; private set
    var reason = Reason.TOUCH; private set
    private var lastSeen = 0L
    private var lastTouch = 0L
    private var covered = false
    private var coveredSince = 0L
    private var poseBadSince: Long? = null
    private var stillSince: Long? = null
    private var movedAt = 0L
    private var goodSince: Long? = null
    private var armed = false
    private var gx = 0f; private var gy = 0f; private var gz = 0f; private var primed = false

    fun touch(now: Long) { lastSeen = now; lastTouch = now; stillSince = null; poseBadSince = null; set(true, Reason.TOUCH) }
    fun dim() { armed = false; set(false, Reason.MANUAL) }
    /** The optional camera check saw a face. */
    fun faceSeen(now: Long) { lastSeen = now }

    private val faceDown get() = gz < -5f
    private val hanging get() = gy < -5f && abs(gz) < 7f
    /** Tilted towards someone's face, or flat. In a pocket the screen points sideways instead. */
    private val readable get() = primed && gz > 3f && gy > -3f

    fun proximity(near: Boolean, now: Long) {
        if (near && !covered) coveredSince = now
        covered = near; if (near) goodSince = null
        checkCovered(now)
    }

    /** A hand near the top of the screen also covers the sensor, so one signal is never enough while you use the phone. */
    private fun checkCovered(now: Long) {
        if (!automatic || !looking || !covered || now - lastTouch < 3000) return
        if (now - coveredSince >= if (readable) 8000 else 1500) { armed = true; goodSince = null; set(false, Reason.COVERED) }
    }

    fun accelerometer(x: Float, y: Float, z: Float, now: Long) {
        if (!primed) { gx = x; gy = y; gz = z; primed = true }
        val motion = sqrt((x - gx) * (x - gx) + (y - gy) * (y - gy) + (z - gz) * (z - gz))
        gx += 0.2f * (x - gx); gy += 0.2f * (y - gy); gz += 0.2f * (z - gz)
        if (!automatic) return
        val moving = motion > 0.12f
        if (moving) { movedAt = now; stillSince = null } else if (stillSince == null) stillSince = now
        val stillFor = stillSince?.let { now - it } ?: 0

        if (looking) {
            checkCovered(now); if (!looking) return
            if (faceDown || hanging) {
                val since = poseBadSince ?: now.also { poseBadSince = it }
                // Held above your face while lying down also counts as face down, but a hand is never this still.
                val sure = if (faceDown) stillFor >= 1500 || covered else true
                if (sure && now - since >= 1500 && now - lastTouch >= 3000) {
                    armed = true; goodSince = null
                    set(false, if (faceDown) Reason.FACE_DOWN else Reason.HANGING)
                }
            } else poseBadSince = null
            // Only when lying flat. A steady hand, or a phone leaning on something, can be just as still.
            val flat = gz > 9.2f && abs(gx) < 1.5f && abs(gy) < 1.5f
            if (looking && flat && stillFor >= 30_000 && now - lastSeen >= 30_000) { armed = true; goodSince = null; set(false, Reason.PUT_DOWN) }
        } else {
            // Only wake on a change: out of a pocket, turned over, or picked up again.
            if (faceDown || hanging) armed = true
            val good = !covered && !faceDown && !hanging && gz > 2f && (gy > 2f || gz > 8f)
            if (!good) goodSince = null
            else if (armed && (goodSince != null || motion > 0.6f || reason != Reason.PUT_DOWN)) {
                val since = goodSince ?: now.also { goodSince = it }
                if (now - since >= 400) { lastSeen = now; stillSince = null; poseBadSince = null; set(true, Reason.PICKED_UP) }
            }
        }
    }

    /** The small movements of a hand holding it to read are a sign of use, so allow three times as long. */
    private fun limit(now: Long) = if (readable && now - movedAt < 5000) idleMs * 3 else idleMs
    fun idleSoon(now: Long) = automatic && looking && now - lastSeen >= limit(now) - 5000
    fun tick(now: Long) {
        checkCovered(now)
        if (automatic && looking && now - lastSeen >= limit(now)) { armed = false; set(false, Reason.IDLE) }
    }

    private fun set(v: Boolean, r: Reason) { if (looking != v) reason = r; looking = v }
}
