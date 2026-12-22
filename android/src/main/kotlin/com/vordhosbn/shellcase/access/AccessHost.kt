package com.vordhosbn.shellcase.access

import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import com.vordhosbn.shellcase.ShellcaseApp
import com.vordhosbn.shellcase.camera.CameraMode
import com.vordhosbn.shellcase.gps.GpsMode
import com.vordhosbn.shellcase.microphone.MicMode
import com.vordhosbn.shellcase.navigation.Destination
import com.vordhosbn.shellcase.runtime.bridgeRequest
import com.vordhosbn.shellcase.runtime.listenLocal
import com.vordhosbn.shellcase.tools.AndroidAccess
import java.io.IOException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/** The dashboard and the guest read the same grants, serialized with UI and service callbacks. */
internal class AccessHost(app: ShellcaseApp) {
    val registry = AccessRegistry(app.controls(), app::inUse, app::limit)
    val requests = AccessRequests(app, registry)
    private val main = Handler(Looper.getMainLooper())

    val socket by lazy {
        try {
            listenLocal("access") { client ->
                client.soTimeout = 5000
                val request = runCatching { client.inputStream.bridgeRequest() }.getOrNull()
                val response = if (request == null) "ERR Invalid access request."
                else {
                    val task = FutureTask {
                        if (request == listOf("status")) registry.status(request) else requests.request(request)
                    }
                    main.post(task)
                    try { task.get(5, TimeUnit.SECONDS) } catch (_: Exception) {
                        task.cancel(false)
                        "ERR Access service unavailable."
                    }
                }
                client.outputStream.write("$response\n".toByteArray())
            }
        } catch (_: IOException) { null }
    }
}

private fun ShellcaseApp.inUse(screen: Destination): Boolean = when (screen) {
    Destination.USB -> usb.inUse()
    Destination.BLUETOOTH -> bluetooth.inUse()
    Destination.WIFI -> wifi.access.usage.busy || wifi.hotspot.busy
    Destination.CELLULAR -> cellular.access.usage.busy || cellular.access.testStatus()?.state == "running"
    Destination.NFC -> nfc.session?.open == true
    Destination.GPS -> (gps.receiver?.session?.clientCount ?: 0) > 0
    Destination.SENSORS -> (sensors.session?.clientCount ?: 0) > 0
    Destination.CAMERA -> camera.session?.let { it.state != "Ready" } == true
    Destination.MICROPHONE -> mic.session?.let { it.feed.readerCount > 0 || it.recording } == true
    else -> false
}

private fun ShellcaseApp.limit(screen: Destination): String? = when (screen) {
    Destination.WIFI -> wifi.access.usage
    Destination.CELLULAR -> cellular.access.usage
    Destination.GPS -> gps.usage
    Destination.SENSORS -> sensors.usage
    Destination.CAMERA -> camera.usage
    Destination.MICROPHONE -> mic.usage
    else -> null
}?.window?.let { if (it.once) "once" else "timed" }

private fun enabled(active: Boolean) = if (active) AccessMode.ENABLED else AccessMode.OFF
private fun idle(starting: Boolean) = if (starting) AccessMode.STARTING else AccessMode.OFF

