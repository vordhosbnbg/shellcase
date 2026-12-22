package com.vordhosbn.shellcase.gps

import com.vordhosbn.shellcase.access.Usage
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.vordhosbn.shellcase.runtime.listenLocal
import org.json.JSONObject
import java.io.IOException

internal class GpsHost(private val context: Context) {
    private val manager = context.getSystemService(LocationManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var owner: Any? = null
    private var settings: SettingsRequest? = null
    val usage = Usage()
    private var sequence = 0
    var pendingStart: Int? = null
        private set
    var error: String? = null
        private set
    @Volatile var receiver: GpsReceiver? = null
        private set
    val socket by lazy {
        try { listenLocal("gps", GpsBridge(this)::serve) } catch (_: IOException) { null }
    }

    val supported = context.packageManager.hasSystemFeature(PackageManager.FEATURE_LOCATION_GPS)
    val precise get() = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED
    val enabled get() = supported && manager.isLocationEnabled && manager.isProviderEnabled(LocationManager.GPS_PROVIDER)

    fun capabilities() = JSONObject().apply {
        put("supported", supported)
        if (!supported) return@apply
        put("model", manager.gnssHardwareModelName)
        put("year", manager.gnssYearOfHardware.takeIf { it > 0 })
        if (Build.VERSION.SDK_INT >= 31) {
            val caps = manager.gnssCapabilities
            put("measurements", caps.hasMeasurements())
            put("navigation_messages", caps.hasNavigationMessages())
            if (Build.VERSION.SDK_INT >= 34) put("low_power", caps.hasLowPowerMode())
        }
    }

    fun authorized(source: GpsReceiver) = receiver === source && usage.valid && source.session.open && precise && enabled

    fun status() = JSONObject().apply {
        val session = receiver?.takeIf(::authorized)?.session
        put("supported", supported)
        put("enabled", enabled)
        put("precise_permission", precise)
        put("access", session != null)
        put("mode", session?.mode?.name?.lowercase() ?: "off")
        put("settings_pending", pendingSettings() != null)
        if (session != null) {
            put("clients", session.clientCount)
            put("time_to_first_fix_ms", session.firstFixMs)
            session.lastFixMs?.let { put("fix_age_ms", (SystemClock.elapsedRealtime() - it).coerceAtLeast(0)) }
            session.satellites?.let {
                put("satellites", it.first)
                put("used_in_fix", it.second)
            }
        }
    }

    class SettingsRequest(val expires: Long)
    @Synchronized fun pendingSettings() = settings?.takeIf { it.expires > SystemClock.elapsedRealtime() }

    @Synchronized fun requestSettings(): JSONObject {
        if (!supported) throw GpsError("GPS unavailable.")
        if (pendingSettings() != null) throw GpsError("Location settings request already pending.")
        settings = SettingsRequest(SystemClock.elapsedRealtime() + 60_000)
        return JSONObject().put("pending", "settings")
            .put("next", "Confirm in Shellcase > Access > GPS within 60 seconds.")
    }

    @Synchronized fun consume(request: SettingsRequest): Boolean {
        if (pendingSettings() !== request) return false
        settings = null
        return true
    }

    // Only the activity and the private location service change ownership, on the main thread.
    fun startBackground() {
        if (receiver != null || pendingStart != null || !precise || !enabled) return
        val id = ++sequence
        pendingStart = id
        error = null
        try {
            context.startForegroundService(Intent(context, GpsService::class.java).putExtra("request", id))
        } catch (_: RuntimeException) {
            stop("Could not start background GPS. Check permissions and battery restrictions.")
        }
    }

    fun start(owner: Any, mode: GpsMode) {
        if (receiver != null) return
        pendingStart = null
        error = null
        if (!precise || !enabled) return stop("Enable precise location and Android Location to share GPS.")
        val source = GpsReceiver(manager, mode) {
            if (it === receiver) stop("Android Location was turned off.")
        }
        try {
            this.owner = owner
            receiver = source
            main.postDelayed(health, 2000)
        } catch (_: RuntimeException) {
            source.close()
            stop("GPS unavailable. Check location permissions and settings.")
        }
    }

    private val health = object : Runnable {
        override fun run() {
            val source = receiver ?: return
            if (!authorized(source)) stop("GPS or precise location is unavailable.")
            else if (source.session.mode == GpsMode.BACKGROUND && !GpsService.canNotify(context))
                stop("GPS notifications are disabled.")
            else main.postDelayed(this, 2000)
        }
    }

    fun release(owner: Any) {
        if (this.owner === owner) stop()
    }

    fun stop(reason: String? = null) {
        main.removeCallbacks(health)
        pendingStart = null
        error = reason
        val service = owner as? GpsService
        owner = null
        val old = receiver
        receiver = null
        usage.reset()
        old?.close()
        service?.finishSharing()
    }
}
