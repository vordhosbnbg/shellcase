package dev.shellcase.host

import android.app.*
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import org.cortex.terminal.pty.PtyProcess
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URL
import kotlin.concurrent.thread

/** One process-local session. Never persist PTY output, pairing links or login codes. */
class Session(val job: Job) {
    @Volatile var status = "Starting…"
    @Volatile var output = ""
    @Volatile var done = false
    @Volatile var cancelled = false
    @Volatile var process: PtyProcess? = null
    @Volatile var online = false

    // Avoid interrupting dpkg in the middle of a package transaction.
    val canStop get() = job != Job.SETUP && !(job == Job.CODEX && process != null)

    fun stop() {
        cancelled = true
        status = "Stopping…"
        process?.destroy()
    }

    fun append(text: String) {
        output = (output + text).takeLast(12000)
    }

    fun send(text: String) {
        val pty = process ?: return
        thread {
            runCatching { pty.outputStream.write((text + "\n").toByteArray()) }
        }
    }
}

class HostService : Service() {
    companion object {
        private const val CHANNEL = "runtime"
        private val main = Handler(Looper.getMainLooper())
        // Owned on the main thread. A cold process always starts stopped.
        var server: Session? = null
            private set
        var task: Session? = null
            private set
        val busy get() = task?.done == false
        val running get() = server?.done == false

        fun launch(context: Context, job: Job, input: String = "") {
            context.startForegroundService(Intent(context, HostService::class.java)
                .setAction(job.name).putExtra("input", input))
        }

        fun clear(session: Session) {
            session.output = ""
            if (task === session && session.done) task = null
        }
    }

    private val host by lazy { CortexHost(this) }
    private val dnsThread = HandlerThread("Shellcase DNS")
    private lateinit var dnsHandler: Handler
    private val refreshDns = Runnable { host.refreshDns() }
    private val networkChanges = object : ConnectivityManager.NetworkCallback() {
        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            // A new default network also gets this callback. Coalesce bursts
            // and keep both network lookups and disk I/O off the callback.
            dnsHandler.removeCallbacks(refreshDns)
            dnsHandler.postDelayed(refreshDns, 250)
        }
    }

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Local environment", NotificationManager.IMPORTANCE_LOW))
        dnsThread.start()
        dnsHandler = Handler(dnsThread.looper)
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(networkChanges)
    }

    private fun notifyState() {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), flags)
        val stop = PendingIntent.getService(this, 1, Intent(this, HostService::class.java).setAction("STOP"), flags)
        val detail = if (busy) task!!.job.title else "T3 · ${server?.status}"
        val builder = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_status)
            .setContentTitle("Shellcase").setContentText(detail).setContentIntent(open)
            .setOngoing(true).setOnlyAlertOnce(true)
        if (!busy || task?.canStop == true) {
            builder.addAction(Notification.Action.Builder(null, "Stop all", stop).build())
        }
        startForeground(1, builder.build())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP") {
            if (busy && task?.canStop == true) task?.stop()
            if (running) server?.stop()
            settle()
            return START_NOT_STICKY
        }
        val job = Job.valueOf(intent!!.action!!)
        val input = intent.getStringExtra("input").orEmpty()
        if (busy || (running && job in listOf(Job.SERVE, Job.SETUP, Job.T3, Job.CODEX, Job.LINK, Job.LOGOUT))) {
            return START_NOT_STICKY
        }
        val session = Session(job)
        if (job == Job.SERVE) server = session else task = session
        notifyState()
        thread(name = "Shellcase-${job.name}") {
            val result = try {
                run(session, input)
            } catch (e: Exception) {
                "Failed · ${e.message ?: e.javaClass.simpleName}"
            } finally {
                session.process = null
            }
            main.post {
                session.status = if (session.cancelled) "Stopped" else result
                session.online = false
                session.done = true
                // A code can be needed after the command exits. Expire the view too.
                main.postDelayed({ clear(session) }, 300_000)
                settle()
            }
        }
        return START_NOT_STICKY
    }

    private fun settle() {
        if (busy || running) notifyState()
        else {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun run(session: Session, input: String): String {
        val job = session.job
        host.prepare(job == Job.SETUP) { session.status = it }
        if (job == Job.SETUP) return "Ubuntu is ready"
        if (job == Job.SERVE) {
            ServerSocket().use { it.bind(InetSocketAddress("127.0.0.1", PORT)) }
        }
        fun execute(argument: String): Int {
            if (session.cancelled) return -1
            if (job == Job.SERVE) session.status = "Starting"
            else if (job != Job.T3 && job != Job.CODEX) session.status = "Running"
            val pty = host.open(job, argument)
            session.process = pty
            if (job == Job.CODEX) main.post { if (task === session && !session.done) notifyState() }
            if (session.cancelled) pty.destroy()
            if (job == Job.SERVE) thread(name = "T3 health") { monitor(session) }
            return pty.drain { text ->
                // T3's startup banner can include a private pairing link.
                if (job != Job.SERVE) session.append(text)
            }
        }
        val code = if (job == Job.T3 || job == Job.CODEX) host.install(session, ::execute) else execute(input)
        return when {
            code == -6 || code == 134 -> "Process aborted (SIGABRT)"
            code == -11 || code == 139 -> "Process crashed (SIGSEGV)"
            code < 0 -> "Stopped by signal ${-code}"
            code != 0 -> "Exited with code $code"
            job == Job.SERVE -> "Stopped"
            job == Job.LINK -> "Linked · Start T3 to connect"
            else -> "Completed"
        }
    }

    private fun monitor(session: Session) {
        var attempts = 0
        while (session.process != null && !session.cancelled) {
            val connection = URL("$ADDRESS/.well-known/t3/environment").openConnection() as HttpURLConnection
            var initializing = false
            val healthy = try {
                connection.connectTimeout = 1500
                connection.readTimeout = 1500
                connection.instanceFollowRedirects = false
                initializing = connection.responseCode == 503
                connection.responseCode == 200 && connection.inputStream.bufferedReader().use {
                    JSONObject(it.readText()).optString("environmentId").isNotBlank()
                }
            } catch (_: Exception) {
                false
            } finally {
                connection.disconnect()
            }
            attempts++
            val status = when {
                healthy -> "Online"
                initializing -> "Initializing"
                attempts < 10 -> "Starting"
                else -> "No response"
            }
            main.post {
                if (server === session && !session.done && !session.cancelled && status != session.status) {
                    session.status = status
                    session.online = healthy
                    notifyState()
                }
            }
            Thread.sleep(if (healthy) 5000 else 1500)
        }
    }

    override fun onDestroy() {
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(networkChanges)
        dnsHandler.removeCallbacks(refreshDns)
        dnsThread.quitSafely()
        if (running) server?.stop()
        if (busy) task?.stop()
        super.onDestroy()
    }
}
