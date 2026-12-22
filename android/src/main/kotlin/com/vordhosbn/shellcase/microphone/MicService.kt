package com.vordhosbn.shellcase.microphone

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
import com.vordhosbn.shellcase.micHost

class MicService : Service() {
    companion object {
        private const val CHANNEL = "microphone"
        private const val STOP = "STOP_MIC"

        fun canNotify(context: Context): Boolean {
            val notifications = context.getSystemService(NotificationManager::class.java)
            return notifications.areNotificationsEnabled() &&
                notifications.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val checkAccess = object : Runnable {
        override fun run() {
            val active = micHost.session
            if (!canNotify(this@MicService) || !micHost.granted) micHost.release(this@MicService)
            else if (active != null && !active.feed.active(android.os.SystemClock.elapsedRealtime()))
                micHost.stop("Microphone timer ended.")
            else main.postDelayed(this, 2000)
        }
    }

    override fun onBind(intent: Intent?) = null

    private fun notification(options: MicOptions): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Microphone sharing", NotificationManager.IMPORTANCE_LOW))
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MicActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), flags)
        val stop = PendingIntent.getService(this, 0, Intent(this, MicService::class.java).setAction(STOP), flags)
        return Notification.Builder(this, CHANNEL).apply {
            setSmallIcon(R.drawable.ic_mic)
            setContentTitle("Shellcase · Microphone sharing")
            setContentText("${options.access.title} · ${options.timeout} · On demand")
            setContentIntent(open)
            setOngoing(true)
            setOnlyAlertOnce(true)
            setDeleteIntent(stop)
            addAction(Notification.Action.Builder(null, "Stop microphone", stop).build())
            if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }.build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val host = micHost
        val options = host.pendingOptions(intent?.getIntExtra("request", -1) ?: -1)
        if (intent?.action == STOP) host.release(this)
        else if (options != null) {
            try {
                check(canNotify(this))
                startForeground(6, notification(options))
                host.start(this, options, MicMode.BACKGROUND)
                main.postDelayed(checkAccess, 2000)
            } catch (_: RuntimeException) {
                host.stop("Could not start microphone sharing. Check notification permissions.")
            }
        }
        if (host.session?.mode != MicMode.BACKGROUND) stopSelf(startId)
        return START_NOT_STICKY
    }

    internal fun finishSharing() {
        main.removeCallbacks(checkAccess)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        main.removeCallbacks(checkAccess)
        micHost.release(this)
        super.onDestroy()
    }
}
