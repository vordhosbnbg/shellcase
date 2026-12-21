package com.vordhosbn.shellcase.ui

import android.app.Activity
import android.os.SystemClock
import android.widget.LinearLayout
import com.vordhosbn.shellcase.R
import com.vordhosbn.shellcase.usb.UsbInfo
import com.vordhosbn.shellcase.usbHost

internal class UsbSheet(activity: Activity) : Sheets(activity) {
    private val host get() = activity.usbHost
    private var nextRefresh = 0L
    private var devices: List<UsbInfo>? = null
    private var rows: LinearLayout? = null

    fun refresh(force: Boolean): String {
        if (!host.supported) return "USB host unavailable"
        val now = SystemClock.elapsedRealtime()
        if (force || now >= nextRefresh) {
            nextRefresh = now + 1000
            val updated = runCatching { host.devices() }.getOrNull()
            if (updated != devices) {
                devices = updated
                render()
            }
        }
        val list = devices ?: return "Couldn’t read devices"
        return if (list.isEmpty()) "No devices connected" else "${list.size} connected · ${list.count { it.shared }} shared"
    }

    fun show() {
        refresh(true)
        sheet("USB devices", R.drawable.ic_usb, onDismiss = { rows = null }) {
            note("Sharing lets all Ubuntu commands and agents read and write to that device. Only share hardware you trust.")
            rows = add(column())
            render()
        }
    }

    private fun render() {
        with(rows ?: return) {
            removeAllViews()
            if (host.socket == null) {
                note("The USB bridge is unavailable. Restart Shellcase to retry.")
                return
            }
            val list = devices
            if (list == null) {
                note("Couldn’t read USB devices. Reconnect the device and try again.")
                return
            }
            if (list.isEmpty()) {
                note("Connect a USB device to the phone. Some accessories need an OTG adapter or powered hub.")
                return
            }
            for (device in list) {
                val pending = device.access == UsbInfo.Access.PENDING
                val type = when (device.ports) {
                    0 -> "Raw USB"
                    1 -> "Raw USB · 1 serial port"
                    else -> "Raw USB · ${device.ports} serial ports"
                }
                section("DEVICE ${device.id}   ·   ${device.vidPid}")
                item(R.drawable.ic_usb, device.name, type)
                if (device.access == UsbInfo.Access.DENIED) note("Android didn’t grant access. You can try again.")
                if (device.shared) {
                    val command = if (device.ports > 0) "shellcase-usb serial ${device.id}" else "shellcase-usb probe ${device.id}"
                    item(R.drawable.ic_terminal, command, "Copy Ubuntu command", R.drawable.ic_copy) { copy("USB command", command) }
                }
                if (device.exported) note("A raw handle was issued. Unplug to end any existing raw connections.")
                val action = when {
                    pending -> "Waiting for Android…"
                    device.shared -> "Stop sharing"
                    else -> "Share device"
                }
                button(action, if (device.shared) R.drawable.ic_stop else R.drawable.ic_usb,
                    enabled = !pending, primary = !device.shared, description = "$action, ${device.name}, ${device.id}") {
                    runCatching { if (device.shared) host.stop(device.id) else host.share(device.id) }
                        .onFailure { message("Couldn’t change USB access. Check the connection.") }
                    refresh(true)
                }
            }
            note("Stop sharing closes serial sessions and blocks new opens. Unplugging clears access. Use shellcase-usb list in Ubuntu to check device IDs.")
        }
    }
}
