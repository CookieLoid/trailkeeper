package app.trailkeeper.track

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import app.trailkeeper.MainActivity
import app.trailkeeper.R
import app.trailkeeper.core.Format
import app.trailkeeper.core.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Keeps GPS, recording and route alerts going with the screen off. */
class TrekService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val nm by lazy { getSystemService(NotificationManager::class.java) }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        nm.createNotificationChannel(NotificationChannel("trek", tr("Trek in progress"), NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel("alert", tr("Route alerts"), NotificationManager.IMPORTANCE_HIGH).apply {
            enableVibration(true); vibrationPattern = longArrayOf(0, 500, 200, 500, 200, 500); setBypassDnd(true)
        })
        try {
            ServiceCompat.startForeground(this, 1, ongoing(Session.state.value), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } catch (e: Exception) {
            // Android can refuse this after restarting the app by itself. Say so instead of failing silently.
            nm.notify(3, base("alert").setContentTitle(tr("Trek paused")).setContentText(tr("Tap to carry on recording.")).setAutoCancel(true).build())
            stopSelf(); return
        }
        nm.cancel(3); nm.cancel(4)
        Session.paused = { nm.notify(4, base("trek").setContentTitle(tr("Route alerts paused")).setContentText(tr("No movement along your route. Tap to turn them back on.")).setAutoCancel(true).build()) }
        Session.serviceRunning(true)
        Session.alert = { off, where ->
            nm.notify(2, base("alert").setCategory(Notification.CATEGORY_ALARM).setAutoCancel(true).setTimeoutAfter(if (off) 0 else 20_000)
                .setContentTitle(if (off) tr("You have left the route") else tr("Back on the route"))
                .setContentText(if (off) tr("The route is {0}. Tap to see the map.", where) else tr("Carry on.")).build())
        }
        // Updating the notification costs power, so only do it every 100 metres.
        scope.launch {
            Session.state.map { Triple(it.recording, it.route?.name, (it.distanceM / 100).toInt() to it.progress?.let { p -> (p.remainingM / 100).toInt() }) }
                .distinctUntilChanged().drop(1).collect { nm.notify(1, ongoing(Session.state.value)) }
        }
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int) = START_STICKY

    override fun onDestroy() {
        Session.serviceRunning(false); Session.alert = null; Session.paused = null; nm.cancel(2); scope.cancel(); super.onDestroy()
    }

    private fun base(channel: String) = NotificationCompat.Builder(this, channel).setSmallIcon(R.drawable.ic_stat).setContentIntent(
        PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))

    private fun ongoing(s: SessionState): Notification = base("trek").setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
        .setContentTitle(if (s.recording) tr("Recording · {0}", Format.distance(s.distanceM)) else tr("Following your route"))
        .setContentText(s.progress?.takeIf { s.reached }?.let { tr("{0} to go", Format.distance(it.remainingM)) } ?: s.route?.name).build()
}
