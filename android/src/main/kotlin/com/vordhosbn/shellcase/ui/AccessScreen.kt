package com.vordhosbn.shellcase.ui

import android.app.Activity
import android.content.Intent
import android.os.SystemClock
import android.widget.LinearLayout
import com.vordhosbn.shellcase.R
import com.vordhosbn.shellcase.access.AccessEntry
import com.vordhosbn.shellcase.access.AccessMode
import com.vordhosbn.shellcase.access.AccessSnapshot
import com.vordhosbn.shellcase.accessHost
import com.vordhosbn.shellcase.camera.CameraActivity
import com.vordhosbn.shellcase.microphone.MicActivity
import com.vordhosbn.shellcase.navigation.Destination
import com.vordhosbn.shellcase.tools.AndroidAccess

internal class AccessScreen(
    activity: Activity,
    private val dialogs: HostDialogs,
    private val changed: () -> Unit
) : Widgets(activity) {
    private val registry = activity.accessHost.registry
    private val usb = UsbSheet(activity)
    private val bluetooth = BluetoothSheet(activity)
    private val wifi = WifiSheet(activity)
    private val cellular = CellSheet(activity)
    private val nfc = NfcSheet(activity)
    private val gps = GpsSheet(activity)
    private val sensors = SensorSheet(activity)
    private var last: AccessSnapshot? = null
    private var nextRefresh = 0L

    private val green = 0xff65e6a1.toInt()
    private val amber = 0xffffc46b.toInt()
    private val persistent = 0xff9bbcff.toInt()

    val counts get() = registry.counts()

    fun refresh(force: Boolean): AccessSnapshot {
        usb.refresh(force)
        bluetooth.refresh(force)
        wifi.refresh(force)
        cellular.refresh(force)
        nfc.refresh(force)
        gps.refresh(force)
        sensors.refresh(force)
        val now = SystemClock.elapsedRealtime()
        val previous = last
        if (!force && previous != null && now < nextRefresh && previous.counts == counts)
            return previous
        nextRefresh = now + 1000
        return registry.snapshot().also { last = it }
    }

    fun pause() {
        nfc.pause()
        gps.pause()
        sensors.pause()
    }

    fun permissionResult(code: Int) {
        bluetooth.permissionResult(code)
        wifi.permissionResult(code)
        cellular.permissionResult(code)
        gps.permissionResult(code)
        sensors.permissionResult(code)
    }

    fun dismiss() {
        usb.dismiss()
        bluetooth.dismiss()
        wifi.dismiss()
        cellular.dismiss()
        nfc.dismiss()
        gps.dismiss()
        sensors.dismiss()
    }

    fun open(target: Destination) {
        when (target) {
            Destination.FILES -> if (AndroidAccess.supportsSharedFiles) dialogs.sharedFiles(AndroidAccess.sharedFilesAllowed)
            Destination.USB -> usb.show()
            Destination.BLUETOOTH -> bluetooth.show()
            Destination.WIFI -> wifi.show()
            Destination.CELLULAR -> cellular.show()
            Destination.NFC -> nfc.show()
            Destination.GPS -> gps.show()
            Destination.SENSORS -> sensors.show()
            Destination.CAMERA -> activity.startActivity(Intent(activity, CameraActivity::class.java))
            Destination.MICROPHONE -> activity.startActivity(Intent(activity, MicActivity::class.java))
            else -> Unit
        }
    }

    private fun stop(target: Destination? = null) {
        activity.accessHost.requests.cancel()
        val failures = registry.stop(target)
        if (failures.isNotEmpty()) message("Check sharing for " + failures.joinToString { it.title })
        changed()
    }

    fun render(body: LinearLayout, snapshot: AccessSnapshot) = with(body) {
        val active = snapshot.active
        add(row()).apply {
            add(label("Access", 26, ink, true), weight = 1f).isAccessibilityHeading = true
            val color = when {
                snapshot.counts.inUse > 0 -> green
                active.isNotEmpty() -> persistent
                else -> muted
            }
            add(label(snapshot.counts.summary, 14, color, true))
        }
        if (active.isNotEmpty()) add(column(), 14).apply {
            background = shape(panel, 16, stroke)
            setPadding(dp(14), dp(6), dp(10), dp(8))
            for (entry in active) {
                add(row()).apply {
                    minimumHeight = dp(58)
                    add(icon(entry.glyph, 21, if (entry.inUse) green else persistent))
                    add(column(), weight = 1f, start = 12).apply {
                        add(label(entry.screen.title, 16, ink, true))
                        add(label(entry.statusText, 13, muted), 3)
                    }
                    add(iconButton(R.drawable.ic_stop, "Stop sharing ${entry.screen.title}") {
                        stop(entry.screen)
                    })
                }
            }
            if (active.size > 1) {
                divider()
                add(row()).apply {
                    minimumHeight = dp(48)
                    gravity = android.view.Gravity.CENTER
                    add(icon(R.drawable.ic_stop, 18, accent))
                    add(label("Stop all sharing", 15, accent, true), start = 8)
                    control("Stop all sharing") { stop() }
                }
            }
        }
        if (snapshot.entries.any { it.details.rawUsbIssued })
            note("A raw USB handle was issued. Unplug the device to end existing raw connections.")

        val byScreen = snapshot.entries.associateBy { it.screen }
        fun group(title: String, vararg screens: Destination) {
            section(title)
            for (screen in screens) feature(byScreen.getValue(screen))
        }
        group("STORAGE & PERIPHERALS", Destination.FILES, Destination.USB)
        group("CONNECTIVITY", Destination.BLUETOOTH, Destination.WIFI, Destination.CELLULAR, Destination.NFC)
        group("SENSING", Destination.GPS, Destination.SENSORS)
        group("MEDIA", Destination.CAMERA, Destination.MICROPHONE)
    }

    private fun LinearLayout.feature(entry: AccessEntry) {
        val screen = entry.screen
        val color = when {
            entry.inUse -> green
            entry.active -> persistent
            entry.needsAttention -> amber
            entry.mode == AccessMode.PERSISTENT -> persistent
            else -> muted
        }
        add(row()).apply {
            minimumHeight = dp(60)
            setPadding(dp(6), dp(8), dp(6), dp(8))
            add(icon(entry.glyph, 23))
            add(column(), weight = 1f, start = 16).apply {
                add(label(screen.title, 17))
                add(label(entry.statusText, 13, color), 3)
            }
            when {
                entry.mode == AccessMode.PERSISTENT -> add(icon(R.drawable.ic_key, 16, color))
                entry.needsAttention -> add(icon(R.drawable.ic_alert, 17, amber))
                else -> add(android.view.View(activity), width = dp(8)).apply {
                    layoutParams.height = dp(8)
                    background = if (entry.active) shape(color, 8) else shape(panel, 8, muted)
                }
            }
            add(icon(R.drawable.ic_arrow, 18, muted), start = 12)
            control("${screen.title}, ${entry.statusText}", entry.details.available || entry.active) {
                open(screen)
            }
        }
        divider()
    }

    private val AccessEntry.glyph get() = when (screen) {
        Destination.FILES -> R.drawable.ic_folder
        Destination.USB -> R.drawable.ic_usb
        Destination.BLUETOOTH -> R.drawable.ic_bluetooth
        Destination.WIFI -> R.drawable.ic_wifi
        Destination.CELLULAR -> R.drawable.ic_cellular
        Destination.NFC -> R.drawable.ic_nfc
        Destination.GPS -> R.drawable.ic_gps
        Destination.SENSORS -> R.drawable.ic_pulse
        Destination.CAMERA -> R.drawable.ic_camera
        Destination.MICROPHONE -> R.drawable.ic_mic
        else -> error("Not an access screen")
    }
}
