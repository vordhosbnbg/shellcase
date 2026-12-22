package com.vordhosbn.shellcase.sensors

import com.vordhosbn.shellcase.runtime.bridgeRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SensorTest {
    private fun command(request: String) = SensorCommand.parse(("$request\n").byteInputStream().bridgeRequest(575))

    @Test fun multiSensorRequestHasBoundedOptionsAndIdentifiers() {
        val cmd = command("monitor 100 0 30 10 csv accelerometer gyroscope magnetic-field")
        assertEquals(listOf("accelerometer", "gyroscope", "magnetic-field"), cmd.ids)
        assertEquals(100, cmd.hz)
        assertEquals(30, cmd.duration)
        assertEquals(10, cmd.timeout)
        assertEquals("csv", cmd.format)
        val long = "monitor 1000 100000000 86400 300 ndjson " + (1..8).joinToString(" ") { "a".repeat(62) + it }
        assertEquals(8, command(long).ids.size)
        assertThrows(IllegalArgumentException::class.java) { long.byteInputStream().bridgeRequest() }
        assertEquals("pressure", command("info pressure").ids.single())
        assertEquals("list", command("list").op)
        assertEquals("status", command("status").op)
    }

    @Test fun invalidRequestsCannotEnableSharingOrInjectColumns() {
        for (invalid in listOf("enable", "steps", "monitor", "list x", "info =bad", "info x,y",
            "read 50 0 0 30 json x", "read 50 1 1 30 json x", "read 50 1 0 30 json x y",
            "read 50 1 0 30 ndjson x", "monitor 1001 0 0 1 csv x", "monitor 0 0 0 1 csv x",
            "monitor 50 -1 0 30 json x", "monitor 50 1 0 0 json x", "monitor 50 0 0 301 csv x",
            "monitor 50 0 86401 30 csv x", "monitor 50 1 0 1 csv x x",
            "monitor 50 1 0 1 csv a b c d e f g h i", "monitor 50 1 0 1 raw x",
            "monitor 50 1 0 1 csv x\r", "info " + "x".repeat(64))) {
            assertThrows(invalid, IllegalArgumentException::class.java) { command(invalid) }
        }
    }

    @Test fun inventoryIdsAreStableSafeAndUnambiguous() {
        val id = sensorId(2, "android.sensor.magnetic_field", emptySet())
        assertEquals("magnetic-field", id)
        assertEquals("magnetic-field-3", sensorId(2, "android.sensor.magnetic_field", setOf(id, "$id-2")))
        assertEquals("sensor-65540", sensorId(65540, "", emptySet()))
        assertEquals("vendor-light-2", sensorId(65540, "=Vendor.Light,2", emptySet()))
        assertEquals("uT", sensorUnit(14))
        assertEquals("rad/s", sensorUnit(16))
        assertEquals("hPa", sensorUnit(6))
    }

    @Test fun standardAccessExcludesStepsVendorAndBiometrics() {
        val standard = SensorOptions()
        for (type in listOf(1, 2, 4, 5, 6, 8, 11, 14, 16, 17, 25, 35)) assertTrue(standard.permits(sensorGroup(type)))
        for (type in listOf(18, 19, 21, 31, 34, 999, 65536)) assertFalse(standard.permits(sensorGroup(type)))
        for (type in listOf(18, 19)) {
            assertTrue(SensorOptions(steps = true).permits(sensorGroup(type)))
            assertFalse(SensorOptions(vendor = true).permits(sensorGroup(type)))
        }
        assertTrue(SensorOptions(vendor = true).permits(sensorGroup(65536)))
        assertFalse(SensorOptions(steps = true).permits(sensorGroup(65536)))
        assertFalse(SensorOptions(true, true).permits(sensorGroup(21)))
    }

    @Test fun originalEventClockAndArraysArePreservedForEachSource() {
        val buffer = SensorBuffer()
        val a = buffer.Source("accelerometer", "m/s2", 500)
        val b = buffer.Source("pressure", "hPa", 50)
        val values = floatArrayOf(1f, 2f, 3f)
        val start = 12345678901234567L
        a.offer(start, 3, values)
        values[0] = 4f
        b.offer(start + 1, 2, floatArrayOf(1000f))
        a.offer(start + 2_000_000, 3, values)
        b.offer(start + 100_000_001, 2, floatArrayOf(1001f))
        val first = buffer.samples.remove().json()
        assertEquals(start, first.getLong("timestamp_ns"))
        assertEquals(1, first.getJSONArray("values").getInt(0))
        assertTrue(first.isNull("actual_hz"))
        assertTrue(buffer.samples.remove().json().isNull("actual_hz"))
        assertEquals(500.0, buffer.samples.remove().actualHz!!, 0.0001)
        val slower = buffer.samples.remove()
        assertEquals(50, slower.requestedHz)
        assertEquals(10.0, slower.actualHz!!, 0.0001)
    }

    @Test fun overflowIsPerSourceAndRevocationDiscardsAllPendingSamples() {
        val buffer = SensorBuffer(1)
        val a = buffer.Source("a", "lx", null)
        val b = buffer.Source("b", "hPa", 1)
        a.offer(1L, 3, floatArrayOf(1f))
        b.offer(1L, 3, floatArrayOf(1f))
        b.offer(2L, 3, floatArrayOf(1f))
        assertEquals(0L, buffer.samples.remove().dropped)
        b.offer(3L, 3, floatArrayOf(1f))
        assertEquals(2L, buffer.samples.remove().dropped)
        a.offer(2L, 3, floatArrayOf(1f))
        buffer.close()
        buffer.close()
        b.offer(4L, 3, floatArrayOf(1f))
        assertFalse(buffer.open)
        assertTrue(buffer.samples.isEmpty())
    }

    @Test fun joinedBatchesProduceOneValidArrayOrIndependentLines() {
        val sample = Reading("a", "lx", 99L, null, floatArrayOf(Float.NaN, 1f), null, null, 0)
        fun output(request: String, n: Int): String {
            val writer = SensorOutput(command(request))
            val text = StringBuilder()
            repeat(n) {
                val batch = StringBuilder()
                assertFalse(writer.complete)
                writer.append(batch, sample)
                text.append(batch)
            }
            assertTrue(writer.complete)
            return text.append(writer.finish()).toString()
        }
        val single = JSONObject(output("read 50 1 0 30 json a", 1))
        assertTrue(single.getJSONArray("values").isNull(0))
        assertTrue(single.isNull("accuracy"))
        val array = JSONArray(output("monitor 5 2 0 1 json a", 2))
        assertEquals(2, array.length())
        val lines = output("monitor 5 2 0 1 ndjson a", 2).trim().lines()
        assertEquals(2, lines.map(::JSONObject).size)
        val csv = output("monitor 5 2 0 1 csv a", 2).trim().lines()
        assertEquals(3, csv.size)
        assertTrue(csv[1].startsWith("a,99,,lx,,,0,,1.0,"))
        assertEquals(listOf(23, 23, 23), csv.map { it.split(',').size })
    }
}
