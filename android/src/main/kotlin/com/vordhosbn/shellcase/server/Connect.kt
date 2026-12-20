package com.vordhosbn.shellcase.server

/** Main-thread presentation of account authorization, host registration and tunnel health. */
internal class Connect {
    enum class Phase(val title: String) {
        UNKNOWN("Checking connection"), OFF("Not linked"), AUTHORIZING("Linking account"),
        APPROVAL("Awaiting authorization"), INSTALL("Relay required"), RESTART("Restart required"),
        STOPPED("Server stopped"), CONNECTING("Connecting"), CONNECTED("Connected"),
        LIMIT("Tunnel limit reached"), LINK_FAILED("Link failed"), FAILED("Connection failed"), DISCONNECTING("Disconnecting"),
        INCOMPLETE("Disconnect incomplete"), REVOKED("Host removed"), PAUSED("Check paused")
    }

    data class State(
        val phase: Phase,
        val message: String,
        val canDisconnect: Boolean = false,
        val details: String? = null,
        val needsRestart: Boolean = false
    )

    private var status: ConnectStatus? = null
    private var problem: State? = null
    private var removalUnconfirmed = false
    private var restartToLink = false
    private var waitingSince = 0L
    private var paused = false
    private var checkError: String? = null
    private var nextCheck = 0L

    fun serverChanged() {
        restartToLink = false
        waitingSince = 0L
        paused = false
        checkError = null
        nextCheck = 0L
        status = status?.copy(reachable = null, cause = null, limit = null, details = "")
        problem = if (removalUnconfirmed) incomplete(false, true) else null
    }

    fun requestCheck() {
        paused = false
        nextCheck = 0L
    }

    fun due(now: Long) = !paused && now >= nextCheck

    fun pause() {
        paused = true
    }

    fun linkFinished(output: String, ok: Boolean, cancelled: Boolean, running: Boolean) {
        val text = ConnectCli.plain(output)
        val limit = TunnelLimit.find(text)
        val declined = cancelled || text.contains("setup cancelled", ignoreCase = true)
        if (!declined) removalUnconfirmed = false
        problem = when {
            declined -> problem
            limit != null -> limitReached(limit)
            !ok -> State(Phase.LINK_FAILED, when {
                text.contains("expired", true) -> "Approval expired. Start a new sign-in."
                text.contains("denied", true) -> "Approval was denied. Sign in again to link this phone."
                text.contains("download failed", true) -> "Could not download the relay. Check the network and retry."
                else -> "Could not link the account. Check your connection and sign in again."
            })
            else -> null
        }
        // A successful CLI exit is also possible when the relay install prompt was declined.
        if (!declined) {
            status = null
            checkError = null
            restartToLink = ok && limit == null && running
        }
        waitingSince = 0L
        requestCheck()
    }

    private fun incomplete(stopFailed: Boolean, revokeFailed: Boolean): State {
        val message = buildList {
            if (stopFailed) add("Restart T3 to stop the remaining tunnel.")
            if (revokeFailed) add("Host removal could not be confirmed. Deregister this phone in T3 Connect if it is still listed.")
        }
        return State(Phase.INCOMPLETE, message.joinToString(" "), needsRestart = stopFailed)
    }

    fun logoutFinished(output: String, ok: Boolean) {
        val text = ConnectCli.plain(output)
        val stopFailed = text.contains("could not stop its tunnel") || text.contains("process may still be running")
        val revokeFailed = text.contains("Could not revoke the relay-side") ||
            text.contains("relay-side environment record was not revoked")
        removalUnconfirmed = revokeFailed
        problem = when {
            !ok -> State(Phase.INCOMPLETE, "Could not disconnect. Check the connection and try again.", true)
            stopFailed || revokeFailed -> incomplete(stopFailed, revokeFailed)
            else -> null
        }
        status = null
        checkError = null
        restartToLink = false
        waitingSince = 0L
        requestCheck()
    }

