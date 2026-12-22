package com.vordhosbn.shellcase.usb

import java.util.UUID

/** An ID names one attachment, never a persistent vendor/product pair or a reusable bus path. */
internal data class UsbInfo(
    val id: Int, val name: String, val vidPid: String, val ports: Int,
    val access: Access = Access.OFF, val exported: Boolean = false
) {
    enum class Access { OFF, PENDING, DENIED, SHARED }
    val shared get() = access == Access.SHARED
    fun listing() = "$id\t$vidPid\t$ports\t${access.name.lowercase()}\n"
}

/** Serialized by UsbHost. Android permission alone never opts a device into guest access. */
internal class UsbAccess(info: UsbInfo) {
    var info = info
        private set
    private var request: String? = null
    private var serial: (() -> Unit)? = null

    val inUse get() = serial != null

    fun request(): String {
        check(!info.shared && request == null)
        info = info.copy(access = UsbInfo.Access.PENDING)
        return UUID.randomUUID().toString().also { request = it }
    }

    fun complete(token: String, granted: Boolean) {
        if (request != token) return
        request = null
        info = info.copy(access = if (granted) UsbInfo.Access.SHARED else UsbInfo.Access.DENIED)
    }

    fun stop() {
        request = null
        info = info.copy(access = UsbInfo.Access.OFF)
        serial?.invoke()
    }

    fun checkAvailable() {
        check(info.shared) { "Share device ${info.id} in Shellcase > Access > USB devices first." }
        check(serial == null) { "A serial session is already using this device." }
    }

    fun export(send: () -> Unit) {
        checkAvailable()
        send()
        info = info.copy(exported = true)
    }

    fun beginSerial(port: Int, cancel: () -> Unit) {
        checkAvailable()
        check(port in 0 until info.ports) { "No supported serial port at that index." }
        serial = cancel
    }

    fun endSerial() { serial = null }
}
