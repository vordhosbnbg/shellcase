package com.vordhosbn.shellcase.ui

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.TextView
import com.vordhosbn.shellcase.R
import com.vordhosbn.shellcase.sensorHost
import com.vordhosbn.shellcase.sensors.SensorEntry
import com.vordhosbn.shellcase.sensors.SensorGroup
import com.vordhosbn.shellcase.sensors.SensorOptions
import com.vordhosbn.shellcase.sensors.SensorService
import com.vordhosbn.shellcase.sensors.SensorSession
import java.util.Locale

internal class SensorSheet(activity: Activity) : Sheets(activity) {
    private companion object {
        const val STEPS = 450
        const val NOTIFICATIONS = 451
    }

    private val host get() = activity.sensorHost
    private var rows: LinearLayout? = null
    private var last: State? = null
    private var confirming = false
    private var inventory = false
    private var selected: SensorEntry? = null
    private var options = SensorOptions()
    private var requesting: Int? = null
    private var denied = false
    private var preview: SensorSession.Subscription? = null
    private var reading: TextView? = null

    private data class State(val session: SensorSession?, val starting: Boolean, val error: String?)

    fun refresh(force: Boolean): String {
        if (host.entries.isEmpty() || host.socket == null) return "Sensors unavailable"
        val state = State(host.session, host.starting, host.error)
        rows?.let { container ->
            if (force || state != last) {
                closePreview()
                render(container, state)
                last = state
            }
            updatePreview()
        }
        return when {
            state.starting -> "Starting…"
            state.session == null -> "Sharing off"
            state.session.background -> "Sharing in background"
            else -> "Sharing while open"
        }
    }

    fun show() {
        inventory = false
        denied = false
        options = SensorOptions()
        sheet("Sensors", R.drawable.ic_pulse, secure = true, onDismiss = {
            pause()
            rows = null
            requesting = null
        }) {
            if (host.entries.isEmpty() || host.socket == null) note("Sensors are unavailable on this device.")
            else {
                rows = add(column())
                refresh(true)
            }
        }
    }

    fun pause() {
        confirming = false
        selected = null
        closePreview()
        host.release(activity)
    }

    private fun closePreview() {
        preview?.close()
        preview = null
        reading?.text = ""
        reading = null
    }

    private fun updatePreview() {
        val samples = preview?.buffer?.samples ?: return
        var latest = samples.poll() ?: return
        while (true) latest = samples.poll() ?: break
        val values = latest.values.joinToString("   ") { String.format(Locale.ROOT, "%.3f", it) }
        val rate = latest.actualHz?.let { String.format(Locale.ROOT, " · %.1f Hz", it) }.orEmpty()
        val detail = "$values\n${latest.unit}$rate"
        reading?.text = detail
    }

    private fun request(permission: String, code: Int) {
        requesting = code
        activity.requestPermissions(arrayOf(permission), code)
    }

    fun permissionResult(code: Int) {
        if (requesting != code || rows == null) return
        requesting = null
        denied = if (code == STEPS) !host.activityGranted else !SensorService.canNotify(activity)
        if (code == STEPS && !denied) options = options.copy(steps = true)
        refresh(true)
    }

