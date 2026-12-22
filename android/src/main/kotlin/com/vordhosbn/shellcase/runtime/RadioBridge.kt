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
    monitorsChanged: (() -> Unit)? = null, handle: (String) -> JSONObject
) {
    var started = false
    var monitoring: RadioAccess.Session? = null
    var lease: AutoCloseable? = null
    fun reply(json: JSONObject) {
        val prefix = if (started) "" else "OK\n"
        started = true
        client.outputStream.write("$prefix$json\n".toByteArray())
    }
    try {
        client.soTimeout = 5000
        val command = RadioCommand.parse(client.inputStream.bridgeRequest(), allowed)
        val session = access.session
        if (command.op == "capabilities") return reply(handle(command.op))
        if (session != null) {
            if (access.usage.window != null && command.op !in setOf("status", "monitor", "signal"))
                throw RadioError("Only basic monitoring was approved.")
            lease = access.usage.acquire { access.session === session }
                ?: throw RadioError("Approval ended or in use.")
        }
        if (command.op != "monitor") {
            val result = handle(command.op)
            if (session !== access.session || !access.usage.valid) throw RadioError("Access changed.")
            reply(result)
            return
        }
        if (session == null) throw RadioError("Enable access in Shellcase > Access > $label.")
        monitoring = session
        if (session.monitors.incrementAndGet() == 1) monitorsChanged?.invoke()
        val peer = arrayOf(StructPollfd().apply {
            fd = client.fileDescriptor
            events = OsConstants.POLLIN.toShort()
        })
        var sent = 0
        while (session === access.session && access.usage.valid) {
            val sample = handle("monitor")
            if (access.session !== session || !access.usage.valid) return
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
    } finally {
        if (monitoring?.monitors?.decrementAndGet() == 0) monitorsChanged?.invoke()
        lease?.close()
    }
}
