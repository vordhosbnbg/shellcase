package com.vordhosbn.shellcase.navigation

import android.Manifest
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import com.vordhosbn.shellcase.MainActivity
import com.vordhosbn.shellcase.R
import com.vordhosbn.shellcase.runtime.bridgeRequest
import com.vordhosbn.shellcase.runtime.listenLocal
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

internal enum class Destination(val title: String) {
    HOST("Host"), CONNECT("Connect"), ACCESS("Access"), TOOLS("Tools"), UBUNTU("Ubuntu"), FILES("Shared files"),
    USB("USB devices"), BLUETOOTH("Bluetooth"), WIFI("Wi-Fi"), CELLULAR("Cellular"),
    NFC("NFC"), GPS("GPS"), SENSORS("Sensors"), CAMERA("Camera"), MICROPHONE("Microphone");

    val key get() = name.lowercase()
    val page get() = when (this) {
        HOST, CONNECT, TOOLS, UBUNTU -> this
        else -> ACCESS
    }
    companion object {
        fun parse(key: String) = entries.singleOrNull { it.key == key }
    }
}

/** A launcher intent on its own must never select a tool. Match the current, one-use tap. */
internal class ScreenTicket {
    private var token: String? = null
    private var destination: Destination? = null
    var expires = 0L
        private set

    fun issue(screen: Destination, now: Long): String {
        destination = screen
        expires = now + TTL
        return UUID.randomUUID().toString().also { token = it }
    }

    fun take(value: String, now: Long): Destination? {
        if (token != value || now >= expires) return null
        token = null
        return destination
    }

    companion object { const val TTL = 120_000L }
}

internal class ScreenRequests(private val context: Context) {
    private companion object {
        const val CHANNEL = "screen-requests"
        const val ID = 7
        const val EXTRA = "shellcase.screen.ticket"
    }
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val ticket = ScreenTicket()
    private var nextRequest = 0L
    var foreground: MainActivity? = null

    val unlocked get() = power.isInteractive && !keyguard.isKeyguardLocked && !keyguard.isDeviceLocked

    val socket by lazy {
        try {
            listenLocal("screen") { client ->
                client.soTimeout = 5000
                val request = runCatching { client.inputStream.bridgeRequest().singleOrNull() }.getOrNull()
                val target = request?.let(Destination::parse)
                val response = when {
                    request == "list" -> "OK\n" + JSONArray(Destination.entries.map { it.key })
                    target == null -> "ERR Unknown screen. Use shellcase-open --list."
                    else -> dispatch(target)
                }
                client.outputStream.write("$response\n".toByteArray())
            }
        } catch (_: IOException) { null }
    }

    private fun dispatch(target: Destination): String {
        val task = FutureTask { open(target) }
        main.post(task)
        return try {
            task.get(5, TimeUnit.SECONDS)
        } catch (_: TimeoutException) {
            task.cancel(false)
            "ERR Shellcase is busy."
        } catch (_: Exception) {
            "ERR Unable to open this screen."
        }
    }

    // Main thread only. Do not steal focus from a dialog, another app or the lock screen.
    private fun open(target: Destination): String {
        val now = SystemClock.elapsedRealtime()
        if (now < nextRequest) return "ERR Wait a few seconds before requesting another screen."
        val activity = foreground
        val result = JSONObject().put("screen", target.key)
        if (activity != null && activity.hasWindowFocus() && unlocked && !activity.isFinishing) {
            activity.openScreen(target)
            nextRequest = now + 3000
            return "OK\n" + result.put("result", "opened")
        }

        notifications.createNotificationChannel(NotificationChannel(CHANNEL, "Agent screen requests",
            NotificationManager.IMPORTANCE_DEFAULT))
        if ((Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) || !notifications.areNotificationsEnabled() ||
            notifications.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE)
            return "ERR Enable screen request notifications or bring Shellcase to the foreground."

        val tap = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .setAction("com.vordhosbn.shellcase.OPEN_SCREEN")
            .putExtra(EXTRA, ticket.issue(target, now))
        val pending = PendingIntent.getActivity(context, ID, tap, PendingIntent.FLAG_IMMUTABLE or
            PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_ONE_SHOT)
        val public = Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_status)
            .setContentTitle("Shellcase screen request").setContentText("Unlock to review.").build()
        notifications.notify(ID, Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_status)
            .setContentTitle("Open " + target.title + " in Shellcase?")
            .setContentText("An Ubuntu process requested this screen. Tap to open.")
            .setContentIntent(pending).setAutoCancel(true).setTimeoutAfter(ScreenTicket.TTL)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(public).build())
        nextRequest = now + 10_000
        return "OK\n" + result.put("result", "notified").put("expires_in_seconds", ScreenTicket.TTL / 1000)
    }

    fun take(intent: Intent?): Destination? {
        val token = intent?.getStringExtra(EXTRA) ?: return null
        if (!unlocked) return null
        intent.removeExtra(EXTRA)
        return ticket.take(token, SystemClock.elapsedRealtime())
    }
}
