package com.vordhosbn.shellcase.ui

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.TextView
import com.vordhosbn.shellcase.R
import com.vordhosbn.shellcase.gps.GpsHost
import com.vordhosbn.shellcase.gps.GpsMode
import com.vordhosbn.shellcase.gps.GpsService
import com.vordhosbn.shellcase.gps.GpsSession
import com.vordhosbn.shellcase.gpsHost

internal class GpsSheet(activity: Activity) : Sheets(activity) {
    private companion object {
        const val LOCATION = 440
        const val NOTIFICATIONS = 441
    }
    private val host get() = activity.gpsHost
    private var rows: LinearLayout? = null
    private var summary: TextView? = null
    private var last: State? = null
    private var confirming = false
    private var denied = false
    private data class State(
        val enabled: Boolean, val precise: Boolean, val session: GpsSession?, val starting: Boolean,
        val error: String?, val settings: GpsHost.SettingsRequest?
    )

    fun refresh(force: Boolean): String {
        if (!host.supported || host.socket == null) return "GPS unavailable"
        val session = host.receiver?.session
        val pending = host.pendingSettings()
        rows?.let { container ->
            val state = State(host.enabled, host.precise, session, host.pendingStart != null, host.error, pending)
            if (force || state != last) render(container, state)
            last = state
            if (session != null) {
                val fix = session.lastFixMs?.let {
                    "Last fix ${(SystemClock.elapsedRealtime() - it).coerceAtLeast(0) / 1000}s ago"
                } ?: "Waiting for a fix"
                val satellites = session.satellites?.let { " · ${it.first} signals · ${it.second} used" }.orEmpty()
                val detail = "$fix$satellites"
                if (summary?.text != detail) summary?.text = detail
            }
        }
        return when {
            pending != null -> "Confirmation needed"
            host.pendingStart != null -> "Starting…"
            session?.mode == GpsMode.BACKGROUND -> "Sharing in background"
            session != null -> "Sharing while open"
            else -> "Sharing off"
        }
    }

    fun show() {
        denied = false
        sheet("GPS", R.drawable.ic_gps, secure = true, onDismiss = {
            pause()
            rows = null
            summary = null
        }) {
            if (!host.supported || host.socket == null) note("GPS is unavailable on this device.")
            else {
                rows = add(column())
                refresh(true)
            }
        }
    }

    fun pause() {
        confirming = false
        host.release(activity)
    }

    fun permissionResult(code: Int) {
        if (rows == null || (code != LOCATION && code != NOTIFICATIONS)) return
        denied = if (code == LOCATION) !host.precise else !GpsService.canNotify(activity)
        refresh(true)
    }

    private fun open(intent: Intent) {
        try {
            activity.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            message("Open Android settings on the phone.")
        }
    }

    private fun background() {
        if (Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) {
            activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIFICATIONS)
        } else if (!GpsService.canNotify(activity)) {
            message("Enable GPS sharing notifications to use background GPS.")
            open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName))
        } else {
            confirming = true
            refresh(true)
        }
    }

    private fun render(container: LinearLayout, state: State) = with(container) {
        removeAllViews()
        summary = null
        if (state.session != null || state.starting) {
            val background = state.session?.mode == GpsMode.BACKGROUND || state.starting
            item(R.drawable.ic_stop, "Stop GPS", if (background) "Sharing in background" else "Sharing while open") {
                host.stop()
                refresh(true)
            }
            summary = note(if (state.starting) "Starting…" else "Waiting for a fix")
            note(if (background) "Sharing continues when you leave. Stop it here or from the notification."
                else "Leaving this screen stops GPS sharing.")
            item(R.drawable.ic_terminal, "shellcase-gps status", "Copy the Ubuntu command", R.drawable.ic_copy) {
                copy("GPS command", "shellcase-gps status")
            }
        } else {
            state.error?.let { note(it) }
            note("Sharing lets Ubuntu commands and connected agents read your precise location and GNSS data.")
            when {
                !state.enabled -> note("Turn on Android Location to use GPS.")
                !state.precise -> button("Allow precise location", R.drawable.ic_gps) {
                    activity.requestPermissions(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION,
                        Manifest.permission.ACCESS_FINE_LOCATION), LOCATION)
                }
                confirming -> {
                    note("GPS will keep running when you leave Shellcase or lock the phone. This uses more battery. Stop sharing here or from the notification.")
                    button("Start background sharing", R.drawable.ic_gps) {
                        confirming = false
                        host.startBackground()
                        refresh(true)
                    }
                    button("Cancel", R.drawable.ic_close, primary = false) {
                        confirming = false
                        refresh(true)
                    }
                    return@with
                }
                else -> {
                    item(R.drawable.ic_gps, "While open", "Stop when you leave this screen") {
                        host.start(activity, GpsMode.VISIBLE)
                        refresh(true)
                    }
                    item(R.drawable.ic_gps, "Background", "Keep sharing until stopped", R.drawable.ic_arrow) {
                        background()
                    }
                }
            }
            if (denied) item(R.drawable.ic_external, "App permissions", "Check precise location and notifications") {
                open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}")))
            }
        }
        if (state.settings != null) {
            note("An Ubuntu command requested Android Location settings. Leaving stops While open sharing.")
            button("Open location settings", R.drawable.ic_external) {
                if (host.consume(state.settings)) open(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                else refresh(true)
            }
            button("Decline", R.drawable.ic_close, primary = false) {
                host.consume(state.settings)
                refresh(true)
            }
        } else if (state.session == null && !state.starting) {
            item(R.drawable.ic_external, "Location settings") { open(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
        }
    }
}
