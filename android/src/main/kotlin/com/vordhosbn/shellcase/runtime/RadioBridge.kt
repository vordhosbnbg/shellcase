package com.vordhosbn.shellcase.runtime

import android.net.LocalSocket
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Only deliberately user-facing messages may cross the socket on failure. */
internal class RadioError(message: String) : IllegalStateException(message)

internal data class RadioCommand(val op: String, val interval: Int = 0, val count: Int = 1) {
    companion object {
        fun parse(fields: List<String>, allowed: Set<String>): RadioCommand {
            if (fields.size == 3 && fields[0] == "monitor") {
                val interval = fields[1].toIntOrNull()
                val count = fields[2].toIntOrNull()
                require(interval != null && interval in 1..60 && count != null && count in 0..3600)
                return RadioCommand("monitor", interval, count)
            }
            val op = fields.joinToString(" ")
            require(op in allowed)
            return RadioCommand(op)
        }
    }
}

/** One JSON reply, or a stream bound to the exact access grant that started it. */
internal fun serveRadio(
    client: LocalSocket, label: String, access: RadioAccess<*>, allowed: Set<String>,
    handle: (String) -> JSONObject
) {
    var started = false
    fun reply(json: JSONObject) {
        val prefix = if (started) "" else "OK\n"
        started = true
        client.outputStream.write("$prefix$json\n".toByteArray())
    }
    try {
        client.soTimeout = 5000
        val command = RadioCommand.parse(client.inputStream.bridgeRequest(), allowed)
        if (command.op != "monitor") {
            reply(handle(command.op))
            return
        }
        val session = access.requireSession()
        val peer = arrayOf(StructPollfd().apply {
            fd = client.fileDescriptor
            events = OsConstants.POLLIN.toShort()
        })
        var sent = 0
        while (true) {
            val sample = handle("monitor")
            if (access.session !== session) return
            reply(sample)
            if (++sent == command.count) return
            // Reclaim a disconnected guest's bridge slot even with a long interval.
            repeat(command.interval) {
                if (session.ended.await(1, TimeUnit.SECONDS) || Os.poll(peer, 0) != 0) return
            }
        }
    } catch (e: RuntimeException) {
        val message = when (e) {
            is RadioError -> e.message
            is SecurityException -> "Android denied access. Check permissions and keep Shellcase in the foreground."
            is IllegalArgumentException -> "Invalid $label command."
            else -> "$label unavailable. Check Access > $label."
        }
        if (!started) client.outputStream.write("ERR $message\n".toByteArray())
    } catch (_: ErrnoException) {
        // The local socket is no longer usable.
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
    }
}