    private fun settings(notifications: Boolean) {
        try {
            activity.startActivity(if (notifications) Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName)
            else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}")))
        } catch (_: ActivityNotFoundException) {
            message("Open Shellcase permissions in Android settings.")
        }
    }

    private fun background() {
        if (Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) {
            request(Manifest.permission.POST_NOTIFICATIONS, NOTIFICATIONS)
        } else if (!SensorService.canNotify(activity)) {
            message("Enable sensor sharing notifications to use background mode.")
            settings(true)
        } else {
            confirming = true
            refresh(true)
        }
    }

    private fun LinearLayout.choices() {
        note("Sharing lets all Ubuntu commands and connected agents read motion and environmental sensors.")
        item(R.drawable.ic_pulse, "While open", "Stop when you leave this screen") {
            host.start(activity, options)
            options = SensorOptions()
            refresh(true)
        }
        item(R.drawable.ic_pulse, "Background", "Keep sharing until stopped", R.drawable.ic_arrow) { background() }
        section("OPTIONAL FOR THIS SESSION")
        if (host.entries.values.any { it.group == SensorGroup.STEPS }) {
            item(R.drawable.ic_phone, "Steps", "Count and detect steps",
                if (options.steps) R.drawable.ic_check else R.drawable.ic_plus,
                description = "Steps, ${if (options.steps) "on" else "off"}") {
                if (!options.steps && !host.activityGranted) request(Manifest.permission.ACTIVITY_RECOGNITION, STEPS)
                else {
                    options = options.copy(steps = !options.steps)
                    refresh(true)
                }
            }
        }
        if (host.entries.values.any { it.group == SensorGroup.VENDOR }) {
            item(R.drawable.ic_layers, "Vendor sensors", "Experimental · may expose sensitive data",
                if (options.vendor) R.drawable.ic_check else R.drawable.ic_plus,
                description = "Vendor sensors, ${if (options.vendor) "on" else "off"}") {
                options = options.copy(vendor = !options.vendor)
                refresh(true)
            }
        }
        if (denied) item(R.drawable.ic_external, "App permissions", "Check physical activity and notifications") {
            settings(false)
        }
    }

    private fun LinearLayout.details(entry: SensorEntry, session: SensorSession?) {
        item(R.drawable.ic_layers, "All sensors", end = R.drawable.ic_arrow) {
            selected = null
            refresh(true)
        }
        section(entry.id.uppercase())
        note("${entry.sensor.name} · ${entry.sensor.vendor}")
        val rate = entry.maxHz?.let { String.format(Locale.ROOT, " · up to %.1f Hz", it) }.orEmpty()
        note("${entry.mode} · ${entry.unit}$rate")
        when {
            entry.group == SensorGroup.UNSUPPORTED -> note("This sensor is listed for discovery only.")
            session == null -> note("Start sharing to preview live readings.")
            !session.options.permits(entry.group) -> note("This group is off for the current session.")
            else -> {
                try {
                    preview = session.subscribe(listOf(entry), 10)
                    reading = add(label("Waiting for an event…", 16), 16)
                } catch (_: RuntimeException) {
                    note("Android did not allow this sensor.")
                }
            }
        }
        val command = "shellcase-sensors read ${entry.id}"
        item(R.drawable.ic_terminal, "Copy read command", command, R.drawable.ic_copy) {
            copy("Sensor command", command)
        }
    }

    private fun render(container: LinearLayout, state: State) = with(container) {
        removeAllViews()
        val session = state.session
        if (session != null || state.starting) {
            val mode = if (session?.background == true || state.starting) "Background" else "While open"
            val extras = listOfNotNull("Steps".takeIf { session?.options?.steps == true },
                "Vendor".takeIf { session?.options?.vendor == true })
            item(R.drawable.ic_stop, "Stop sensors", (listOf(mode) + extras).joinToString(" · ")) {
                host.stop()
                selected = null
                inventory = false
                refresh(true)
            }
            if (state.starting) return@with
        } else if (confirming) {
            note("Ubuntu commands and agents can read sensors after you leave Shellcase or lock the phone. High rates use more battery. Stop here or from the notification.")
            if (options.steps) note("Includes step counts and step events.")
            if (options.vendor) note("Includes experimental vendor sensors.")
            button("Start background sharing", R.drawable.ic_pulse) {
                confirming = false
                host.startBackground(options)
                options = SensorOptions()
                refresh(true)
            }
            button("Cancel", R.drawable.ic_close, primary = false) {
                confirming = false
                refresh(true)
            }
            return@with
        } else if (!inventory) {
            state.error?.let { note(it) }
            choices()
        }
        val entry = selected
        when {
            entry != null -> details(entry, session)
            inventory -> {
                item(R.drawable.ic_close, "Close inventory") {
                    inventory = false
                    refresh(true)
                }
                for ((group, entries) in host.entries.values.groupBy { it.group }.toSortedMap()) {
                    section(group.name)
                    for (sensor in entries.sortedBy { it.id }) {
                        item(R.drawable.ic_pulse, sensor.id, sensor.sensor.name, R.drawable.ic_arrow) {
                            selected = sensor
                            refresh(true)
                        }
                    }
                }
            }
            else -> item(R.drawable.ic_layers, "Sensor inventory", "${host.entries.size} sensors", R.drawable.ic_arrow) {
                inventory = true
                refresh(true)
            }
        }
    }
}
