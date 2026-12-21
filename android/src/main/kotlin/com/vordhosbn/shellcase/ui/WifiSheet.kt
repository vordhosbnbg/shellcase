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
import com.vordhosbn.shellcase.wifi.WifiAction
import com.vordhosbn.shellcase.wifi.WifiRequest
import com.vordhosbn.shellcase.wifiHost

internal class WifiSheet(activity: Activity) : Sheets(activity) {
    private companion object {
        const val DETAILS = 420
        const val HOTSPOT = 421
    }

    private val host get() = activity.wifiHost
    private var rows: LinearLayout? = null
    private var link: TextView? = null
    private var last: State? = null
    private var nextRefresh = 0L
    private var denied = false
    private var reveal = false
    private var permissionRequest: WifiRequest? = null

    private data class State(
        val enabled: Boolean, val details: Boolean, val location: Boolean, val hotspot: String,
        val error: String?, val request: WifiRequest?
    )

    fun refresh(force: Boolean): String {
        if (!host.supported || host.socket == null) return "Wi-Fi unavailable"
        val now = SystemClock.elapsedRealtime()
        if (force || now >= nextRefresh) {
            nextRefresh = now + 1000
            if (host.access.details != null && !host.precise) host.access.shareDetails(false)
            val state = State(host.access.session != null, host.access.details != null,
                host.access.details != null && host.locationEnabled, host.hotspot.state,
                host.hotspot.error, host.access.pending())
            if (state.hotspot != "on") reveal = false
            if (force || state != last) rows?.let { render(it, state) }
            link?.let { it.text = runCatching { host.linkSummary() }.getOrDefault("Link unavailable") }
            last = state
        }
        return when {
            last?.enabled != true -> "Access off"
            last?.request != null -> "Confirmation needed"
            last?.hotspot == "on" -> "Local hotspot on"
            last?.location == true -> "Link and network details"
            else -> "Link status only"
        }
    }

    fun show() {
        denied = false
        reveal = false
        sheet("Wi-Fi", R.drawable.ic_wifi, secure = true, onDismiss = { rows = null; link = null }) {
            if (!host.supported || host.socket == null) note("Wi-Fi is unavailable on this device.")
            else {
                rows = add(column())
                refresh(true)
            }
        }
    }

    private fun openSettings(intent: Intent) {
        try {
            activity.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            message("Open Wi-Fi settings on the phone.")
        }
    }

    private fun permissions(code: Int) = if (code == HOTSPOT && Build.VERSION.SDK_INT >= 33)
        arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
    else arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)

    private fun requestPermission(code: Int) {
        val permissions = permissions(code)
        if (permissions.all { activity.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) {
            permissionResult(code)
        } else activity.requestPermissions(permissions, code)
    }

    fun permissionResult(code: Int) {
        if (code != DETAILS && code != HOTSPOT) return
        if (rows == null || host.access.session == null) return
        denied = permissions(code).any { activity.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (code == DETAILS) {
            if (!denied) host.access.shareDetails(true)
        } else {
            val request = permissionRequest ?: return
            permissionRequest = null
            if (!host.access.consume(request)) message("Request expired.")
            else if (!denied) host.hotspot.start()
        }
        refresh(true)
    }

    private fun LinearLayout.confirm(request: WifiRequest) {
        val (title, warning) = when (request.action) {
            WifiAction.CONNECT -> "Open network picker" to
                "Choose a network in Android. Switching Wi-Fi can disconnect T3."
            WifiAction.START -> "Start local hotspot" to
                "Nearby devices can join with the hotspot password. No internet sharing. This may disconnect Wi-Fi and T3."
            WifiAction.STOP -> "Stop local hotspot" to
                "Shellcase will release its hotspot. Connected devices may lose their connection."
        }
        section("CONFIRM ON THIS PHONE")
        note(warning)
        button(title, R.drawable.ic_wifi) {
            if (host.access.pending() !== request) message("Request expired.")
            else if (request.action == WifiAction.START) {
                permissionRequest = request
                requestPermission(HOTSPOT)
            } else if (host.access.consume(request)) {
                if (request.action == WifiAction.STOP) host.hotspot.stop()
                else openSettings(Intent(Settings.Panel.ACTION_WIFI))
            }
            refresh(true)
        }
        button("Decline", R.drawable.ic_close, primary = false) {
            host.access.consume(request)
            refresh(true)
        }
    }

    private fun LinearLayout.renderAccess(state: State) {
        if (state.request != null) confirm(state.request)
        else link = add(label("", 15, muted), 12)
        item(R.drawable.ic_stop, "Turn off access", "End monitoring, requests and the local hotspot") {
            host.disable()
            refresh(true)
        }
        if (state.request != null) return
        if (state.details) {
            item(R.drawable.ic_stop, "Hide network details", "Block names, access point addresses and scans") {
                host.access.shareDetails(false)
                refresh(true)
            }
            if (!state.location) item(R.drawable.ic_external, "Turn on Location", "Required for network details") {
                openSettings(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            }
        } else {
            item(R.drawable.ic_wifi, "Share network details",
                "Allow names, access point addresses and nearby scans. Requires precise location.") {
                requestPermission(DETAILS)
            }
        }
        item(R.drawable.ic_external, "Choose network", "Open Android’s Wi-Fi panel") {
            openSettings(Intent(Settings.Panel.ACTION_WIFI))
        }
        state.error?.let { note(it) }
        if (host.hotspot.busy) {
            item(R.drawable.ic_stop, "Stop local hotspot", if (state.hotspot == "on") "Active" else "Starting…") {
                host.hotspot.stop()
                refresh(true)
            }
            if (state.hotspot == "on") {
                item(R.drawable.ic_link, if (reveal) "Hide credentials" else "Show credentials") {
                    reveal = !reveal
                    refresh(true)
                }
                if (reveal) host.hotspot.credentials()?.let { note(it) }
            }
        } else {
            item(R.drawable.ic_link, "Local hotspot", "Share a local network without internet") {
                runCatching { host.access.queue(WifiAction.START) }
                refresh(true)
            }
        }
        item(R.drawable.ic_terminal, "shellcase-wifi status", "Copy the Ubuntu command", R.drawable.ic_copy) {
            copy("Wi-Fi command", "shellcase-wifi status")
        }
    }

    private fun render(container: LinearLayout, state: State) = with(container) {
        removeAllViews()
        link = null
        if (denied) {
            item(R.drawable.ic_external, "Review permissions", "Android didn’t grant the requested permission.") {
                openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}")))
            }
        }
        if (!state.enabled) {
            note("All Ubuntu commands and agents can read Wi-Fi signal, link speeds, IP addresses, gateways and DNS until you turn access off or restart the app.")
            note("Network names and scans are optional. Changing networks and starting a hotspot require confirmation here.")
            button("Enable access", R.drawable.ic_wifi) {
                host.access.enable()
                refresh(true)
            }
        } else renderAccess(state)
    }
}
