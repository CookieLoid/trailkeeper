package app.trailkeeper

import android.app.Application
import app.trailkeeper.data.Backup
import app.trailkeeper.data.Maps
import app.trailkeeper.data.Exporter
import app.trailkeeper.data.Prefs
import app.trailkeeper.data.Relief
import app.trailkeeper.data.Search
import app.trailkeeper.data.Slopes
import app.trailkeeper.data.OnlineMap
import app.trailkeeper.data.Outdoors
import app.trailkeeper.data.Planner
import app.trailkeeper.data.Store
import app.trailkeeper.data.Weather
import app.trailkeeper.data.WhatIs
import app.trailkeeper.track.LocationEngine
import app.trailkeeper.track.Session
import org.mapsforge.map.android.graphics.AndroidGraphicFactory
import java.io.File
import kotlin.concurrent.thread

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        AndroidGraphicFactory.createInstance(this)
        // The map library keeps drawn symbols under a name that stays the same when a picture changes, so each version starts with its own folder.
        val drawn = File(cacheDir, "symbols-${BuildConfig.VERSION_CODE}")
        if (!drawn.exists()) { drawn.mkdirs(); thread { cacheDir.listFiles { f -> f != drawn && (f.name == "mapsforge" || f.name.startsWith("symbols-")) }?.forEach { it.deleteRecursively() } } }
        AndroidGraphicFactory.INSTANCE.setSvgCacheDir(drawn)
        Prefs.init(this); Store.init(this); Relief.init(this); Slopes.init(this); Maps.init(this); Outdoors.init(this); WhatIs.init(this); Exporter.init(this); LocationEngine.init(this); Session.init(this); OnlineMap.init(this); Weather.init(this); Planner.init(this); Search.init(this); Backup.init(this)
    }
}
