package app.trailkeeper

import android.app.Application
import app.trailkeeper.data.Maps
import app.trailkeeper.data.Prefs
import app.trailkeeper.data.Relief
import app.trailkeeper.data.Slopes
import app.trailkeeper.data.OnlineMap
import app.trailkeeper.data.Outdoors
import app.trailkeeper.data.Planner
import app.trailkeeper.data.Store
import app.trailkeeper.data.Weather
import app.trailkeeper.track.LocationEngine
import app.trailkeeper.track.Session
import org.mapsforge.map.android.graphics.AndroidGraphicFactory

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        AndroidGraphicFactory.createInstance(this)
        Prefs.init(this); Store.init(this); Relief.init(this); Slopes.init(this); Maps.init(this); Outdoors.init(this); LocationEngine.init(this); Session.init(this); OnlineMap.init(this); Weather.init(this); Planner.init(this)
    }
}
