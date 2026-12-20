package com.vordhosbn.shellcase.server

import com.vordhosbn.shellcase.server.DirectRoute.Transport
import java.net.InetAddress
import org.junit.Assert.*
import org.junit.Test

class DirectSharingTest {
    private fun route(ip: String, kind: Transport = Transport.WIFI, network: Long = 1) =
        DirectRoute.privateAddress(network, "dev$network", kind, InetAddress.getByName(ip))

    private val wifi = requireNotNull(route("192.168.1.5"))
    private val vpn = requireNotNull(route("10.0.0.6", Transport.VPN, 2))

    private class Listener(val result: (Boolean) -> Unit) : AutoCloseable {
        var closed = false
        override fun close() { closed = true }
    }

    private val listeners = mutableListOf<Listener>()
    private val sharing = DirectSharing({ _, result -> Listener(result).also { listeners.add(it) } }, {})

    @Test fun onlyPrivateIpv4AndVpnSharedAddressesAreOffered() {
        for (ip in listOf("0.0.0.0", "127.0.0.1", "169.254.1.2", "8.8.8.8", "172.32.0.1",
            "100.63.255.255", "100.128.0.0", "224.1.1.1", "::1", "fd00::1")) {
            for (kind in Transport.entries) assertNull(ip, route(ip, kind))
        }
        for (ip in listOf("100.64.0.1", "100.127.255.254")) {
            assertNull(route(ip))
            assertNotNull(route(ip, Transport.VPN))
        }
        assertNotNull(route("172.31.0.1"))
        assertNull(DirectRoute.privateAddress(1, "", Transport.WIFI, wifi.address))
    }

    @Test fun switchClosesOldListenerAndIgnoresLateCallbacksEvenAfterReselecting() {
        sharing.update(listOf(wifi, wifi, vpn))
        assertEquals(2, sharing.state.available.size)
        assertEquals(T3Server.ADDRESS, sharing.state.pairingUrl)
        assertTrue(listeners.isEmpty())
        sharing.select(wifi)
        assertNull(sharing.state.pairingUrl)
        listeners[0].result(true)
        assertEquals("http://192.168.1.5:39853", sharing.state.pairingUrl)
        sharing.select(vpn)
        assertTrue(listeners[0].closed)
        sharing.select(wifi)
        assertTrue(listeners[1].closed)
        listeners[1].result(true)
        assertNull(sharing.state.pairingUrl)
        listeners[2].result(true)
        listeners[0].result(false)
        assertEquals(wifi, sharing.state.active)
        sharing.stop()
        assertTrue(listeners[2].closed)
        assertEquals(T3Server.ADDRESS, sharing.state.pairingUrl)
    }

    @Test fun lossOrReassignmentRequiresFreshConsentEvenAtTheSameAddress() {
        sharing.update(listOf(wifi, vpn))
        sharing.select(wifi)
        listeners.single().result(true)
        sharing.update(listOf(wifi))
        assertFalse(listeners.single().closed)
        val replacement = requireNotNull(route(wifi.host, network = 3))
        sharing.update(listOf(replacement))
        assertTrue(listeners.single().closed)
        assertNotNull(sharing.state.notice)
        assertEquals(T3Server.ADDRESS, sharing.state.pairingUrl)
        sharing.select(wifi)
        sharing.update(listOf(wifi, replacement))
        assertTrue(sharing.state.available.isEmpty())
        sharing.update(listOf(wifi))
        assertEquals(1, listeners.size)
        assertNull(sharing.state.active)
    }

    @Test fun losingAnActiveSocketBeforeTheNetworkCallbackIsNotABindFailure() {
        sharing.update(listOf(wifi))
        sharing.select(wifi)
        listeners.single().result(true)
        listeners.single().result(false)
        sharing.update(emptyList())
        val socketFirst = sharing.state
        assertEquals(T3Server.ADDRESS, socketFirst.pairingUrl)
        assertTrue(socketFirst.notice!!.contains("Sharing stopped"))

        sharing.update(listOf(wifi))
        sharing.select(wifi)
        listeners.last().result(true)
        sharing.update(emptyList())
        listeners.last().result(false)
        assertEquals(socketFirst, sharing.state)
    }

    @Test fun pendingBindIsCancelledOnLossAndFailureReturnsToLoopback() {
        sharing.update(listOf(vpn))
        sharing.select(vpn)
        sharing.update(emptyList())
        listeners[0].result(true)
        assertTrue(listeners[0].closed)
        assertEquals(T3Server.ADDRESS, sharing.state.pairingUrl)
        sharing.update(listOf(vpn))
        sharing.select(vpn)
        listeners[1].result(false)
        assertTrue(listeners[1].closed)
        assertTrue(sharing.state.notice!!.contains("Cannot share"))
        assertEquals(T3Server.ADDRESS, sharing.state.pairingUrl)
        sharing.select(vpn)
        sharing.close()
        listeners[2].result(true)
        assertTrue(listeners[2].closed)
        assertEquals(DirectSharing.State(), sharing.state)
    }
}
