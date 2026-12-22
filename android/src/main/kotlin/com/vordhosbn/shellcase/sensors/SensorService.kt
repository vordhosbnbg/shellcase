package com.vordhosbn.shellcase.sensors

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.vordhosbn.shellcase.MainActivity
import com.vordhosbn.shellcase.R
import com.vordhosbn.shellcase.sensorHost

class SensorService : Service() {
    companion object {
        private const val CHANNEL = "sensors"
        private const val STOP = "STOP_SENSORS"

        fun canNotify(context: Context): Boolean {
            val notifications = context.getSystemService(NotificationManager::class.java)
            return notifications.areNotificationsEnabled() &&
                notifications.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val checkAccess = object : Runnable {
        override fun run() {
            if (!canNotify(this@SensorService)) sensorHost.release(this@SensorService)
            else main.postDelayed(this, 2000)
        }
    }

    override fun onBind(intent: Intent?) = null

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Sensor sharing", NotificationManager.IMPORTANCE_LOW))
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), flags)
        val stop = PendingIntent.getService(this, 0, Intent(this, SensorService::class.java).setAction(STOP), flags)
        return Notification.Builder(this, CHANNEL).apply {
            setSmallIcon(R.drawable.ic_pulse)
            setContentTitle("Shellcase · Sensor sharing")
            setContentText("Ubuntu commands and agents can read live sensor data.")
            setContentIntent(open)
            setOngoing(true)
            setOnlyAlertOnce(true)
            setDeleteIntent(stop)
            addAction(Notification.Action.Builder(null, "Stop sensors", stop).build())
            if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }.build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val host = sensorHost
        val options = host.pendingOptions(intent?.getIntExtra("request", -1) ?: -1)
        if (intent?.action == STOP) host.release(this)
        else if (options != null) {
            try {
                check(canNotify(this))
                startForeground(4, notification())
                host.start(this, options)
                main.postDelayed(checkAccess, 2000)
            } catch (_: RuntimeException) {
                host.stop("Could not start sensor sharing. Check notification permissions.")
            }
        }
        if (host.session?.background != true) stopSelf(startId)
        return START_NOT_STICKY
    }

    internal fun finishSharing() {
        main.removeCallbacks(checkAccess)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        main.removeCallbacks(checkAccess)
        sensorHost.release(this)
        super.onDestroy()
    }
}
