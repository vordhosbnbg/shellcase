package com.vordhosbn.shellcase.sensors

import android.net.LocalSocket
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import com.vordhosbn.shellcase.runtime.bridgeRequest
import org.json.JSONArray
import java.util.concurrent.TimeUnit

internal class SensorBridge(private val host: SensorHost) {
    fun serve(client: LocalSocket) {
        var started = false
        fun reply(data: String) {
            val prefix = if (started) "" else "OK\n"
            started = true
            client.outputStream.write("$prefix$data".toByteArray())
        }
        try {
            client.soTimeout = 5000
            val command = SensorCommand.parse(client.inputStream.bridgeRequest(575))
            when (command.op) {
                "status" -> return reply(host.status().toString() + "\n")
                "list" -> return reply(JSONArray(host.entries.values.map { it.info() }).toString() + "\n")
                "info" -> return reply(host.entry(command.ids.single()).info().toString() + "\n")
            }
            val session = host.session ?: throw SensorError("Start sharing in Shellcase > Access > Sensors.")
            val entries = command.ids.map(host::entry)
            val steps = entries.any { it.group == SensorGroup.STEPS }
            val peer = arrayOf(StructPollfd().apply {
                fd = client.fileDescriptor
                events = OsConstants.POLLIN.toShort()
            })
            val output = SensorOutput(command)
            session.checkAccess(entries)
            val lease = host.usage.acquire { host.session === session } ?: throw SensorError("Approval ended or in use.")
            lease.use {
                session.subscribe(entries, command.hz).use { sub ->
                    val start = SystemClock.elapsedRealtime()
                    val timeout = start + command.timeout * 1000L
                    val end = if (command.duration == 0) Long.MAX_VALUE else start + command.duration * 1000L
                    fun active() = host.session === session && host.usage.valid && sub.buffer.open && (!steps || host.activityGranted)
                    while (!output.complete && active() && Os.poll(peer, 0) == 0) {
                        val now = SystemClock.elapsedRealtime()
                        if (!started && now >= minOf(end, timeout)) throw SensorError("No sensor event before timeout.")
                        if (now >= end) break
                        val wait = minOf(200L, end - now, if (started) Long.MAX_VALUE else timeout - now)
                        var event = sub.buffer.samples.poll(wait, TimeUnit.MILLISECONDS) ?: continue
                        // Amortize socket writes at IMU rates without holding a slow sensor for a whole batch.
                        val batch = StringBuilder()
                        val flush = minOf(end, SystemClock.elapsedRealtime() + 15L)
                        val limit = output.sent + 64
                        while (true) {
                            output.append(batch, event)
                            if (output.complete || output.sent == limit) break
                            val left = flush - SystemClock.elapsedRealtime()
                            if (left <= 0) break
                            event = sub.buffer.samples.poll(left, TimeUnit.MILLISECONDS) ?: break
                        }
                        if (!active()) break
                        reply(batch.toString())
                    }
                    if (!started) throw SensorError("Sensor sharing ended.")
                    if (output.finish().isNotEmpty()) reply(output.finish())
                }
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (_: ErrnoException) {
            // Guest disconnected.
        } catch (e: RuntimeException) {
            val reason = when (e) {
                is SensorError -> e.message
                is IllegalArgumentException -> "Invalid sensor command."
                is SecurityException -> "Android denied this sensor. Check access in Shellcase > Access > Sensors."
                else -> "Sensor unavailable. Check Shellcase > Access > Sensors."
            }
            if (!started) client.outputStream.write("ERR $reason\n".toByteArray())
        }
    }
}
