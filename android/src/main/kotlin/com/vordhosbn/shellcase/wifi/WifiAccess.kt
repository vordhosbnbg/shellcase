package com.vordhosbn.shellcase.wifi

import com.vordhosbn.shellcase.runtime.RadioAccess
import com.vordhosbn.shellcase.runtime.RadioRequest

internal enum class WifiAction(val command: String) {
    CONNECT("connect"), START("hotspot start"), STOP("hotspot stop")
}

internal typealias WifiRequest = RadioRequest<WifiAction>
internal class WifiAccess(now: () -> Long) : RadioAccess<WifiAction>("Wi-Fi", now)
