package com.vordhosbn.shellcase.server

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.*
import org.junit.Test

class TcpForwarderTest {
    private val local = InetAddress.getByName("127.0.0.1")
    private val alternate = InetAddress.getByName("127.0.0.2")

    @Test fun forwardsBothWaysAndCutsOffOpenStreamsOnStop() {
        ServerSocket(0, 5, local).use { server ->
            server.soTimeout = 3000
            val endpoint = InetSocketAddress(alternate, server.localPort)
            val bound = CompletableFuture<InetSocketAddress>()
            val forwarder = TcpForwarder(endpoint, server.localSocketAddress as InetSocketAddress)
            val worker = thread(isDaemon = true) {
                try {
                    forwarder.serve { bound.complete(it) }
                } catch (e: SocketException) {
                    // Closing a listening socket interrupts accept().
                    bound.completeExceptionally(e)
                }
            }
            forwarder.use {
                assertEquals(endpoint, bound.get(3, TimeUnit.SECONDS))
                Socket(alternate, server.localPort).use { client ->
                    server.accept().use { upstream ->
                        client.soTimeout = 3000
                        upstream.soTimeout = 3000
                        upstream.getOutputStream().write(123)
                        assertEquals(123, client.getInputStream().read())
                        val bytes = ByteArray(65537) { it.toByte() }
                        client.getOutputStream().write(bytes)
                        client.shutdownOutput()
                        assertArrayEquals(bytes, upstream.getInputStream().readBytes())
                        upstream.getOutputStream().write(42)
                        assertEquals(42, client.getInputStream().read())
                    }
                }
                Socket(alternate, server.localPort).use { client ->
                    server.accept().use { upstream ->
                        client.soTimeout = 3000
                        upstream.soTimeout = 3000
                        forwarder.close()
                        assertEquals(-1, client.getInputStream().read())
                        assertEquals(-1, upstream.getInputStream().read())
                    }
                }
                worker.join(3000)
                assertFalse(worker.isAlive)
                assertThrows(IOException::class.java) { Socket(alternate, server.localPort).close() }
                // The original loopback service is still available.
                Socket(local, server.localPort).use { server.accept().close() }
            }
        }
    }

    @Test fun reportsRefusedLoopbackConnectionToHealthMonitor() {
        // Reserve a port without listening, so connecting must fail.
        Socket().use { target ->
            target.bind(InetSocketAddress(local, 0))
            val bound = CompletableFuture<InetSocketAddress>()
            val failed = CompletableFuture<Unit>()
            TcpForwarder(InetSocketAddress(alternate, 0), target.localSocketAddress as InetSocketAddress) {
                failed.complete(Unit)
            }.use { forwarder ->
                thread(isDaemon = true) {
                    try {
                        forwarder.serve { bound.complete(it) }
                    } catch (e: SocketException) {
                        bound.completeExceptionally(e)
                    }
                }
                Socket().use { client ->
                    client.connect(bound.get(3, TimeUnit.SECONDS))
                    failed.get(3, TimeUnit.SECONDS)
                }
            }
        }
    }

    @Test fun refusesWildcardAndNonLoopbackTargetsAndNeverFallsBackOnConflict() {
        val loopback = InetSocketAddress(local, 0)
        val wildcard = InetSocketAddress(0)
        assertThrows(IllegalArgumentException::class.java) { TcpForwarder(wildcard, loopback).serve {} }
        assertThrows(IllegalArgumentException::class.java) { TcpForwarder(loopback, wildcard).serve {} }
        ServerSocket(0, 5, local).use { server ->
            val busy = server.localSocketAddress as InetSocketAddress
            assertThrows(IOException::class.java) {
                TcpForwarder(busy, loopback).serve { fail("Unexpected fallback listener") }
            }
        }
        TcpForwarder(loopback, loopback).apply {
            close()
            serve { fail("Started after cancellation") }
        }
    }
}
