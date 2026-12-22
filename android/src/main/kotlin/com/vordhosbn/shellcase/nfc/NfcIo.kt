package com.vordhosbn.shellcase.nfc

import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.Tag
import android.nfc.tech.*
import org.json.JSONObject
import java.io.IOException
import kotlin.concurrent.thread

private fun NfcCommand.message(): NdefMessage {
    val record = if (type == "uri") NdefRecord.createUri(value) else NdefRecord.createTextRecord("en", value)
    return NdefMessage(record)
}

/** Discovery metadata is available without starting tag I/O. */
internal fun NfcCommand.incompatibility(tag: Tag): String? {
    if (op == "transceive") {
        return if (tag.techList.any { it.substringAfterLast('.').equals(type, ignoreCase = true) }) null
            else "Tag does not support this technology."
    }
    val ndef = Ndef.get(tag) ?: return "Tag does not expose NDEF."
    if (!ndef.isWritable) return "Tag is read-only."
    if (message().byteArrayLength > ndef.maxSize) return "NDEF message exceeds tag capacity."
    return null
}

/** Called on the socket worker, never on the UI or Android reader callback thread. */
internal class NfcIo(
    private val session: NfcSession<Tag>, private val request: NfcRequest<Tag>,
    private val connected: () -> Boolean
) {
    private val command = request.command

    fun execute(): JSONObject {
        val tap = session.checkApproved(request)
        val tag = tap.tag
        if (!connected()) throw NfcError("NFC client disconnected.")
        val tech = when (command.type) {
            "text", "uri" -> Ndef.get(tag)
            "isodep" -> IsoDep.get(tag)
            "nfca" -> NfcA.get(tag)
            "nfcb" -> NfcB.get(tag)
            "nfcf" -> NfcF.get(tag)
            "nfcv" -> NfcV.get(tag)
            else -> null
        } ?: throw NfcError("Tag does not support this technology.")
        return tech.use {
            session.checkApproved(request) {
                // Android permits close from another thread to cancel blocking tag I/O.
                thread(name = "nfc-close", isDaemon = true) { runCatching { tech.close() } }
            }
            tech.connect()
            val result = when (tech) {
                is Ndef -> write(tech)
                is IsoDep -> exchange(tech.maxTransceiveLength, tech::transceive)
                is NfcA -> exchange(tech.maxTransceiveLength, tech::transceive)
                is NfcB -> exchange(tech.maxTransceiveLength, tech::transceive)
                is NfcF -> exchange(tech.maxTransceiveLength, tech::transceive)
                is NfcV -> exchange(tech.maxTransceiveLength, tech::transceive)
                else -> throw NfcError("Unsupported technology.")
            }
            result.put("handle", tap.handle)
        }
    }

    private fun checkReady() {
        if (!connected()) throw NfcError("NFC client disconnected.")
        session.checkApproved(request)
    }

    private fun exchange(max: Int, send: (ByteArray) -> ByteArray): JSONObject {
        if (command.payload.size > max) throw NfcError("Command exceeds Android's transceive limit.")
        checkReady()
        return JSONObject().put("response_hex", send(command.payload).hex())
    }

    private fun write(ndef: Ndef): JSONObject {
        if (!ndef.isWritable) throw NfcError("Tag is read-only.")
        val message = command.message()
        if (message.byteArrayLength > ndef.maxSize) throw NfcError("NDEF message exceeds tag capacity.")
        checkReady()
        ndef.writeNdefMessage(message)
        val actual = ndef.ndefMessage ?: throw IOException("No NDEF readback")
        if (!message.toByteArray().contentEquals(actual.toByteArray())) throw NfcError("Write verification failed. Check the tag.")
        return JSONObject().put("written_bytes", message.byteArrayLength).put("verified", true)
    }
}
