package com.vordhosbn.shellcase.usb

import android.net.LocalSocket
import android.os.ParcelFileDescriptor
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.vordhosbn.shellcase.runtime.bridgeRequest
import com.vordhosbn.shellcase.runtime.listenLocal
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** One bounded ASCII request, then either a listing, one SCM_RIGHTS descriptor, or a byte stream. */
internal class UsbBridge(private val host: UsbHost) {
    fun listen() = listenLocal("usb", ::serve)

    private fun serve(client: LocalSocket) {
        client.soTimeout = 5000
        val input = client.inputStream
        val output = client.outputStream
        var started = false
        fun ok() {
            started = true
            output.write("OK\n".toByteArray())
        }
        try {
            val fields = input.bridgeRequest()
            when (fields.first()) {
                "LIST" -> {
                    require(fields.size == 1)
                    val devices = host.devices()
                    ok()
                    output.write("ID\tVID:PID\tPORTS\tACCESS\n".toByteArray())
                    for (device in devices) output.write(device.listing().toByteArray())
                }
                "OPEN" -> {
                    require(fields.size == 2)
                    host.export(fields[1].toInt()) { fd ->
                        ParcelFileDescriptor.fromFd(fd).use {
                            client.setFileDescriptorsForSend(arrayOf(it.fileDescriptor))
                            try { ok() } finally { client.setFileDescriptorsForSend(null) }
                        }
                    }
                }
                "SERIAL" -> {
                    require(fields.size == 4)
                    val baud = fields[3].toInt()
                    require(baud in 1..4_000_000) { "Invalid baud rate." }
                    val closed = AtomicBoolean()
                    fun cancel() {
                        if (closed.getAndSet(true)) return
                        runCatching { client.shutdownInput() }
                        runCatching { client.shutdownOutput() }
                    }
                    host.serial(fields[1].toInt(), fields[2].toInt(), baud, ::cancel) { port ->
                        client.soTimeout = 0
                        ok()
                        relay(port, client, closed, ::cancel)
                    }
                }
                else -> error("Unknown USB request.")
            }
        } catch (e: Exception) {
            // Never mix a diagnostic with serial data or send a second response.
            if (!started) {
                val message = e.message.orEmpty().take(180).filter { it in ' '..'~' }.ifBlank { "USB request failed." }
                output.write("ERR $message\n".toByteArray())
            }
        }
    }

    private fun relay(port: UsbSerialPort, client: LocalSocket, closed: AtomicBoolean, cancel: () -> Unit) {
        val reader = thread(name = "usb-serial-read", isDaemon = true) {
            try {
                val buffer = ByteArray(4096)
                while (!closed.get()) {
                    val count = port.read(buffer, 250)
                    if (count > 0) client.outputStream.write(buffer, 0, count)
                }
            } catch (_: Exception) {
                // Detach and guest exit can interrupt either direction.
            } finally { cancel() }
        }
        try {
            val buffer = ByteArray(4096)
            while (!closed.get()) {
                val count = client.inputStream.read(buffer)
                if (count < 0 || closed.get()) break
                port.write(buffer, count, 2000)
            }
        } finally {
            cancel()
            reader.join(1000)
        }
    }
}
