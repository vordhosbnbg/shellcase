package com.vordhosbn.shellcase.sensors

import com.vordhosbn.shellcase.access.Usage
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import com.vordhosbn.shellcase.runtime.listenLocal
import org.json.JSONObject
import java.io.IOException

internal class SensorHost(private val context: Context) {
    private val manager = context.getSystemService(SensorManager::class.java)
    val entries = buildMap {
        for (sensor in manager.getSensorList(Sensor.TYPE_ALL)) {
            val id = sensorId(sensor.type, sensor.stringType.orEmpty(), keys)
            put(id, SensorEntry(id, sensor))
        }
    }
    val socket by lazy {
        try { listenLocal("sensors", SensorBridge(this)::serve) } catch (_: IOException) { null }
    }

    val activityGranted get() = context.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) ==
        PackageManager.PERMISSION_GRANTED
    val usage = Usage()
    private var sequence = 0
    private var pending: Pair<Int, SensorOptions>? = null
    val starting get() = pending != null
    private var owner: Any? = null
    var error: String? = null
        private set
    @Volatile var session: SensorSession? = null
        private set

    fun entry(id: String) = entries[id] ?: throw SensorError("Unknown sensor. Use shellcase-sensors list.")

    fun status() = JSONObject().apply {
        val active = session
        put("access", active != null)
        put("mode", when (active?.background) { true -> "background"; false -> "visible"; null -> "off" })
        put("steps", active?.options?.steps == true && activityGranted)
        put("vendor", active?.options?.vendor == true)
        put("sensors", entries.size)
        put("clients", active?.clientCount ?: 0)
    }

    // Only the phone UI can initiate a grant. A cancelled service launch must not revive it.
    fun startBackground(options: SensorOptions) {
        if (session != null || starting) return
        val id = ++sequence
        pending = id to options
        error = null
        try {
            context.startForegroundService(Intent(context, SensorService::class.java).putExtra("request", id))
        } catch (_: RuntimeException) {
            stop("Could not start background sharing. Check notification and battery settings.")
        }
    }

    fun pendingOptions(id: Int) = pending?.takeIf { it.first == id }?.second

    fun start(owner: Any, options: SensorOptions) {
        if (session != null) return
        pending = null
        error = null
        if (options.steps && !activityGranted) return stop("Allow physical activity to share steps.")
        this.owner = owner
        session = SensorSession(manager, owner is SensorService, options)
    }

    fun release(owner: Any) {
        if (this.owner === owner) stop()
    }

    fun stop(reason: String? = null) {
        pending = null
        error = reason
        val service = owner as? SensorService
        owner = null
        val old = session
        session = null
        usage.reset()
        old?.close()
        service?.finishSharing()
    }
}
