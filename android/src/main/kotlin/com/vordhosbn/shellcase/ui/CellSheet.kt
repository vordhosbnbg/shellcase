package com.vordhosbn.shellcase.ui

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.TextView
import com.vordhosbn.shellcase.R
import com.vordhosbn.shellcase.cellHost
import com.vordhosbn.shellcase.cellular.*
import com.vordhosbn.shellcase.runtime.RadioAccess
import com.vordhosbn.shellcase.runtime.RadioError

internal class CellSheet(activity: Activity) : Sheets(activity) {
    private companion object {
        const val CELLS = 430
        const val SIMS = 431
    }

    private val host get() = activity.cellHost
    private val access get() = host.access
    private var rows: LinearLayout? = null
    private var signal: TextView? = null
    private var last: State? = null
    private var nextRefresh = 0L
    private var denied = false
    private var requesting: RadioAccess.Session? = null

    private data class State(
        val enabled: Boolean, val details: Boolean, val location: Boolean, val sims: Boolean,
        val pending: CellRequest?, val test: CellTest?
    )

    fun refresh(force: Boolean): String {
        if (!host.supported || host.socket == null) return "Cellular unavailable"
        val now = SystemClock.elapsedRealtime()
        if (force || now >= nextRefresh) {
            nextRefresh = now + 1000
            if (access.details != null && !host.precise) access.shareDetails(false)
            if (access.sims != null && !host.phonePermission) access.shareSims(false)
            val state = State(access.session != null, access.details != null,
                access.details != null && host.locationEnabled, access.sims != null,
                access.pending(), access.testStatus())
            if (force || last != state) rows?.let { render(it, state) }
            signal?.let { it.text = runCatching { host.summary() }.getOrDefault("Signal unavailable") }
            last = state
        }
        val state = last ?: return "Access off"
        return when {
            !state.enabled -> "Access off"
            state.pending != null -> "Confirmation needed"
            state.test?.state == "running" -> "Testing connections…"
            state.details && state.sims -> "Cell and SIM details"
            state.details -> "Cell details"
            state.sims -> "SIM details"
            else -> "Basic access"
        }
    }

    fun show() {
        denied = false
        sheet("Cellular", R.drawable.ic_cellular, secure = true, onDismiss = {
            rows = null
            signal = null
            requesting = null
        }) {
            if (!host.supported || host.socket == null) note("Cellular is unavailable on this device.")
            else {
                rows = add(column())
                refresh(true)
            }
        }
    }

    private fun request(code: Int) {
        requesting = access.session
        val permissions = if (code == SIMS) arrayOf(Manifest.permission.READ_PHONE_STATE)
            else arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
        if (permissions.all { activity.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) {
            permissionResult(code)
        } else activity.requestPermissions(permissions, code)
    }

    fun permissionResult(code: Int) {
        if (code != CELLS && code != SIMS) return
        val session = requesting ?: return
        requesting = null
        if (session !== access.session || rows == null) return
        denied = if (code == CELLS) !host.precise else !host.phonePermission
        if (code == CELLS) access.shareDetails(!denied) else access.shareSims(!denied)
        refresh(true)
    }

    private fun open(intent: Intent) {
        try {
            activity.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            message("Open Android settings on the phone.")
        }
    }

    private fun LinearLayout.confirm(pending: CellRequest) {
        val settings = pending.action == CellAction.SETTINGS
        val target = when (pending.action) {
            CellAction.BOTH -> "Wi-Fi and mobile data"
            CellAction.MOBILE -> "mobile data"
            CellAction.WIFI -> "Wi-Fi"
            CellAction.SETTINGS -> ""
        }
        section("CONFIRM ON THIS PHONE")
        note(if (settings) "Open mobile network settings? Changing networks may disconnect T3."
            else "Check DNS and HTTPS on $target using ${ConnectionTest.HOST}? The request goes directly over each network and may go outside your VPN. Data charges may apply.")
        button(if (settings) "Open settings" else "Run test", if (settings) R.drawable.ic_external else R.drawable.ic_play) {
            if (!host.confirm(pending)) message("Request expired.")
            else if (settings) open(Intent(Settings.ACTION_NETWORK_OPERATOR_SETTINGS))
            refresh(true)
        }
        button("Decline", R.drawable.ic_close, primary = false) {
            access.decide(pending, false)
            refresh(true)
        }
    }

    private fun render(container: LinearLayout, state: State) = with(container) {
        removeAllViews()
        signal = null
        if (!state.enabled) {
            note("All Ubuntu commands and agents can read carrier, roaming, network type and signal until you turn access off or restart the app.")
            note("Cell locations and SIM details have separate controls. Network tests require confirmation here.")
            button("Enable access", R.drawable.ic_cellular) {
                host.enable()
                refresh(true)
            }
            return@with
        }
        if (state.pending != null) confirm(state.pending)
        else signal = add(label("", 15, muted), 12)
        item(R.drawable.ic_stop, "Turn off access", "Stop monitoring and clear shared details and test results") {
            host.disable()
            denied = false
            refresh(true)
        }
        if (state.pending != null) return@with
        if (denied) {
            item(R.drawable.ic_external, "Review permissions", "Android didn’t grant the requested permission.") {
                open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}")))
            }
        }
        if (state.details) {
            item(R.drawable.ic_stop, "Hide cell details", "Stop sharing cell identities and channels") {
                access.shareDetails(false)
                refresh(true)
            }
            if (!state.location) item(R.drawable.ic_external, "Turn on Location", "Required for cell details") {
                open(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            }
        } else item(R.drawable.ic_cellular, "Share cell details",
            "Serving and nearby cells can reveal your location. Requires precise location.") { request(CELLS) }
        if (state.sims) {
            item(R.drawable.ic_stop, "Hide subscriptions", "Stop sharing per-SIM diagnostics") {
                access.shareSims(false)
                refresh(true)
            }
        } else item(R.drawable.ic_phone, "Share subscriptions",
            "Per-SIM carrier and signal. Requires Phone permission. Excludes phone numbers and SIM IDs.") { request(SIMS) }
        item(R.drawable.ic_external, "Mobile network settings") { open(Intent(Settings.ACTION_NETWORK_OPERATOR_SETTINGS)) }
        val running = state.test?.state == "running"
        item(R.drawable.ic_pulse, if (running) "Testing connections…" else "Compare connections",
            "DNS and HTTPS over Wi-Fi and mobile data", enabled = !running) {
            try { access.request(CellAction.BOTH) } catch (e: RadioError) { message(e.message.orEmpty()) }
            refresh(true)
        }
        state.test?.results?.forEach { result ->
            val name = if (result.network == "wifi") "Wi-Fi" else "Mobile data"
            val detail = if (result.state == "ok") "DNS ${result.dnsMs} ms · HTTPS ${result.httpsMs} ms"
                else result.state.replace('_', ' ')
            note("$name · $detail", 6)
        }
        item(R.drawable.ic_terminal, "shellcase-cell status", "Copy the Ubuntu command", R.drawable.ic_copy) {
            copy("Cellular command", "shellcase-cell status")
        }
    }
}
