package com.vordhosbn.shellcase.ui

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.widget.LinearLayout
import com.vordhosbn.shellcase.R
import com.vordhosbn.shellcase.bluetooth.BluetoothHost
import com.vordhosbn.shellcase.bluetooth.BluetoothPeer
import com.vordhosbn.shellcase.bluetoothHost

internal class BluetoothSheet(activity: Activity) : Sheets(activity) {
    private companion object {
        const val ACCESS = 410
        const val SCAN = 411
    }

    private val host get() = activity.bluetoothHost
    private var rows: LinearLayout? = null
    private var last: BluetoothHost.State? = null
    private var nextRefresh = 0L
    private var denied = false

    fun refresh(force: Boolean): String {
        val now = SystemClock.elapsedRealtime()
        if (force || now >= nextRefresh) {
            nextRefresh = now + 1000
            val state = runCatching { host.state() }.getOrNull()
            if (state != last || force) {
                last = state
                rows?.let { render(it, state) }
            }
        }
        return last?.summary() ?: "Bluetooth unavailable"
    }

    fun show() {
        denied = false
        sheet("Bluetooth", R.drawable.ic_bluetooth, onDismiss = { rows = null }) {
            rows = add(column())
            refresh(true)
        }
    }

    private fun change(action: () -> Unit) {
        try {
            action()
        } catch (e: IllegalStateException) {
            message(e.message ?: "Check Bluetooth settings.")
        } catch (_: RuntimeException) {
            message("Check Bluetooth and Nearby devices permissions.")
        }
        refresh(true)
    }

    private fun request(code: Int) {
        val permissions = when {
            code == SCAN -> arrayOf(host.scanPermission)
            Build.VERSION.SDK_INT >= 31 -> arrayOf(host.connectPermission, host.scanPermission)
            else -> arrayOf(host.connectPermission)
        }
        if (permissions.all { activity.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) {
            permissionResult(code)
        } else activity.requestPermissions(permissions, code)
    }

    fun permissionResult(code: Int) {
        if (code != ACCESS && code != SCAN) return
        val permission = if (code == ACCESS) host.connectPermission else host.scanPermission
        denied = activity.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED
        change {
            if (!denied) {
                if (code == ACCESS) host.enable() else host.startScan()
            }
        }
    }

    private fun render(container: LinearLayout, state: BluetoothHost.State?) = with(container) {
        removeAllViews()
        if (state == null || !state.supported || host.socket == null) {
            note("Bluetooth is unavailable on this device.")
            return@with
        }
        if (denied) {
            note("Android didn’t grant permission. You can try again or review the app permissions.")
            item(R.drawable.ic_external, "App settings") {
                activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${activity.packageName}")))
            }
        }
        if (!state.access) {
            note("All Ubuntu commands and agents will be able to scan nearby, read BLE data and exchange serial data with paired devices.")
            button("Enable access", R.drawable.ic_bluetooth) { request(ACCESS) }
            return@with
        }
        item(R.drawable.ic_stop, "Turn off access", "Stop scans and close all Bluetooth sessions") {
            change { host.disable() }
        }
        if (!state.radio) {
            note("Bluetooth is off on the phone.")
            button("Bluetooth settings", R.drawable.ic_external) {
                activity.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            }
            return@with
        }
        if (Build.VERSION.SDK_INT <= 30 && !state.canScan) {
            note("Android 10 and 11 require location permission for discovery.")
        }
        button(if (state.scanning) "Scanning…" else "Scan nearby", R.drawable.ic_refresh,
            enabled = !state.scanning && state.devices.none { it.active }, primary = false) { request(SCAN) }
        state.error?.let { note(it) }
        item(R.drawable.ic_external, "Bluetooth settings") {
            activity.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        }
        if (state.devices.isEmpty()) {
            note(if (state.scanning) "Looking for devices…" else "Pair in Android settings or scan for nearby devices.")
        } else {
            note("Access covers all paired and discovered devices. Tap the copy icon for an Ubuntu command.")
            val (paired, nearby) = state.devices.partition { it.paired }
            if (nearby.isNotEmpty()) {
                section("NEARBY")
                nearby.forEach { deviceRow(it) }
            }
            if (paired.isNotEmpty()) {
                section("PAIRED")
                paired.forEach { deviceRow(it) }
            }
        }
    }

    private fun LinearLayout.deviceRow(device: BluetoothPeer) {
        val detail = "#${device.id} · ${device.type}"
        val icon = if (device.active) R.drawable.ic_link else R.drawable.ic_bluetooth
        if (!device.paired && device.type == "Classic") {
            item(icon, device.name, "$detail · Pair in Android settings")
            return
        }
        val op = if (device.type == "Classic") "serial" else "services"
        val command = "shellcase-bt $op ${device.id}"
        val status = if (device.active) " · In use" else ""
        item(icon, device.name, "$detail$status", R.drawable.ic_copy,
            description = "Copy $command, ${device.name}") { copy("Bluetooth command", command) }
    }
}
