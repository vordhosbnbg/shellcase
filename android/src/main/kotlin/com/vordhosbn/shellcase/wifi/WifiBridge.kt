package com.vordhosbn.shellcase.wifi

import android.net.LocalSocket
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import com.vordhosbn.shellcase.runtime.bridgeRequest
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal data class WifiCommand(val op: String, val interval: Int = 0, val count: Int = 1) {
    companion object {
        fun parse(fields: List<String>): WifiCommand {
            if (fields.size == 3 && fields[0] == "monitor") {
                val interval = fields[1].toIntOrNull()
                val count = fields[2].toIntOrNull()
                require(interval != null && interval in 1..60 && count != null && count in 0..3600)
                return WifiCommand("monitor", interval, count)
            }
            val op = fields.joinToString(" ")
            require(op in setOf("status", "capabilities", "scan", "scan cached", "channels",
                "connect", "hotspot status", "hotspot start", "hotspot stop"))
            return WifiCommand(op)
        }
    }
}

internal class WifiBridge(private val host: WifiHost) {
    fun serve(client: LocalSocket) {
        var started = false
        fun reply(json: JSONObject) {
            val prefix = if (started) "" else "OK\n"
            started = true
            client.outputStream.write("$prefix$json\n".toByteArray())
        }
        try {
            client.soTimeout = 5000
            val command = WifiCommand.parse(client.inputStream.bridgeRequest())
            when (command.op) {
                "capabilities" -> reply(host.capabilities())
                "status" -> reply(host.status())
                "scan", "scan cached", "channels" -> reply(host.scan(command.op))
                "hotspot status" -> reply(host.hotspotStatus())
                "monitor" -> {
                    val session = host.access.requireSession()
                    val peer = arrayOf(StructPollfd().apply {
                        fd = client.fileDescriptor
                        events = OsConstants.POLLIN.toShort()
                    })
                    var sent = 0
                    while (true) {
                        val sample = host.status()
                        if (host.access.session !== session) return
                        reply(sample)
                        if (++sent == command.count) return
                        // Reclaim a disconnected guest's bridge slot even with a long interval.
                        repeat(command.interval) {
                            if (session.ended.await(1, TimeUnit.SECONDS) || Os.poll(peer, 0) != 0) return
                        }
                    }
                }
                else -> reply(host.request(WifiAction.entries.single { it.command == command.op }))
            }
        } catch (e: RuntimeException) {
            val message = when (e) {
                is WifiError -> e.message
                is SecurityException -> "Android denied access. Check permissions and keep Shellcase in the foreground."
                is IllegalArgumentException -> "Invalid Wi-Fi command."
                else -> "Wi-Fi unavailable. Check Tools > Wi-Fi."
            }
            if (!started) client.outputStream.write("ERR $message\n".toByteArray())
        } catch (_: ErrnoException) {
            // The local socket is no longer usable.
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }
}

internal class WifiError(message: String) : IllegalStateException(message)
