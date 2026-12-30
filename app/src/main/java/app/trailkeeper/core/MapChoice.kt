package app.trailkeeper.core

/** An area on the map in degrees. */
data class Area(val south: Double, val west: Double, val north: Double, val east: Double)

/**
 * Decides whether the whole screen shows your own maps or the online one. Never both side by side, as they look too different.
 * Your own map is the safety net: it comes back when the online map does not arrive.
 */
class MapChoice {
    /** The overview is for zoomed out, and never mixed with the others. */
    enum class Show { OWN, ONLINE, OVERVIEW }
    private var now = Show.OWN; private var lastFull = 0L; private var gaveUp = false
    /** When to look again, because an online map that stays incomplete makes way for your own. */
    var checkAt = 0L; private set

    /**
     * [share] is how much of the screen your own maps cover, from 0 to 1. [middle] is true when they cover its middle.
     * [full] is true when there is an online picture for every part of the screen. [close] means closer in than online pictures stay sharp.
     */
    fun pick(share: Double, middle: Boolean, online: Boolean, ownFirst: Boolean, close: Boolean, full: Boolean, time: Long): Show {
        checkAt = 0
        if (full) { lastFull = time; gaveUp = false }
        now = when {
            share <= 0 -> Show.ONLINE
            close && middle -> Show.OWN
            share >= WHOLE && (ownFirst || !online) -> Show.OWN
            // Without internet, squares seen before only help where your own map does not reach.
            !online -> if (!middle && full) Show.ONLINE else Show.OWN
            full -> Show.ONLINE
            // You look outside your own maps. A strip of them at the edge would not help, so the overview waits with you.
            !middle -> Show.ONLINE
            gaveUp -> Show.OWN
            // New squares usually come within a second. Until then keep what you see, but never start with a small patch of map.
            now == Show.OWN && share > 0.5 -> Show.OWN
            else -> {
                if (now == Show.OWN) lastFull = time
                if (time - lastFull < PATIENCE_MS) { checkAt = lastFull + PATIENCE_MS; Show.ONLINE } else { gaveUp = true; Show.OWN }
            }
        }
        return now
    }

    companion object {
        const val PATIENCE_MS = 4000L
        private const val WHOLE = 0.999
        /** How much of [view] has a map, measured at a grid of places on the screen, from edge to edge. */
        fun share(view: Area, covers: (Double, Double) -> Boolean): Double {
            var hit = 0; val rows = 32; val cols = 20
            for (i in 0..rows) for (j in 0..cols) if (covers(view.south + (view.north - view.south) * i / rows, view.west + (view.east - view.west) * j / cols)) hit++
            return hit.toDouble() / ((rows + 1) * (cols + 1))
        }
    }
}
