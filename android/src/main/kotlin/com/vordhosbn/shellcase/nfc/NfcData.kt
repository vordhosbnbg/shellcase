package com.vordhosbn.shellcase.nfc

import android.nfc.NdefRecord
import android.nfc.Tag
import android.nfc.tech.Ndef
import org.json.JSONArray
import org.json.JSONObject

/** Decode the NFC Forum Text RTD, preserving undecodable data as bytes in the record. */
internal fun decodeText(bytes: ByteArray): Pair<String, String>? {
    if (bytes.isEmpty()) return null
    val status = bytes[0].toInt()
    val start = 1 + (status and 0x3f)
    if (start > bytes.size || status and 0x40 != 0) return null
    val encoding = if (status and 0x80 == 0) Charsets.UTF_8 else Charsets.UTF_16
    return String(bytes, 1, start - 1, Charsets.US_ASCII) to String(bytes, start, bytes.size - start, encoding)
}

private fun NdefRecord.json(): JSONObject {
    val result = JSONObject().put("tnf", tnf.toInt()).put("type_hex", type.hex())
        .put("id_hex", id.hex()).put("payload_hex", payload.hex())
    if (tnf == NdefRecord.TNF_WELL_KNOWN && type.contentEquals(NdefRecord.RTD_TEXT)) {
        decodeText(payload)?.let { (language, text) -> result.put("language", language).put("text", text) }
    }
    if (tnf == NdefRecord.TNF_ABSOLUTE_URI ||
        (tnf == NdefRecord.TNF_WELL_KNOWN && type.contentEquals(NdefRecord.RTD_URI))) {
        result.put("uri", toUri()?.toString())
    }
    if (tnf == NdefRecord.TNF_MIME_MEDIA) result.put("mime", toMimeType())
    return result
}

internal fun Tap<Tag>.json(read: Boolean): JSONObject {
    val result = JSONObject().put("handle", handle)
        .put("uid_hex", tag.id?.takeIf { it.isNotEmpty() }?.hex())
        .put("technologies", JSONArray(tag.techList.map { it.substringAfterLast('.') }))
    val ndef = Ndef.get(tag)
    result.put("ndef", ndef != null)
    if (ndef != null) {
        val message = ndef.cachedNdefMessage
        result.put("capacity_bytes", ndef.maxSize).put("writable", ndef.isWritable)
            .put("message_bytes", message?.byteArrayLength ?: 0)
        if (read) {
            val records = JSONArray()
            message?.records?.forEach { records.put(it.json()) }
            result.put("records", records)
        }
    } else if (read) throw NfcError("Tag does not expose NDEF. Use scan for tag technologies.")
    return result
}