    fun checked(result: ConnectStatus?, online: Boolean, now: Long, failure: String = "Status unavailable.") {
        checkError = if (result == null) failure else null
        if (result != null) {
            status = result
            if (!result.desired || !result.authenticated || result.revoked) restartToLink = false
            if (result.linked && result.reachable == true) {
                restartToLink = false
                if (problem?.phase != Phase.INCOMPLETE) problem = null
            }
        }
        val pending = result != null && online && result.desired && result.authenticated &&
            !result.revoked && !restartToLink && result.limit == null && result.reachable != true &&
            problem == null
        if (!pending) waitingSince = 0L
        else if (waitingSince == 0L) waitingSince = now
        // A registered host can recover after a slow start or a network change. Keep the
        // normal health check scheduled while the Connect page is visible.
        nextCheck = when {
            pending && stillStarting(result, now) -> now + 5_000
            online && result?.linked == true && (pending || result.reachable == true) -> now + 60_000
            else -> Long.MAX_VALUE
        }
    }

    private fun stillStarting(info: ConnectStatus, now: Long): Boolean {
        // T3 staggers registration. The local server can be online well before cloudflared starts.
        val waitingForRelay = info.linked && (info.reachable == null || info.cause in MISSING_CONNECTOR)
        val window = if (waitingForRelay) 90_000L else 45_000L
        return now - waitingSince < window
    }

    private fun limitReached(limit: TunnelLimit): State {
        val maximum = limit.maximum
        val message = if (maximum == null) "All managed host slots are in use."
            else "All $maximum managed host slots are in use."
        return State(Phase.LIMIT, "$message Deregister an unused host, then retry.", true, needsRestart = true)
    }

    fun state(running: Boolean, online: Boolean, now: Long): State {
        val info = status
        val details = info?.details?.takeIf { it.isNotBlank() }
        val account = info != null && (info.desired || info.authenticated || info.linked)
        problem?.let { return it.copy(details = details) }
        fun show(phase: Phase, message: String, restart: Boolean = false) =
            State(phase, message, account, details, restart)
        if (paused) return show(Phase.PAUSED, "Refresh to check the tunnel again.")
        if (checkError != null) return State(Phase.FAILED, "Could not read T3 Connect status. Try refreshing.", account, checkError)
        if (info == null) return show(Phase.UNKNOWN, "Reading account and tunnel status…")
        if (info.revoked) return show(Phase.REVOKED, "Link this phone again to restore remote access.")
        if (!info.desired || !info.authenticated) {
            return show(Phase.OFF, "This phone uses one managed host slot. Free T3 accounts include three.")
        }
        if (!running) return show(Phase.STOPPED, "Start T3 to make this phone reachable.")
        if (info.limit != null) return limitReached(info.limit).copy(details = details)
        if (restartToLink) return show(Phase.RESTART, "Account authorized. Restart T3 to connect this phone.", true)
        if (online && info.linked && info.reachable == true) {
            val connections = info.connections?.let { "$it " + if (it == 1) "connection" else "connections" }
            val detail = listOfNotNull(connections, info.protocol).joinToString(" · ")
            return show(Phase.CONNECTED, detail.ifEmpty { "This phone is reachable through T3 Connect." })
        }
        if (!online || waitingSince == 0L || stillStarting(info, now)) {
            return show(Phase.CONNECTING, when {
                !online -> "Waiting for the local server…"
                !info.linked -> "Account authorized. Registering this phone…"
                else -> "Waiting for the tunnel to become reachable…"
            })
        }
        val reason = when (info.cause) {
            "dns_failed" -> "The tunnel address did not resolve. Check DNS and try again."
            "timeout", "edge_unreachable" -> "The relay did not respond. Check the network and retry."
            in MISSING_CONNECTOR -> "No active tunnel. Retry or restart T3."
            "origin_unreachable" -> "The tunnel could not reach the local server."
            else -> if (info.linked) "The tunnel is not reachable yet. Refresh to check again."
                else "This phone is still unregistered. Check your host slots and retry."
        }
        return show(Phase.FAILED, reason, !info.linked || info.cause in MISSING_CONNECTOR)
    }

    companion object {
        private val MISSING_CONNECTOR = setOf("connector_not_running", "no_connector")
    }
}
