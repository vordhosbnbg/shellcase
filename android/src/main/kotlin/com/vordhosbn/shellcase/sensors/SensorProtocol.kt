package com.vordhosbn.shellcase.sensors

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ArrayBlockingQueue

internal class SensorError(message: String) : IllegalStateException(message)

internal data class SensorCommand(
    val op: String, val ids: List<String> = emptyList(), val hz: Int = 50, val count: Int = 1,
    val duration: Int = 0, val timeout: Int = 30, val format: String = "json"
) {
    companion object {
        private val id = Regex("[a-z0-9][a-z0-9-]{0,62}")

        fun parse(fields: List<String>): SensorCommand {
            val op = fields.first()
            when (op) {
                "list", "status" -> {
                    require(fields.size == 1)
                    return SensorCommand(op)
                }
                "info" -> {
                    require(fields.size == 2 && id.matches(fields[1]))
                    return SensorCommand(op, fields.drop(1))
                }
            }
            require(op == "read" || op == "monitor")
            require(fields.size in 7..14)
            val ids = fields.drop(6)
            require(ids.all(id::matches) && ids.distinct().size == ids.size)
            val hz = fields[1].toInt()
            val count = fields[2].toInt()
            val duration = fields[3].toInt()
            val timeout = fields[4].toInt()
            val format = fields[5]
            require(hz in 1..1000 && count in 0..100_000_000 && duration in 0..86400 && timeout in 1..300)
            require(format == "json" || format == "csv" || (op == "monitor" && format == "ndjson"))
            if (op == "read") require(ids.size == 1 && count == 1 && duration == 0 && hz == 50)
            return SensorCommand(op, ids, hz, count, duration, timeout, format)
        }
    }
}

internal data class Reading(
    val id: String, val unit: String, val timestamp: Long, val accuracy: Int?, val values: FloatArray,
    val requestedHz: Int?, val actualHz: Double?, val dropped: Long
) {
    companion object {
        const val WIDTH = 16
        val header = "sensor,timestamp_ns,accuracy,unit,requested_hz,actual_hz,dropped," +
            (0 until WIDTH).joinToString(",") { "v$it" }
    }

    // IDs and units come from the catalog, never from unconstrained device labels.
    fun csv() = buildString {
        append(id).append(',').append(timestamp).append(',').append(accuracy ?: "")
        append(',').append(unit).append(',').append(requestedHz ?: "").append(',').append(actualHz ?: "")
        append(',').append(dropped)
        repeat(WIDTH) { i ->
            append(',')
            if (i < values.size && values[i].isFinite()) append(values[i])
        }
    }

    fun json() = JSONObject().apply {
        put("sensor", id)
        put("timestamp_ns", timestamp)
        put("accuracy", accuracy ?: JSONObject.NULL)
        put("unit", unit)
        put("requested_hz", requestedHz ?: JSONObject.NULL)
        put("actual_hz", actualHz ?: JSONObject.NULL)
        put("dropped", dropped)
        put("values", JSONArray().apply {
            for (v in values) put(if (v.isFinite()) v else JSONObject.NULL)
        })
    }
}

/** One bounded queue per subscriber. Android reuses event arrays after each callback. */
internal class SensorBuffer(capacity: Int = 2048) {
    val samples = ArrayBlockingQueue<Reading>(capacity)
    @Volatile var open = true
        private set

    inner class Source(private val id: String, private val unit: String, private val hz: Int?) {
        private var first = 0L
        private var events = 0L
        private var dropped = 0L

        fun offer(timestamp: Long, accuracy: Int?, values: FloatArray) = synchronized(this@SensorBuffer) {
            if (!open) return@synchronized
            if (events == 0L) first = timestamp
            val rate = if (timestamp > first) events * 1e9 / (timestamp - first) else null
            events++
            val sample = Reading(id, unit, timestamp, accuracy, values.copyOf(), hz, rate, dropped)
            if (!samples.offer(sample)) dropped++
        }
    }

    @Synchronized fun close() {
        open = false
        samples.clear()
    }
}

/** Monitor JSON is an array. NDJSON and CSV stay suitable for incremental readers. */
internal class SensorOutput(private val command: SensorCommand) {
    private val array = command.op == "monitor" && command.format == "json"
    var sent = 0
        private set
    val complete get() = command.count != 0 && sent >= command.count

    fun append(out: StringBuilder, sample: Reading) {
        if (array) out.append(if (sent == 0) "[" else ",")
        if (command.format == "csv") {
            if (sent == 0) out.appendLine(Reading.header)
            out.appendLine(sample.csv())
        } else out.appendLine(sample.json())
        sent++
    }

    fun finish() = if (array && sent > 0) "]\n" else ""
}
