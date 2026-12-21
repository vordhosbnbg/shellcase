package com.vordhosbn.shellcase.wifi

import android.net.LocalSocket
import com.vordhosbn.shellcase.runtime.serveRadio

internal class WifiBridge(private val host: WifiHost) {
    companion object {
        val commands = setOf("status", "capabilities", "scan", "scan cached", "channels",
            "connect", "hotspot status", "hotspot start", "hotspot stop")
    }

    fun serve(client: LocalSocket) = serveRadio(client, "Wi-Fi", host.access, commands) { op ->
        when (op) {
            "capabilities" -> host.capabilities()
            "status", "monitor" -> host.status()
            "scan", "scan cached", "channels" -> host.scan(op)
            "hotspot status" -> host.hotspotStatus()
            else -> host.request(WifiAction.entries.single { it.command == op })
        }
    }
}
