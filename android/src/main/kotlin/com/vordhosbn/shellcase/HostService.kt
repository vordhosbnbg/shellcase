package com.vordhosbn.shellcase

import android.app.*
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.vordhosbn.shellcase.runtime.CortexRuntime
import com.vordhosbn.shellcase.runtime.NetworkDns
import com.vordhosbn.shellcase.server.ConnectStatus
import com.vordhosbn.shellcase.server.HealthMonitor
import com.vordhosbn.shellcase.server.SharingNetworks
import com.vordhosbn.shellcase.server.T3Server
import java.util.concurrent.Executors
import kotlin.concurrent.thread

class HostService : Service() {
    companion object {
        const val RESTART = "restart"
        private const val CHANNEL = "runtime"
        private val main = Handler(Looper.getMainLooper())
        private val worker = Executors.newSingleThreadExecutor { Thread(it, "T3 health") }
        internal val health = HealthMonitor(
            now = SystemClock::uptimeMillis,
            postAt = { task, time -> main.postAtTime(task, time) },
            remove = { main.removeCallbacks(it) }
        ) { complete ->
            worker.execute {
                val result = T3Server.probe()
                main.post { complete(result) }
            }
        }
        val sessions = HostSessions(health::stop)

        fun launch(context: Context, job: Job, input: String = "") {
            context.startForegroundService(Intent(context, HostService::class.java)
                .setAction(job.name).putExtra("input", input))
        }
    }

    private val runtime by lazy { CortexRuntime(this) }
    private val runner by lazy { HostRunner(runtime) }
    private lateinit var dns: NetworkDns
    private var networks: SharingNetworks? = null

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
        val active = sessions.sharing?.state?.active
        val detail = when {
            active != null -> "Sharing T3 · ${active.transport.label} · ${active.host}"
            sessions.busy -> sessions.task!!.job.title
            !sessions.running && sessions.check != null -> "Checking T3 Connect"
            else -> "T3 · ${sessions.server?.status}"
        }
        val builder = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_status)
            .setContentTitle("Shellcase").setContentText(detail).setContentIntent(open)
            .setOngoing(true).setOnlyAlertOnce(true)
        if (active != null) {
            val stopSharing = PendingIntent.getService(this, 2,
                Intent(this, HostService::class.java).setAction("STOP_SHARING"), flags)
            builder.addAction(Notification.Action.Builder(null, "Stop sharing", stopSharing).build())
        }
        if (sessions.canStopAll) {
            builder.addAction(Notification.Action.Builder(null, "Stop all", stop).build())
        }
        startForeground(1, builder.build())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == "STOP" || action == "STOP_SHARING") {
            if (action == "STOP_SHARING") sessions.sharing?.stop()
            else if (sessions.canStopAll) {
                gpsHost.stop()
                sensorHost.stop()
                cameraHost.stop()
                micHost.stop()
                sessions.stopAll()
            }
            settle()
            return START_NOT_STICKY
        }
        val job = Job.entries.find { it.name == action }
        val input = intent?.getStringExtra("input").orEmpty()
        if (job == Job.SERVE && input == RESTART) sessions.requestRestart()
        else if (job != null) startJob(job, input)
        settle()
        return START_NOT_STICKY
    }

    private fun startJob(job: Job, input: String = "") {
        val session = sessions.start(job, input) ?: return
        if (job == Job.STATUS) main.postDelayed({
            if (sessions.check === session) {
                sessions.cancelCheck()
                sessions.connect.checked(null, false, SystemClock.elapsedRealtime(), "Status check timed out.")
                health.connectionFailed()
                settle()
            }
        }, 45_000)
        thread(name = "Shellcase-${job.name}") {
            val result = try {
                runner.run(session, input) { onProcessStarted(session) }
            } catch (e: Exception) {
                "Failed · ${e.message ?: e.javaClass.simpleName}"
            }
            val status = if (job == Job.STATUS && !session.cancelled) runner.connectStatus(session) else null
            main.post { finishJob(session, result, status) }
        }
    }

    private fun finishJob(session: Session, result: String, status: ConnectStatus?) {
        session.finish(result)
        if (session.job.requiresOnline && !session.cancelled && session.exitCode != 0) {
            health.connectionFailed()
        }
        when (session.job) {
            Job.SERVE -> {
                stopWatching()
                if (sessions.serverExited(session)) startJob(Job.SERVE)
            }
            Job.STATUS -> {
                session.clearOutput()
                if (sessions.check === session) {
                    sessions.cancelCheck()
                    val diagnostic = when (val code = session.exitCode) {
                        null -> "Could not start the T3 status command."
                        0 -> "The T3 status command returned an unexpected response."
                        else -> "The T3 status command exited with code $code."
                    }
                    if (status == null || (status.linked && status.reachable == false)) health.connectionFailed()
                    sessions.connect.checked(status, sessions.server?.online == true, SystemClock.elapsedRealtime(), diagnostic)
                }
            }
            Job.LINK, Job.LOGOUT -> {
                if (session.job == Job.LINK) {
                    sessions.connect.linkFinished(session.output, session.exitCode == 0, session.cancelled, sessions.running)
                } else sessions.connect.logoutFinished(session.output, session.exitCode == 0)
                sessions.clear(session)
                if (!session.cancelled) startJob(Job.STATUS)
            }
            else -> {
                if (session.job == Job.PAIR && session.cancelled) sessions.clear(session)
                // A code can be needed after the command exits. Expire the result after five minutes.
                main.postDelayed({ sessions.clear(session) }, 300_000)
            }
        }
        settle()
    }

    private fun onProcessStarted(session: Session) {
        if (!session.canStop) {
            main.post { if (sessions.task === session && !session.done) notifyState() }
        }
        if (session.job == Job.SERVE) main.post {
            if (sessions.server !== session || !session.active) return@post
            health.start { state ->
                if (sessions.server !== session || !session.active) return@start
                session.updateHealth(state)
                sessions.connect.requestCheck()
                if (!session.online) stopWatching()
                else if (networks == null) {
                    networks = SharingNetworks(getSystemService(ConnectivityManager::class.java),
                        main, ::sharingChanged, health::connectionFailed)
                    sessions.sharing = networks?.sharing
                }
                notifyState()
            }
        }
    }

    private fun sharingChanged() {
        sessions.discardPairing()
        if (sessions.running && sessions.sharing != null) notifyState()
    }

    private fun stopWatching() {
        sessions.sharing = null
        networks?.close()
        networks = null
    }

    private fun settle() {
        if (sessions.busy || sessions.running || sessions.check != null) notifyState()
        else {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onDestroy() {
        stopWatching()
        dns.close()
        sessions.stopAll()
        super.onDestroy()
    }
}
