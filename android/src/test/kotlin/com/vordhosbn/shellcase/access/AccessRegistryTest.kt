package com.vordhosbn.shellcase.access

import com.vordhosbn.shellcase.navigation.Destination
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AccessRegistryTest {
    private class Grant(
        val destination: Destination, var mode: AccessMode, val details: AccessDetails = AccessDetails()
    ) {
        var stops = 0
        fun control() = AccessControl(destination, { mode }, { details }) {
            stops++
            mode = AccessMode.OFF
        }
    }

    @Test fun allFeaturesOpenOnAccessAndExistingDestinationsStayDistinct() {
        val groups = Destination.entries.groupBy { it.page }
        assertEquals(setOf(Destination.HOST, Destination.CONNECT, Destination.ACCESS,
            Destination.TOOLS, Destination.UBUNTU), groups.keys)
        assertEquals(setOf("access", "files", "usb", "bluetooth", "wifi", "cellular", "nfc", "gps",
            "sensors", "camera", "microphone"), groups.getValue(Destination.ACCESS).map { it.key }.toSet())
        assertEquals(Destination.ACCESS, Destination.parse("access"))
        assertEquals(Destination.TOOLS, Destination.parse("tools"))
    }

    @Test fun activeGrantsAreSeparateFromPreviewPersistentAccessAndPermission() {
        val files = AccessControl(Destination.FILES, { AccessMode.PERSISTENT },
            { AccessDetails(permission = Permission.GRANTED) })
        val camera = Grant(Destination.CAMERA, AccessMode.PREVIEW, AccessDetails(permission = Permission.GRANTED))
        val gps = Grant(Destination.GPS, AccessMode.OFF, AccessDetails(permission = Permission.REQUIRED))
        val mic = Grant(Destination.MICROPHONE, AccessMode.BACKGROUND, AccessDetails(
            permission = Permission.GRANTED, scope = "levels", description = "Private UI text"))
        val registry = AccessRegistry(listOf(files, camera.control(), gps.control(), mic.control()))
        val state = registry.snapshot()
        assertEquals(listOf(Destination.MICROPHONE), state.active.map { it.screen })
        assertEquals(1, registry.counts().total)
        assertTrue(state.entries.single { it.screen == Destination.GPS }.needsAttention)
        val reply = registry.status(listOf("status"))
        assertTrue(reply.startsWith("OK\n"))
        assertFalse(reply.contains("Private UI text"))
        val root = JSONObject(reply.substringAfter('\n'))
        assertEquals(1, root.getInt("active_count"))
        val entries = root.getJSONObject("features")
        assertEquals("persistent", entries.getJSONObject("files").getString("mode"))
        assertFalse(entries.getJSONObject("files").getBoolean("active"))
        assertEquals("granted", entries.getJSONObject("camera").getString("permission"))
        assertFalse(entries.getJSONObject("camera").getBoolean("active"))
        assertEquals("levels", entries.getJSONObject("microphone").getString("scope"))
        registry.stop()
        assertEquals(0, registry.counts().total)
        assertEquals(0, camera.stops)
        assertEquals(0, gps.stops)
        assertEquals(1, mic.stops)
    }

    @Test fun readyAndInUseAreDisjointAndCountBothKindsOfSharing() {
        val ready = Grant(Destination.GPS, AccessMode.BACKGROUND)
        val active = Grant(Destination.CELLULAR, AccessMode.ENABLED)
        val registry = AccessRegistry(listOf(ready.control(), active.control()),
            { it == Destination.CELLULAR }, { if (it == Destination.GPS) "once" else null })
        assertEquals(AccessCounts(2, 1), registry.counts())
        val result = registry.snapshot().json()
        assertEquals(1, result.getInt("ready_count"))
        assertEquals(1, result.getInt("in_use_count"))
        assertEquals(2, result.getInt("active_count"))
        val entries = result.getJSONObject("features")
        assertEquals("ready", entries.getJSONObject("gps").getString("state"))
        assertEquals("once", entries.getJSONObject("gps").getString("limit"))
        assertEquals("in_use", entries.getJSONObject("cellular").getString("state"))
        registry.stop()
        assertEquals(AccessCounts(0, 0), registry.counts())
    }

    @Test fun statusIsReadOnlyEvenWithUnexpectedInputs() {
        val wifi = Grant(Destination.WIFI, AccessMode.ENABLED)
        val registry = AccessRegistry(listOf(wifi.control()))
        for (request in listOf("", "start", "stop", "stop wifi", "stop-all", "status wifi", "status\nstop")) {
            assertTrue(registry.status(request.split(' ')).startsWith("ERR "))
        }
        assertEquals(0, wifi.stops)
        assertEquals(1, registry.counts().total)
    }

    @Test fun individualStopDoesNotAffectOtherSessionsAndBulkStopCancelsPendingStarts() {
        val wifi = Grant(Destination.WIFI, AccessMode.ENABLED)
        val cellular = Grant(Destination.CELLULAR, AccessMode.ENABLED)
        val nfc = Grant(Destination.NFC, AccessMode.VISIBLE)
        val camera = Grant(Destination.CAMERA, AccessMode.STARTING)
        val registry = AccessRegistry(listOf(wifi, cellular, nfc, camera).map { it.control() })
        assertEquals(3, registry.counts().total)
        assertTrue(registry.stop(Destination.WIFI).isEmpty())
        assertEquals(2, registry.counts().total)
        assertEquals(0, cellular.stops)
        assertEquals(0, camera.stops)
        registry.stop()
        registry.stop()
        assertEquals(0, registry.counts().total)
        assertEquals(1, camera.stops)
        assertEquals(1, nfc.stops)
        assertEquals(1, wifi.stops)
        assertEquals(1, cellular.stops)
    }

    @Test fun unavailableDetailsAndOneStopFailureDoNotHideOtherActiveGrants() {
        val usb = AccessControl(Destination.USB, { AccessMode.ENABLED },
            { error("Unavailable") }, { error("Disconnected") })
        val wifi = Grant(Destination.WIFI, AccessMode.ENABLED)
        val registry = AccessRegistry(listOf(usb, wifi.control()))
        assertFalse(registry.snapshot().entries.first().details.available)
        assertEquals(2, registry.counts().total)
        assertEquals(listOf(Destination.USB), registry.stop())
        assertEquals(1, wifi.stops)
        assertEquals(1, registry.counts().total)
    }
}
