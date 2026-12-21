package com.vordhosbn.shellcase.wifi

import com.vordhosbn.shellcase.runtime.RadioCommand
import com.vordhosbn.shellcase.runtime.RadioError
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WifiTest {
    private fun parse(fields: List<String>) = RadioCommand.parse(fields, WifiBridge.commands)

    @Test fun boundedRequestsOnly() {
        assertEquals(RadioCommand("monitor", 60, 0), parse(listOf("monitor", "60", "0")))
        assertEquals(RadioCommand("monitor", 1, 3600), parse(listOf("monitor", "1", "3600")))
        for (invalid in listOf("monitor", "monitor 0 2", "monitor 61 2", "monitor 1 -1", "monitor 2 3601",
            "monitor x 5", "hotspot", "hotspot on", "connect network secret", "scan now", "status extra")) {
            assertThrows(IllegalArgumentException::class.java) { parse(invalid.split(' ')) }
        }
    }

    @Test fun grantIsRevokedAndCannotBeReused() {
        val access = WifiAccess { 0 }
        assertThrows(RadioError::class.java) { access.queue(WifiAction.CONNECT) }
        assertThrows(RadioError::class.java) { access.shareDetails(true) }
        access.enable()
        val session = access.requireSession()
        assertNull(access.details)
        access.shareDetails(true)
        val details = access.details
        access.shareDetails(false)
        assertNull(access.details)
        assertSame(session, access.requireSession())
        val pending = access.queue(WifiAction.START)
        access.disable()
        access.enable()
        assertNull(access.details)
        assertNotNull(details)
        assertEquals(0L, session.ended.count)
        assertNotSame(session, access.requireSession())
        assertFalse(access.consume(pending))
    }

    @Test fun confirmationsAreExclusiveSingleUseAndExpire() {
        var clock = 10L
        val access = WifiAccess { clock }
        access.enable()
        val first = access.queue(WifiAction.CONNECT)
        assertThrows(RadioError::class.java) { access.queue(WifiAction.START) }
        clock += 59_999
        assertSame(first, access.pending())
        clock++
        assertNull(access.pending())
        val second = access.queue(WifiAction.CONNECT)
        assertFalse(access.consume(first))
        assertTrue(access.consume(second))
        assertFalse(access.consume(second))
    }

    @Test fun namesRequireOptInAndDoNotBreakJsonLines() {
        val name = "bad\"name\n{\"access\":true}\u001b[1m"
        assertEquals(0, JSONObject().identity(name, "11:22", false).length())
        assertEquals(0, JSONObject().identity("<unknown ssid>", "02:00:00:00:00:00", true).length())
        val data = JSONObject().identity(name, "11:22", true).toString()
        assertFalse(data.contains('\n'))
        assertFalse(data.contains('\u001b'))
        assertEquals(name, JSONObject(data).getString("ssid"))
    }

    @Test fun channelMappingAndCachedReport() {
        for ((mhz, expected) in mapOf(2412 to 1, 2484 to 14, 5180 to 36, 5935 to 2, 5955 to 1,
            7115 to 233, 58320 to 1, 69120 to 6, 0 to null, 2413 to null)) {
            assertEquals(expected, channel(mhz))
        }
        val point = AccessPoint("private", "01:23", 2412, "20", -80, "[WPA2]", 1_000_000L)
        val points = listOf(point, point.copy(rssi = -46), point.copy(mhz = 5955))
        val report = scanReport(points, true, true, 2_500_000L)
        assertFalse(report.toString().contains("private"))
        assertFalse(report.toString().contains("01:23"))
        val channels = report.getJSONArray("channels")
        assertEquals(2, channels.length())
        assertEquals(2, channels.getJSONObject(0).getInt("access_points"))
        assertEquals(-46, channels.getJSONObject(0).getInt("strongest_dbm"))
        val networks = scanReport(points, true, false, 2_500_000L).getJSONArray("networks")
        assertEquals(1500L, networks.getJSONObject(0).getLong("age_ms"))
        assertEquals(-46, networks.getJSONObject(0).getInt("rssi_dbm"))
    }
}
