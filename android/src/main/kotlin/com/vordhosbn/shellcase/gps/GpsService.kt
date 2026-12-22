package com.vordhosbn.shellcase.gps

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import com.vordhosbn.shellcase.MainActivity
import com.vordhosbn.shellcase.R
import com.vordhosbn.shellcase.gpsHost

class GpsService : Service() {
    companion object {
        private const val CHANNEL = "gps"
        private const val STOP = "STOP_GPS"

        fun canNotify(context: Context): Boolean {
            val notifications = context.getSystemService(NotificationManager::class.java)
            return notifications.areNotificationsEnabled() &&
                notifications.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
        }
    }

    override fun onBind(intent: Intent?) = null

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "GPS sharing", NotificationManager.IMPORTANCE_LOW))
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), flags)
        val stop = PendingIntent.getService(this, 0, Intent(this, GpsService::class.java).setAction(STOP), flags)
        return Notification.Builder(this, CHANNEL).apply {
            setSmallIcon(R.drawable.ic_gps)
            setContentTitle("Shellcase · GPS sharing")
            setContentText("Ubuntu commands and agents can read precise location.")
            setContentIntent(open)
            setOngoing(true)
            setOnlyAlertOnce(true)
            setDeleteIntent(stop)
            addAction(Notification.Action.Builder(null, "Stop GPS", stop).build())
            if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }.build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val host = gpsHost
        if (intent?.action == STOP) {
            host.release(this)
        } else if (intent?.getIntExtra("request", -1) == host.pendingStart && intent != null) {
            try {
                check(canNotify(this))
                startForeground(3, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
                host.start(this, GpsMode.BACKGROUND)
            } catch (_: RuntimeException) {
                host.stop("Could not start GPS. Check precise location and notification permissions.")
            }
        }
        if (host.receiver?.session?.mode != GpsMode.BACKGROUND) stopSelf(startId)
        return START_NOT_STICKY
    }

    internal fun finishSharing() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        gpsHost.release(this)
        super.onDestroy()
    }
}
