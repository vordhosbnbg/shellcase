package com.vordhosbn.shellcase.camera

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
import com.vordhosbn.shellcase.R
import com.vordhosbn.shellcase.cameraHost

class CameraService : Service() {
    companion object {
        private const val CHANNEL = "camera"
        private const val STOP = "STOP_CAMERA"

        fun canNotify(context: Context): Boolean {
            val notifications = context.getSystemService(NotificationManager::class.java)
            return notifications.areNotificationsEnabled() &&
                notifications.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val checkAccess = object : Runnable {
        override fun run() {
            if (!canNotify(this@CameraService)) cameraHost.release(this@CameraService)
            else main.postDelayed(this, 2000)
        }
    }

    override fun onBind(intent: Intent?) = null

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Camera sharing", NotificationManager.IMPORTANCE_LOW))
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, CameraActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), flags)
        val stop = PendingIntent.getService(this, 0, Intent(this, CameraService::class.java).setAction(STOP), flags)
        return Notification.Builder(this, CHANNEL).apply {
            setSmallIcon(R.drawable.ic_camera)
            setContentTitle("Shellcase · Camera sharing")
            setContentText("Ubuntu commands and agents can capture photos with the shared camera.")
            setContentIntent(open)
            setOngoing(true)
            setOnlyAlertOnce(true)
            setDeleteIntent(stop)
            addAction(Notification.Action.Builder(null, "Stop camera", stop).build())
            if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }.build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val host = cameraHost
        val options = host.pendingOptions(intent?.getIntExtra("request", -1) ?: -1)
        if (intent?.action == STOP) host.release(this)
        else if (options != null) {
            try {
                check(canNotify(this))
                startForeground(5, notification())
                host.start(this, options, CameraMode.BACKGROUND)
                main.postDelayed(checkAccess, 2000)
            } catch (_: RuntimeException) {
                host.stop("Could not start camera sharing. Check notification permissions.")
            }
        }
        if (host.session?.mode != CameraMode.BACKGROUND) stopSelf(startId)
        return START_NOT_STICKY
    }

    internal fun finishSharing() {
        main.removeCallbacks(checkAccess)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        main.removeCallbacks(checkAccess)
        cameraHost.release(this)
        super.onDestroy()
    }
}
