package com.vordhosbn.shellcase.gps

import android.net.LocalSocket
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import com.vordhosbn.shellcase.runtime.bridgeRequest
import java.util.concurrent.TimeUnit

internal class GpsBridge(private val host: GpsHost) {
    fun serve(client: LocalSocket) {
        var started = false
        fun reply(line: String, newline: String = "\n") {
            val prefix = if (started) "" else "OK\n"
            started = true
            client.outputStream.write("$prefix$line$newline".toByteArray())
        }
        try {
            client.soTimeout = 5000
            val command = GpsCommand.parse(client.inputStream.bridgeRequest())
            when (command.op) {
                "status" -> return reply(host.status().toString())
                "capabilities" -> return reply(host.capabilities().toString())
                "settings" -> return reply(host.requestSettings().toString())
            }
            val receiver = host.receiver ?: throw GpsError("Start sharing in Shellcase > Access > GPS.")
            val peer = arrayOf(StructPollfd().apply {
                fd = client.fileDescriptor
                events = OsConstants.POLLIN.toShort()
            })
            val deadline = SystemClock.elapsedRealtime() + command.timeout * 1000L
            val newline = if (command.feed == Feed.NMEA) "\r\n" else "\n"
            if (!host.authorized(receiver)) throw GpsError("GPS sharing ended.")
            val lease = host.usage.acquire { host.receiver === receiver } ?: throw GpsError("Approval ended or in use.")
            lease.use {
                receiver.subscribe(command).use { subscription ->
                    var sent = 0
                    while (Os.poll(peer, 0) == 0) {
                        if (!receiver.session.open || !host.usage.valid) throw GpsError("GPS sharing ended.")
                        if (!started && SystemClock.elapsedRealtime() >= deadline)
                            throw GpsError("Timed out waiting for GPS data. Check sky visibility and receiver support.")
                        val sample = subscription.samples.poll(250, TimeUnit.MILLISECONDS) ?: continue
                        val line = sample.line()
                        if (!host.authorized(receiver)) throw GpsError("GPS sharing ended.")
                        reply(line, newline)
                        if (++sent == command.count) return
                    }
                }
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (_: ErrnoException) {
            // Guest closed its socket.
        } catch (e: RuntimeException) {
            val reason = when (e) {
                is GpsError -> e.message
                is IllegalArgumentException -> "Invalid GPS command."
                is SecurityException -> "Check precise location access in Shellcase > Access > GPS."
                else -> "GPS unavailable. Check Shellcase > Access > GPS."
            }
            if (!started) client.outputStream.write("ERR $reason\n".toByteArray())
        }
    }
}