private fun ShellcaseApp.controls() = listOf(
    AccessControl(Destination.FILES, {
        if (AndroidAccess.sharedFilesAllowed) AccessMode.PERSISTENT else AccessMode.OFF
    }, {
        AccessDetails(AndroidAccess.supportsSharedFiles, Permission.from(AndroidAccess.sharedFilesAllowed),
            description = if (!AndroidAccess.sharedFilesAllowed) "Manage in Android settings" else null)
    }),
    AccessControl(Destination.USB, {
        if (usb.sharing()) AccessMode.ENABLED else idle(usb.pending())
    }, {
        val devices = usb.devices()
        AccessDetails(usb.supported && usb.socket != null, Permission.PER_DEVICE,
            description = if (devices.isEmpty()) "No devices connected"
                else "${devices.size} connected · ${devices.count { it.shared }} shared",
            rawUsbIssued = devices.any { it.exported })
    }, { usb.stopAll() }),
    AccessControl(Destination.BLUETOOTH, { enabled(bluetooth.sharing) }, {
        val state = bluetooth.state()
        AccessDetails(state.supported && bluetooth.socket != null, Permission.from(bluetooth.permitted),
            description = if (state.access) state.summary() else null)
    }, { bluetooth.disable() }),
    AccessControl(Destination.WIFI, { enabled(wifi.access.session != null) }, {
        val shared = wifi.access.session != null
        val details = wifi.access.details != null && wifi.precise && wifi.locationEnabled
        AccessDetails(wifi.supported && wifi.socket != null,
            scope = if (!shared) null else if (details) "details" else "basic",
            description = when {
                !shared -> null
                wifi.hotspot.busy -> "Local hotspot · Stops with sharing"
                details -> "Link and network details"
                else -> "Link status only"
            }, confirmation = wifi.access.pending() != null)
    }, { wifi.disable() }),
    AccessControl(Destination.CELLULAR, { enabled(cellular.access.session != null) }, {
        val details = cellular.access.details != null && cellular.precise && cellular.locationEnabled
        val sims = cellular.access.sims != null && cellular.phonePermission
        val scope = when {
            cellular.access.session == null -> null
            details && sims -> "cells_and_sims"
            details -> "cells"
            sims -> "sims"
            else -> "basic"
        }
        AccessDetails(cellular.supported && cellular.socket != null, scope = scope,
            description = when (scope) {
                "cells_and_sims" -> "Cell and SIM details"
                "cells" -> "Cell details"
                "sims" -> "SIM details"
                "basic" -> "Basic signal"
                else -> null
            }, confirmation = cellular.access.pending() != null)
    }, { cellular.disable() }),
    AccessControl(Destination.NFC, {
        if (nfc.session?.open == true) AccessMode.VISIBLE else AccessMode.OFF
    }, {
        AccessDetails(nfc.supported && nfc.socket != null,
            description = if (nfc.supported && !nfc.enabled) "NFC off" else null,
            confirmation = nfc.pendingSettings() != null)
    }, { nfc.stop() }),
    AccessControl(Destination.GPS, {
        when (gps.receiver?.session?.mode) {
            GpsMode.BACKGROUND -> AccessMode.BACKGROUND
            GpsMode.VISIBLE -> AccessMode.VISIBLE
            null -> idle(gps.pendingStart != null)
        }
    }, {
        AccessDetails(gps.supported && gps.socket != null, Permission.from(gps.precise),
            description = if (gps.precise && !gps.enabled) "Location off" else null,
            confirmation = gps.pendingSettings() != null)
    }, { gps.stop() }),
    AccessControl(Destination.SENSORS, {
        when (sensors.session?.background) {
            true -> AccessMode.BACKGROUND
            false -> AccessMode.VISIBLE
            null -> idle(sensors.starting)
        }
    }, {
        AccessDetails(sensors.entries.isNotEmpty() && sensors.socket != null)
    }, { sensors.stop() }),
    AccessControl(Destination.CAMERA, {
        when (camera.session?.mode) {
            CameraMode.BACKGROUND -> AccessMode.BACKGROUND
            CameraMode.VISIBLE -> AccessMode.VISIBLE
            CameraMode.PREVIEW -> AccessMode.PREVIEW
            null -> idle(camera.starting)
        }
    }, {
        AccessDetails(packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) && camera.socket != null,
            Permission.from(camera.granted))
    }, { camera.stop() }),
    AccessControl(Destination.MICROPHONE, {
        when (mic.session?.mode) {
            MicMode.BACKGROUND -> AccessMode.BACKGROUND
            MicMode.VISIBLE -> AccessMode.VISIBLE
            MicMode.PREVIEW -> AccessMode.PREVIEW
            null -> idle(mic.starting)
        }
    }, {
        val active = mic.session?.takeUnless { it.mode == MicMode.PREVIEW }
        AccessDetails(packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE) && mic.socket != null,
            Permission.from(mic.granted), scope = active?.options?.access?.name?.lowercase(),
            description = active?.let { mic.summary })
    }, { mic.stop() })
)
