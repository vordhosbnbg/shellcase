package com.vordhosbn.shellcase.wifi

import java.util.concurrent.CountDownLatch

internal enum class WifiAction(val command: String) {
    CONNECT("connect"), START("hotspot start"), STOP("hotspot stop")
}

internal class WifiRequest(val action: WifiAction, val expires: Long)

/** A new grant never revives a monitor, scan or confirmation from a previous grant. */
internal class WifiAccess(private val now: () -> Long) {
    class Session {
        val ended = CountDownLatch(1)
    }

    @Volatile var session: Session? = null
        private set
    @Volatile var details: Any? = null
        private set
    private var request: WifiRequest? = null

    @Synchronized fun enable() {
        if (session == null) session = Session()
    }

    @Synchronized fun disable() {
        request = null
        shareDetails(false)
        session?.ended?.countDown()
        session = null
    }

    @Synchronized fun shareDetails(enabled: Boolean) {
        if (enabled) {
            requireSession()
            if (details == null) details = Any()
        } else {
            details = null
        }
    }

    fun requireSession() = session ?: throw WifiError("Enable access in Shellcase > Tools > Wi-Fi.")

    @Synchronized fun pending() = request?.takeIf { it.expires > now() }

    @Synchronized fun queue(action: WifiAction): WifiRequest {
        requireSession()
        if (pending() != null) throw WifiError("A Wi-Fi request is already pending on the phone.")
        return WifiRequest(action, now() + 60_000).also { request = it }
    }

    @Synchronized fun consume(expected: WifiRequest): Boolean {
        if (pending() !== expected) return false
        request = null
        return true
    }
}
