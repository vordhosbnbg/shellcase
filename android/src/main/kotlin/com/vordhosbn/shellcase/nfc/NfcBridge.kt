package com.vordhosbn.shellcase.nfc

import android.net.LocalSocket
import android.nfc.FormatException
import android.nfc.Tag
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

internal class NfcBridge(private val host: NfcHost) {
    fun serve(client: LocalSocket) {
        var started = false
        fun reply(json: JSONObject) {
            val prefix = if (started) "" else "OK\n"
            started = true
            client.outputStream.write("$prefix$json\n".toByteArray())
        }
        try {
            client.soTimeout = 5000
            val command = NfcCommand.read(client.inputStream)
            when (command.op) {
                "capabilities" -> return reply(host.capabilities())
                "status" -> return reply(host.status())
                "settings" -> return reply(host.requestSettings())
            }
            val session = host.session ?: throw NfcError("Start the reader in Shellcase > Access > NFC.")
            val peer = arrayOf(StructPollfd().apply {
                fd = client.fileDescriptor
                events = OsConstants.POLLIN.toShort()
            })
            fun connected() = Os.poll(peer, 0) == 0
            if (command.op == "write" || command.op == "transceive") {
                reply(operate(session, command, ::connected))
                return
            }
            val monitor = command.op == "monitor"
            val deadline = SystemClock.elapsedRealtime() + 1000L * command.limit
            val taps = session.subscribe()
            try {
                if (monitor) {
                    client.outputStream.write("OK\n".toByteArray())
                    started = true
                }
                var count = 0
                while (connected()) {
                    if (monitor && !session.open) return
                    session.ensureOpen()
                    if (!monitor && SystemClock.elapsedRealtime() >= deadline) throw NfcError("No tag tapped before timeout.")
                    val tap = taps.poll(200, TimeUnit.MILLISECONDS) ?: continue
                    val record = tap.json(command.op == "read")
                    session.ensureOpen()
                    reply(record)
                    if (!monitor || ++count == command.limit) return
                }
            } finally { session.unsubscribe(taps) }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (_: ErrnoException) {
            // The local peer closed its socket.
        } catch (e: Exception) {
            val message = when (e) {
                is NfcError -> e.message
                is IllegalArgumentException, is java.nio.charset.CharacterCodingException -> "Invalid NFC command or payload."
                is SecurityException -> "Android denied NFC access or the tag left the reader."
                is IOException, is FormatException -> "NFC I/O failed. Check the tag before retrying."
                else -> "NFC unavailable. Check Access > NFC."
            }
            if (!started) client.outputStream.write("ERR $message\n".toByteArray())
        }
    }

    private fun operate(session: NfcSession<Tag>, command: NfcCommand, connected: () -> Boolean): JSONObject {
        val request = session.request(command)
        var outcome = "Operation failed. Check the tag before retrying."
        try {
            var checked = false
            while (!request.decision.await(200, TimeUnit.MILLISECONDS)) {
                if (!connected()) throw NfcError("NFC client disconnected.")
                if (SystemClock.elapsedRealtime() >= request.expires) throw NfcError("NFC request expired.")
                if (!checked) request.target?.let { tap ->
                    command.incompatibility(tap.tag)?.let { throw NfcError(it) }
                    checked = true
                }
            }
            val result = NfcIo(session, request, connected).execute()
            outcome = if (command.op == "write") "Write verified." else "Command completed."
            return result
        } catch (e: NfcError) {
            outcome = e.message ?: outcome
            throw e
        } finally { session.finish(request, outcome) }
    }
}
