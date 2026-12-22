package com.vordhosbn.shellcase.sensors

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.os.Handler
import android.os.HandlerThread

/** Owns all registrations for a single, non-resumable grant from the phone. */
internal class SensorSession(
    private val manager: SensorManager, val background: Boolean, val options: SensorOptions
) : AutoCloseable {
    private val thread = HandlerThread("sensor-events").apply { start() }
    private val handler = Handler(thread.looper)
    private val clients = mutableSetOf<Subscription>()
    @Volatile var open = true
        private set
    val clientCount get() = synchronized(this) { clients.size }

    inner class Subscription : AutoCloseable {
        val buffer = SensorBuffer()
        private val cleanup = mutableListOf<() -> Unit>()

        fun register(entry: SensorEntry, hz: Int) {
            val sensor = entry.sensor
            val continuous = sensor.reportingMode == Sensor.REPORTING_MODE_CONTINUOUS
            val source = buffer.Source(entry.id, entry.unit, hz.takeIf { continuous })
            if (sensor.reportingMode == Sensor.REPORTING_MODE_ONE_SHOT) {
                val trigger = object : TriggerEventListener() {
                    override fun onTrigger(event: TriggerEvent) {
                        source.offer(event.timestamp, null, event.values)
                        // Trigger sensors disarm themselves. Serialize rearming with cancellation.
                        handler.post {
                            synchronized(this@SensorSession) {
                                if (buffer.open && !runCatching { manager.requestTriggerSensor(this, sensor) }
                                        .getOrDefault(false)) close()
                            }
                        }
                    }
                }
                if (!manager.requestTriggerSensor(trigger, sensor)) unavailable(entry)
                cleanup.add { manager.cancelTriggerSensor(trigger, sensor) }
            } else {
                val listener = object : SensorEventListener {
                    override fun onSensorChanged(event: SensorEvent) {
                        source.offer(event.timestamp, event.accuracy, event.values)
                    }
                    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {}
                }
                val period = maxOf(1_000_000 / hz, sensor.minDelay)
                if (!manager.registerListener(listener, sensor, period, handler)) unavailable(entry)
                cleanup.add { manager.unregisterListener(listener) }
            }
        }

        private fun unavailable(entry: SensorEntry): Nothing =
            throw SensorError("Android did not allow ${entry.id} on this device.")

        override fun close() = synchronized(this@SensorSession) {
            clients.remove(this)
            buffer.close()
            cleanup.forEach { runCatching(it) }
            cleanup.clear()
        }
    }

    @Synchronized fun checkAccess(entries: List<SensorEntry>) {
        if (!open) throw SensorError("Sensor sharing ended.")
        for (entry in entries) {
            if (!options.permits(entry.group)) throw SensorError(when (entry.group) {
                SensorGroup.STEPS -> "Enable steps in Shellcase > Access > Sensors."
                SensorGroup.VENDOR -> "Enable experimental vendor access in Shellcase > Access > Sensors."
                else -> "This sensor type is not supported."
            })
        }
    }

    @Synchronized fun subscribe(entries: List<SensorEntry>, hz: Int): Subscription {
        checkAccess(entries)
        val client = Subscription()
        try {
            for (entry in entries) client.register(entry, hz)
            clients.add(client)
            return client
        } catch (e: RuntimeException) {
            client.close()
            throw e
        }
    }

    @Synchronized override fun close() {
        open = false
        clients.toList().forEach { it.close() }
        thread.quitSafely()
    }
}
