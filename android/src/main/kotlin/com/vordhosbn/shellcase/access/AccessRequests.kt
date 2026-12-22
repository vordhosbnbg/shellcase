package com.vordhosbn.shellcase.access

import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.media.AudioDeviceInfo
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.Toast
import com.vordhosbn.shellcase.MainActivity
import com.vordhosbn.shellcase.R
import com.vordhosbn.shellcase.ShellcaseApp
import com.vordhosbn.shellcase.camera.CameraService
import com.vordhosbn.shellcase.camera.PhotoFormat
import com.vordhosbn.shellcase.camera.PhotoSettings
import com.vordhosbn.shellcase.gps.GpsService
import com.vordhosbn.shellcase.microphone.MicAccess
import com.vordhosbn.shellcase.microphone.MicOptions
import com.vordhosbn.shellcase.microphone.MicService
import com.vordhosbn.shellcase.navigation.Destination
import com.vordhosbn.shellcase.navigation.ScreenTicket
import com.vordhosbn.shellcase.sensors.SensorOptions
import com.vordhosbn.shellcase.sensors.SensorService
import org.json.JSONObject

/** All decisions run on the main thread. A notification can only open a review. */
internal class AccessRequests(private val app: ShellcaseApp, private val registry: AccessRegistry) {
    private companion object {
        const val CHANNEL = "access-requests"
        const val ID = 8
        const val EXTRA = "shellcase.access.ticket"
    }

    private val notifications = app.getSystemService(NotificationManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var ticket: ScreenTicket? = null
    private var nextRequest = 0L
    private var dialog: AlertDialog? = null

    fun request(fields: List<String>): String {
        val target = requestTarget(fields) ?: return "ERR Use status or request FEATURE."
        val feature = registry.snapshot().entries.first { it.screen == target }
        if (!feature.details.available) return "ERR Feature unavailable."
        if (feature.mode != AccessMode.OFF) return "ERR Already enabled or starting. Check shellcase-access status."
        val now = SystemClock.elapsedRealtime()
        if (now < nextRequest || (ticket?.expires ?: 0) > now)
            return "ERR An access request is pending or too recent."
        notifications.createNotificationChannel(NotificationChannel(CHANNEL, "Agent access requests",
            NotificationManager.IMPORTANCE_DEFAULT))
        if (!notifications.areNotificationsEnabled() ||
            notifications.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE)
            return "ERR Enable access request notifications in Shellcase."
        val request = ScreenTicket()
        val tap = Intent(app, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .setAction("com.vordhosbn.shellcase.REVIEW_ACCESS")
            .putExtra(EXTRA, request.issue(target, now))
        val pending = PendingIntent.getActivity(app, ID, tap, PendingIntent.FLAG_IMMUTABLE or
            PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_ONE_SHOT)
        val public = Notification.Builder(app, CHANNEL).setSmallIcon(R.drawable.ic_status)
            .setContentTitle("Shellcase access request").setContentText("Unlock to review.").build()
        notifications.notify(ID, Notification.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_status)
            .setContentTitle("Review ${target.title} access")
            .setContentText("An Ubuntu process requested access. Tap to review on this phone.")
            .setContentIntent(pending).setAutoCancel(true).setTimeoutAfter(ScreenTicket.TTL)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(public).build())
        nextRequest = now + 10_000
        ticket = request
        main.postDelayed({ if (ticket === request) cancel() }, ScreenTicket.TTL)
        return "OK\n" + JSONObject().put("feature", target.key).put("result", "notified")
            .put("expires_in_seconds", ScreenTicket.TTL / 1000)
    }

    fun cancel() {
        if (ticket == null) return
        ticket = null
        dialog?.dismiss()
        notifications.cancel(ID)
    }

    fun pause() { dialog?.dismiss() }

    private class Offer(val scope: String, val usage: Usage, val start: (Boolean) -> Unit)

    // Requesters cannot choose the input, camera, scope, duration or Android permissions.
    private fun offer(target: Destination): Offer? = with(app) {
        when (target) {
            Destination.MICROPHONE -> {
                if (!mic.granted || !MicService.canNotify(app)) return null
                val input = mic.inputs().firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC } ?: return null
                Offer("Read sound levels from the built-in mic", mic.usage) { audio ->
                    mic.startBackground(MicOptions(input.id, access = if (audio) MicAccess.AUDIO else MicAccess.LEVELS))
                }
            }
            Destination.CAMERA -> {
                if (!camera.granted || !CameraService.canNotify(app)) return null
                val lens = camera.lenses().find { it.key == "rear" } ?: return null
                val size = lens.limits.sizes[PhotoFormat.JPEG]?.firstOrNull() ?: return null
                Offer("Capture still photos with the rear camera, including RAW if supported", camera.usage) {
                    camera.startBackground(PhotoSettings(lens.key, PhotoFormat.JPEG, size))
                }
            }
            Destination.SENSORS -> if (!SensorService.canNotify(app)) null else
                Offer("Read standard sensors, excluding steps and vendor sensors", sensors.usage) {
                    sensors.startBackground(SensorOptions())
                }
            Destination.GPS -> if (!gps.precise || !gps.enabled || !GpsService.canNotify(app)) null else
                Offer("Read precise location and GNSS data", gps.usage) { gps.startBackground() }
            Destination.CELLULAR -> Offer("Read carrier, roaming, network type and signal", cellular.access.usage) {
                cellular.enable()
            }
            Destination.WIFI -> Offer("Read link status, IP addresses, gateways and DNS", wifi.access.usage) {
                wifi.access.enable()
            }
            else -> null
        }
    }

