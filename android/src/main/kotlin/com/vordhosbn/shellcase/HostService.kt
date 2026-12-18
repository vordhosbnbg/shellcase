package com.vordhosbn.shellcase

import android.app.*
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.os.Handler
import android.os.Looper
import com.vordhosbn.shellcase.runtime.CortexRuntime
import com.vordhosbn.shellcase.runtime.NetworkDns
import com.vordhosbn.shellcase.server.T3Server
import kotlin.concurrent.thread

class HostService : Service() {
    companion object {
        private const val CHANNEL = "runtime"
        private val main = Handler(Looper.getMainLooper())
        val sessions = HostSessions()

        fun launch(context: Context, job: Job, input: String = "") {
            context.startForegroundService(Intent(context, HostService::class.java)
                .setAction(job.name).putExtra("input", input))
        }
    }

    private val runtime by lazy { CortexRuntime(this) }
    private val runner by lazy { HostRunner(runtime) }
    private lateinit var dns: NetworkDns

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Local environment", NotificationManager.IMPORTANCE_LOW))
        dns = NetworkDns(getSystemService(ConnectivityManager::class.java), runtime::refreshDns)
    }

    private fun notifyState() {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), flags)
        val stop = PendingIntent.getService(this, 1, Intent(this, HostService::class.java).setAction("STOP"), flags)
        val detail = if (sessions.busy) sessions.task!!.job.title else "T3 · ${sessions.server?.status}"
        val builder = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_status)
            .setContentTitle("Shellcase").setContentText(detail).setContentIntent(open)
            .setOngoing(true).setOnlyAlertOnce(true)
        if (!sessions.busy || sessions.task?.canStop == true) {
            builder.addAction(Notification.Action.Builder(null, "Stop all", stop).build())
        }
        startForeground(1, builder.build())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == "STOP") {
            sessions.stopAll()
            settle()
            return START_NOT_STICKY
        }
        val job = Job.entries.find { it.name == action }
        val session = job?.let(sessions::start)
        if (session == null) {
            settle()
            return START_NOT_STICKY
        }
        val input = intent?.getStringExtra("input").orEmpty()
        notifyState()
        thread(name = "Shellcase-${job.name}") {
            val result = try {
                runner.run(session, input) { onProcessStarted(session) }
            } catch (e: Exception) {
                "Failed · ${e.message ?: e.javaClass.simpleName}"
            }
            main.post {
                session.finish(result)
                // A code can be needed after the command exits. Expire the result after five minutes.
                main.postDelayed({ sessions.clear(session) }, 300_000)
                settle()
            }
        }
        return START_NOT_STICKY
    }

    private fun onProcessStarted(session: Session) {
        if (!session.canStop) {
            main.post { if (sessions.task === session && !session.done) notifyState() }
        }
        if (session.job == Job.SERVE) thread(name = "T3 health") {
            T3Server.monitor({ session.active }) { health ->
                main.post {
                    if (sessions.server === session && session.active) {
                        session.updateHealth(health)
                        notifyState()
                    }
                }
            }
        }
    }

    private fun settle() {
        if (sessions.busy || sessions.running) notifyState()
        else {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onDestroy() {
        dns.close()
        sessions.stopAll()
        super.onDestroy()
    }
}
