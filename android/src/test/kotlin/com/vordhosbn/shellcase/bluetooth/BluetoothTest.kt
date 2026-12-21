package com.vordhosbn.shellcase.bluetooth

import com.vordhosbn.shellcase.runtime.bridgeRequest
import org.junit.Assert.*
import org.junit.Test

class BluetoothTest {
    private val devices = BluetoothRegistry<String>()
    private fun command(request: String) = BluetoothCommand.parse((request + "\n").byteInputStream().bridgeRequest())

    @Test fun oneGrantAllowsPairedAndDiscoveredDevicesAndClosingItStopsAllSessions() {
        val a = devices.remember("A", "Same name", "Classic", true)
        val b = devices.remember("B", "Same name", "BLE", false)
        val closed = mutableListOf<Int>()
        assertEquals("A", devices.acquire(a.id, true) { closed.add(a.id) })
        assertEquals("B", devices.acquire(b.id, false) { closed.add(b.id) })
        assertTrue(devices.busy)
        assertTrue(devices.peers.all { it.active })
        assertThrows(IllegalStateException::class.java) { devices.acquire(a.id, true) {} }
        devices.clear()
        assertEquals(listOf(a.id, b.id), closed)
        assertFalse(devices.busy)
        assertTrue(devices.peers.isEmpty())
        assertThrows(IllegalStateException::class.java) { devices.acquire(a.id, true) {} }
    }

    @Test fun losingPairingOnlyClosesTheMatchingConnectionAndDoesNotRecycleIds() {
        val old = devices.remember("key", "serial", "Classic", true)
        val other = devices.remember("other", "BLE sensor", "BLE", true)
        var closed = false
        devices.acquire(old.id, true) { closed = true }
        devices.acquire(other.id, false) { fail("Unrelated connection closed") }
        devices.updateBonds(setOf("other"))
        assertTrue(closed)
        assertTrue(devices.peers.single().active)
        val next = devices.remember("key", "serial", "Classic", true)
        devices.release(old.id)
        assertNotEquals(old.id, next.id)
        assertThrows(IllegalStateException::class.java) { devices.acquire(next.id, false) {} }
        assertEquals("key", devices.acquire(next.id, true) {})
    }

    @Test fun discoveryPreservesPairingAndSerialStillRequiresAPairedClassicDevice() {
        val a = devices.remember("A", "Beacon\n\t\u001b\u202e", "BLE", false)
        assertEquals("1\tBLE\tnearby\tidle\tBeacon\n", a.listing())
        val b = devices.remember("B", "headset", "Dual", true)
        assertTrue(devices.remember("B", "headset", "Dual", false).paired)
        val c = devices.remember("C", "printer", "Classic", false)
        assertThrows(IllegalStateException::class.java) { devices.acquire(c.id, true) {} }
        assertThrows(IllegalStateException::class.java) { devices.acquire(a.id, true) {} }
        devices.acquire(a.id, false) {}
        assertTrue(devices.peers.first().listing().contains("\tbusy\t"))
        devices.release(a.id)
        assertEquals("A", devices.acquire(a.id, false) {})
        devices.release(a.id)
        devices.clearNearby()
        assertEquals(listOf(b.id), devices.peers.map { it.id })
        assertThrows(IllegalStateException::class.java) { devices.acquire(a.id, false) {} }
    }

    @Test fun statusReflectsActiveSessionsAndScanCapability() {
        val active = devices.remember("A", "private name", "BLE", true).copy(active = true)
        val state = BluetoothHost.State(true, true, true, true, false, null, listOf(active))
        assertEquals("1 paired · 1 in use", state.summary())
        assertEquals("supported=true access=true radio=true discovery=true scanning=false paired=1 active=1\n",
            state.status())
    }

    @Test fun cancellationAlwaysClosesResourcesIncludingLateArrivals() {
        val session = BluetoothSession()
        var count = 0
        session.onClose { error("close failed") }
        session.onClose { count++ }
        session.close()
        session.close()
        assertThrows(IllegalStateException::class.java) { session.onClose { count++ } }
        assertEquals(2, count)
        assertTrue(session.closed)
    }

    @Test fun parseStandardAndCustomUuidsAndResolveWithinService() {
        assertEquals("00001101-0000-1000-8000-00805f9b34fb", command("serial 22").service.toString())
        assertEquals(bluetoothUuid("180f"), bluetoothUuid("0000180F"))
        val custom = "12345678-1000-4000-abcd-000000000001"
        assertEquals(custom, command("serial 2 $custom").service.toString())
        val pairs = listOf("180a", "180f").map { bluetoothUuid(it) to bluetoothUuid("2a19") }
        assertThrows(IllegalStateException::class.java) { command("read 2 2a19").select(pairs) { it } }
        assertEquals(pairs.last(), command("read 2 180F/2a19").select(pairs) { it })
        assertThrows(IllegalStateException::class.java) { command("subscribe 2 abcd").select(pairs) { it } }
        assertEquals("00ff7f80\n", byteArrayOf(0, -1, 127, -128).hexLine())
    }

    @Test fun rejectInvalidRequestsIncludingGuestGrantAttempts() {
        for (request in listOf("share 1", "scan now", "paired 1", "serial -1", "read 2 /abcd",
            "subscribe 1 ffff/180f/2a19", "read 1 1-2-3-4-5", "services 3 180f", "serial 1 abc",
            "serial 2147483648", "status\r", "x".repeat(129))) {
            assertThrows(request, RuntimeException::class.java) { command(request) }
        }
        assertThrows(IllegalArgumentException::class.java) { "status".byteInputStream().bridgeRequest() }
    }

    @Test fun scanWaitersSeeCompletionAndCancellation() {
        val scan = BluetoothHost.Scan()
        val a = devices.remember("A", "Test", "Dual", false)
        scan.finish(listOf(a), null)
        assertEquals(listOf(a), scan.await())
        val cancelled = BluetoothHost.Scan()
        cancelled.finish(listOf(a), "Scan stopped")
        assertThrows(IllegalStateException::class.java) { cancelled.await() }
    }
}