    fun review(activity: MainActivity, intent: Intent) {
        val token = intent.getStringExtra(EXTRA) ?: return
        if (!app.screens.unlocked) return
        intent.removeExtra(EXTRA)
        val request = ticket ?: return
        val target = request.take(token, SystemClock.elapsedRealtime()) ?: return
        activity.openScreen(Destination.ACCESS)
        val offer = runCatching { offer(target) }.getOrNull()
        val audio = CheckBox(activity).apply { setText(R.string.access_audio) }
        fun decide(once: Boolean) {
            if (ticket !== request || SystemClock.elapsedRealtime() >= request.expires ||
                !app.screens.unlocked || app.screens.foreground !== activity ||
                registry.mode(target) != AccessMode.OFF) {
                Toast.makeText(activity, "Request expired or access changed.", Toast.LENGTH_SHORT).show()
                return
            }
            if (offer == null) activity.openScreen(target)
            else if (!grant(target, offer, once, audio.isChecked))
                Toast.makeText(activity, "Could not enable access. Check ${target.title}.", Toast.LENGTH_LONG).show()
        }
        val builder = AlertDialog.Builder(activity).setTitle("Allow ${target.title} access?")
            .setNegativeButton("Decline", null)
        if (offer == null) {
            builder.setMessage("An Ubuntu process requested access. Review permissions and sharing on this phone.")
                .setPositiveButton("Review settings") { _, _ -> decide(false) }
        } else {
            builder.setMessage(offer.scope + ".\n\nAny Ubuntu command or connected agent can use this access, " +
                "even while locked. Allow once covers the first data command, including a stream. " +
                "Both choices expire after 15 minutes. Stop anytime in Access.")
                .setPositiveButton("Allow once") { _, _ -> decide(true) }
                .setNeutralButton("15 minutes") { _, _ -> decide(false) }
            if (target == Destination.MICROPHONE) builder.setView(audio)
        }
        dialog = builder.create().apply {
            window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            setOnDismissListener {
                if (ticket === request) ticket = null
                if (dialog === this) dialog = null
            }
            show()
            window?.decorView?.filterTouchesWhenObscured = true
        }
    }

    private fun grant(target: Destination, offer: Offer, once: Boolean, audio: Boolean): Boolean {
        val usage = offer.usage
        lateinit var window: Usage.Window
        fun end() {
            if (usage.window === window) registry.stop(target)
        }
        window = usage.limit(once) { main.post { end() } }
        offer.start(audio)
        if (registry.mode(target) == AccessMode.OFF) {
            usage.reset()
            return false
        }
        // Handler time pauses in deep sleep. Check elapsed time again on wake and on every data request.
        main.post(object : Runnable {
            override fun run() {
                if (usage.window !== window) return
                val left = window.expires - SystemClock.elapsedRealtime()
                if (left <= 0) end() else main.postDelayed(this, minOf(2000L, left))
            }
        })
        return true
    }
}

internal fun requestTarget(fields: List<String>): Destination? {
    if (fields.size != 2 || fields.first() != "request") return null
    return Destination.parse(fields.last())?.takeIf { it.page == Destination.ACCESS && it != Destination.ACCESS }
}
