package com.vordhosbn.shellcase.sensors

import android.hardware.Sensor
import org.json.JSONObject

internal enum class SensorGroup { STANDARD, STEPS, VENDOR, UNSUPPORTED }

internal data class SensorOptions(val steps: Boolean = false, val vendor: Boolean = false) {
    fun permits(group: SensorGroup) = when (group) {
        SensorGroup.STANDARD -> true
        SensorGroup.STEPS -> steps
        SensorGroup.VENDOR -> vendor
        SensorGroup.UNSUPPORTED -> false
    }
}

// Use Android type numbers even for system gestures without public SDK constants.
// Keep biometric, off-body, metadata and unknown framework types out of generic sharing.
internal fun sensorGroup(type: Int) = when (type) {
    Sensor.TYPE_STEP_COUNTER, Sensor.TYPE_STEP_DETECTOR -> SensorGroup.STEPS
    in 1..17, 20, in 22..30, in 35..42 -> SensorGroup.STANDARD
    in Sensor.TYPE_DEVICE_PRIVATE_BASE..Int.MAX_VALUE -> SensorGroup.VENDOR
    else -> SensorGroup.UNSUPPORTED
}

internal fun sensorUnit(type: Int) = when (type) {
    1, 9, 10, 35, 38, 40 -> "m/s2"
    2, 14 -> "uT"
    3, 36, 42 -> "deg"
    4, 16, 39, 41 -> "rad/s"
    5 -> "lx"
    6 -> "hPa"
    7, 13 -> "degC"
    8 -> "cm"
    11, 15, 20 -> "rotation-vector"
    12 -> "percent"
    18, 19 -> "steps"
    17, in 22..26, 29, 30 -> "event"
    27 -> "orientation"
    28, 37 -> "mixed"
    else -> "unknown"
}

internal fun sensorId(type: Int, stringType: String, used: Set<String>): String {
    val name = stringType.removePrefix("android.sensor.").lowercase()
        .replace(Regex("[^a-z0-9]+"), "-").trim('-').take(52)
    val base = name.ifEmpty { "sensor-$type" }
    if (base !in used) return base
    var i = 2
    while ("$base-$i" in used) i++
    return "$base-$i"
}

internal class SensorEntry(val id: String, val sensor: Sensor) {
    val group = sensorGroup(sensor.type)
    val unit = sensorUnit(sensor.type)
    val mode = when (sensor.reportingMode) {
        Sensor.REPORTING_MODE_CONTINUOUS -> "continuous"
        Sensor.REPORTING_MODE_ON_CHANGE -> "on-change"
        Sensor.REPORTING_MODE_ONE_SHOT -> "one-shot"
        else -> "special"
    }
    val maxHz = sensor.minDelay.takeIf { it > 0 }?.let { 1_000_000.0 / it }

    fun info() = JSONObject().apply {
        put("id", id)
        put("name", sensor.name)
        put("vendor", sensor.vendor)
        put("type", sensor.type)
        put("string_type", sensor.stringType)
        put("group", group.name.lowercase())
        put("mode", mode)
        put("unit", unit)
        put("wake_up", sensor.isWakeUpSensor)
        put("min_delay_us", sensor.minDelay)
        put("max_delay_us", sensor.maxDelay)
        put("max_hz", maxHz ?: JSONObject.NULL)
        put("fifo_max_events", sensor.fifoMaxEventCount)
        if (sensor.resolution.isFinite()) put("resolution", sensor.resolution)
        if (sensor.maximumRange.isFinite()) put("max_range", sensor.maximumRange)
        if (sensor.power.isFinite()) put("power_ma", sensor.power)
    }
}
