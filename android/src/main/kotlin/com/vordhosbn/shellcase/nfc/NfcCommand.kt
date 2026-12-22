package com.vordhosbn.shellcase.nfc

import com.vordhosbn.shellcase.runtime.bridgeRequest
import java.io.DataInputStream
import java.io.InputStream
import java.net.URI

internal class NfcError(message: String) : IllegalStateException(message)

internal class NfcCommand(
    val op: String, val limit: Int = 0, val type: String = "", val handle: Int = 0,
    val payload: ByteArray = byteArrayOf()
) {
    val value get() = payload.decodeToString(throwOnInvalidSequence = true)

    companion object {
        fun read(input: InputStream): NfcCommand {
            val fields = input.bridgeRequest()
            val op = fields.first()
            when (op) {
                "capabilities", "status", "settings" -> {
                    require(fields.size == 1)
                    return NfcCommand(op)
                }
                "scan", "read", "monitor" -> {
                    require(fields.size == 2)
                    val limit = fields[1].toInt()
                    require(if (op == "monitor") limit in 0..3600 else limit in 1..120)
                    return NfcCommand(op, limit)
                }
                "write", "transceive" -> {
                    require(fields.size == 4)
                    val type = fields[1]
                    val handle = fields[2].toInt()
                    val size = fields[3].toInt()
                    require(handle >= 0 && size in 1..4096)
                    require(if (op == "write") type in setOf("text", "uri")
                        else type in setOf("isodep", "nfca", "nfcb", "nfcf", "nfcv"))
                    val bytes = ByteArray(size)
                    DataInputStream(input).readFully(bytes)
                    val command = NfcCommand(op, type = type, handle = handle, payload = bytes)
                    if (op == "write") {
                        val value = command.value
                        require(value.none { it.isISOControl() && it !in "\n\r\t" })
                        if (type == "uri") {
                            val uri = URI.create(value)
                            require(uri.scheme?.lowercase() in setOf("http", "https") &&
                                uri.host != null && uri.userInfo == null)
                        }
                    }
                    return command
                }
                else -> throw NfcError("Unknown NFC command.")
            }
        }
    }
}

internal fun ByteArray.hex() = buildString(size * 2) {
    val digits = "0123456789abcdef"
    for (value in this@hex) {
        append(digits[(value.toInt() ushr 4) and 15])
        append(digits[value.toInt() and 15])
    }
}
