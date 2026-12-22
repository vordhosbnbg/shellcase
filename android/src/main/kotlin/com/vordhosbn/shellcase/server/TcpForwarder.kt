package com.vordhosbn.shellcase.server

import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** One TCP listener for both T3 HTTP and WebSocket traffic. No protocol or credential parsing. */
internal class TcpForwarder(
    private val listen: InetSocketAddress,
    private val target: InetSocketAddress,
    private val onConnectFailure: () -> Unit = {}
) : AutoCloseable {
    private var listener: ServerSocket? = null
    private val clients = mutableSetOf<Connection>()
    private var closed = false

    /** Run on a worker. Publish the address only once the OS has accepted the bind. */
    fun serve(ready: (InetSocketAddress) -> Unit) {
        require(!listen.isUnresolved && !listen.address.isAnyLocalAddress && target.address?.isLoopbackAddress == true)
        val socket = synchronized(this) {
            if (closed) return
            check(listener == null)
            ServerSocket().also { listener = it }
        }
        try {
            socket.reuseAddress = true
            socket.bind(listen)
            ready(socket.localSocketAddress as InetSocketAddress)
            while (!socket.isClosed) {
                val connection = Connection(socket.accept())
                val accepted = synchronized(this) {
                    !closed && clients.size < MAX_CLIENTS && clients.add(connection)
                }
                if (accepted) thread(name = "T3 direct client") { connection.run() }
                else connection.close()
            }
        } finally {
            close()
        }
    }

    override fun close() {
        val pending = synchronized(this) {
            if (closed) return
            closed = true
            clients.toList()
        }
        runCatching { listener?.close() }
        pending.forEach { it.close() }
    }

    private inner class Connection(private val client: Socket) : AutoCloseable {
        private val server = Socket()

        fun run() {
            try {
                server.connect(target, 3_000)
                server.tcpNoDelay = true
                client.tcpNoDelay = true
                thread(name = "T3 direct upload") { pump(client, server) }
                pump(server, client)
            } catch (_: IOException) {
                if (!server.isConnected && !server.isClosed) onConnectFailure()
            } finally {
                close()
                synchronized(this@TcpForwarder) { clients.remove(this) }
            }
        }

        private fun pump(from: Socket, to: Socket) {
            try {
                from.getInputStream().copyTo(to.getOutputStream(), 32 * 1024)
                // A TCP half-close still allows the peer to finish its response.
                to.shutdownOutput()
            } catch (_: IOException) {
                close()
            }
        }

        override fun close() {
            runCatching { client.close() }
            runCatching { server.close() }
        }
    }

    private companion object {
        const val MAX_CLIENTS = 24
    }
}
