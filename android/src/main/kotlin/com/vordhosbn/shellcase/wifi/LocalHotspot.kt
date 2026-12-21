package com.vordhosbn.shellcase.wifi

import android.annotation.SuppressLint
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper

/** All mutations and reservation callbacks run on the main thread. The guest sees state only. */
internal class LocalHotspot(private val wifi: WifiManager?) {
    private var callback: WifiManager.LocalOnlyHotspotCallback? = null
    private var reservation: WifiManager.LocalOnlyHotspotReservation? = null
    @Volatile var state = "off"
        private set
    @Volatile var error: String? = null
        private set
    val busy get() = state != "off"

    @SuppressLint("MissingPermission")
    fun start() {
        if (busy || wifi == null) return
        val listener = object : WifiManager.LocalOnlyHotspotCallback() {
            override fun onStarted(result: WifiManager.LocalOnlyHotspotReservation) {
                if (callback !== this) {
                    result.close()
                    return
                }
                reservation = result
                state = "on"
            }

            override fun onStopped() {
                if (callback === this) stop()
            }

            override fun onFailed(reason: Int) {
                if (callback !== this) return
                stop()
                error = when (reason) {
                    ERROR_INCOMPATIBLE_MODE -> "Another hotspot or the current Wi-Fi mode prevents startup."
                    ERROR_NO_CHANNEL -> "No Wi-Fi channel available."
                    ERROR_TETHERING_DISALLOWED -> "Android policy blocks hotspots."
                    else -> "Android could not start a local hotspot."
                }
            }
        }
        error = null
        state = "starting"
        callback = listener
        try {
            wifi.startLocalOnlyHotspot(listener, Handler(Looper.getMainLooper()))
        } catch (_: RuntimeException) {
            stop()
            error = "Hotspot unavailable. Check Android permissions and Location."
        }
    }

    fun stop() {
        callback = null
        val previous = reservation
        reservation = null
        state = "off"
        error = null
        previous?.close()
    }

    @Suppress("DEPRECATION")
    fun credentials(): String? {
        val active = reservation ?: return null
        if (Build.VERSION.SDK_INT >= 30) {
            return active.softApConfiguration.run { "$ssid\n${passphrase ?: "Open network"}" }
        }
        return active.wifiConfiguration?.run { "$SSID\n${preSharedKey ?: "Open network"}" }
    }
}
