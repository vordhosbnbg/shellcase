package com.vordhosbn.shellcase.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.net.LocalSocket
import com.vordhosbn.shellcase.runtime.bridgeRequest
import java.io.IOException
import java.util.UUID
import kotlin.concurrent.thread

internal class BluetoothBridge(private val context: Context, private val host: BluetoothHost) {
    fun serve(client: LocalSocket) {
        var started = false
        val output = client.outputStream
        fun send(text: String) = output.write(text.toByteArray())
        fun ready() {
            started = true
            send("OK\n")
        }
        try {
            client.soTimeout = 5000
            val command = BluetoothCommand.parse(client.inputStream.bridgeRequest())
            when (command.op) {
                "status" -> {
                    val state = host.state()
                    ready()
                    send(state.status())
                }
                "paired", "scan" -> {
                    val peers = if (command.op == "scan") host.startScan().await() else host.paired()
                    ready()
                    send("ID\tTYPE\tSOURCE\tSTATE\tNAME\n")
                    peers.forEach { send(it.listing()) }
                }
                else -> {
                    val session = BluetoothSession()
                    val device = host.acquire(command, session::close)
                    try {
                        client.soTimeout = 0
                        session.onClose {
                            runCatching { client.shutdownInput() }
                            if (started) runCatching { client.shutdownOutput() }
                        }
                        if (command.op == "serial") {
                            serial(client, device, checkNotNull(command.service), session, ::ready)
                        } else {
                            // Even a completely silent subscription must end on guest exit.
                            thread(name = "bt-peer", isDaemon = true) {
                                try { client.inputStream.read() } catch (_: IOException) {
                                    // Peer closed.
                                } finally { session.close() }
                            }
                            GattSession().run(context, device, command, session, ::ready, ::send)
                        }
                    } finally {
                        session.close()
                        host.release(command.id)
                    }
                }
            }
        } catch (e: Exception) {
            if (!started) {
                val reason = when (e) {
                    is SecurityException -> "Bluetooth permission denied. Check Access > Bluetooth."
                    is IllegalStateException, is IllegalArgumentException -> e.message
                    else -> "Bluetooth connection failed. Check range, pairing and service support."
                }
                send("ERR ${reason.orEmpty().filter { it in ' '..'~' }.take(180)}\n")
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun serial(
        client: LocalSocket, device: BluetoothDevice, service: UUID,
        session: BluetoothSession, ready: () -> Unit
    ) {
        val socket = device.createRfcommSocketToServiceRecord(service)
        session.onClose { socket.close() }
        socket.connect()
        ready()
        thread(name = "bt-rfcomm-read", isDaemon = true) {
            try {
                socket.inputStream.copyTo(client.outputStream)
            } catch (_: IOException) {
                // A disconnect in either direction ends the session.
            } finally { session.close() }
        }
        client.inputStream.copyTo(socket.outputStream)
    }
}
