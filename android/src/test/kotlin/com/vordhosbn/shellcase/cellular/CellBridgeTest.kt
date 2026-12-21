package com.vordhosbn.shellcase.cellular

import android.telephony.TelephonyManager
import com.vordhosbn.shellcase.runtime.RadioCommand
import com.vordhosbn.shellcase.runtime.RadioError
import com.vordhosbn.shellcase.wifi.WifiAccess
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CellBridgeTest {
    @Test fun onlyKnownCommandsAndBoundedIntervalsReachTheHost() {
        fun parse(wire: String) = RadioCommand.parse(wire.split(' '), CellHost.commands)
        assertEquals("cells cached", parse("cells cached").op)
        assertEquals(RadioCommand("monitor", 1, 0), parse("monitor 1 0"))
        CellAction.entries.forEach { assertEquals(it.command, parse(it.command).op) }
        for (invalid in listOf("monitor 1 3601", "monitor 0 1", "monitor 1 -1", "scan", "test",
            "test http://example.com", "settings data", "hotspot start", "sims number", "cells id")) {
            assertThrows(IllegalArgumentException::class.java) { parse(invalid) }
        }
    }

    @Test fun optInsAreIndependentAndEndWithTheSession() {
        val wifi = WifiAccess { 0 }
        wifi.enable()
        wifi.shareDetails(true)
        val access = CellAccess { 0 }
        assertNull(access.details)
        assertThrows(RadioError::class.java) { access.request(CellAction.MOBILE) }
        assertThrows(RadioError::class.java) { access.shareSims(true) }
        access.enable()
        val session = access.requireSession()
        access.shareSims(true)
        assertNull(access.details)
        access.shareDetails(true)
        val grant = access.details
        access.shareSims(false)
        assertSame(grant, access.details)
        access.shareSims(true)
        val request = access.request(CellAction.SETTINGS)
        access.disable()
        access.enable()
        assertFalse(access.decide(request, true))
        assertEquals(0L, session.ended.count)
        assertNotSame(session, access.requireSession())
        assertNull(access.details)
        assertNull(access.sims)
        assertNotNull(wifi.details)
    }

    @Test fun testAuthorizationExpiresAndCannotBeReplayed() {
        var clock = 0L
        val access = CellAccess { clock }
        access.enable()
        val first = access.request(CellAction.BOTH)
        assertEquals("pending", access.testStatus()?.state)
        assertThrows(RadioError::class.java) { access.request(CellAction.WIFI) }
        clock += 60_000
        assertEquals("expired", access.testStatus()?.state)
        assertFalse(access.decide(first, true))
        val second = access.request(CellAction.MOBILE)
        assertTrue(access.decide(second, false))
        assertEquals("declined", access.testStatus()?.state)
        assertFalse(access.decide(second, true))
        assertNull(access.pending())
    }

    @Test fun staleTestsCannotOverwriteCurrentResults() {
        val access = CellAccess { 0 }
        access.enable()
        val request = access.request(CellAction.WIFI)
        assertTrue(access.decide(request, true))
        assertThrows(RadioError::class.java) { access.request(CellAction.BOTH) }
        access.disable()
        access.enable()
        assertNull(access.testStatus())
        val next = access.request(CellAction.MOBILE)
        assertTrue(access.decide(next, true))
        access.finish(request, listOf(TestResult("wifi", "ok", 1, 2)))
        assertEquals("running", access.testStatus()?.state)
        access.finish(next, listOf(TestResult("cellular", "dns_failed")))
        val report = access.testStatus()!!.json()
        assertEquals("complete", report.getString("state"))
        assertEquals("cellular", report.getString("target"))
        val row = report.getJSONArray("results").getJSONObject(0)
        assertEquals("dns_failed", row.getString("status"))
        assertFalse(row.has("https_ms"))
    }

    @Test fun reportsOmitMissingMeasurementsAndKeepValidZeros() {
        val data = JSONObject().reading("missing", Int.MAX_VALUE).reading("sinr_db", 0)
            .reading("rsrp_dbm", -91).age(10, 55)
        assertFalse(data.has("missing"))
        assertEquals(0, data.getInt("sinr_db"))
        assertEquals(-91, data.getInt("rsrp_dbm"))
        assertEquals(45L, data.getLong("age_ms"))
        assertFalse(JSONObject().age(0, 100).has("age_ms"))
        assertFalse(JSONObject().age(200, 100).has("age_ms"))
        assertEquals("NR", technology(TelephonyManager.NETWORK_TYPE_NR))
        assertEquals("LTE", technology(TelephonyManager.NETWORK_TYPE_LTE))
    }
}
