package com.vordhosbn.shellcase.server

import com.vordhosbn.shellcase.server.T3Server.Health

/** Main-thread state. Only the HTTP request runs on a worker. Deadlines use uptime milliseconds. */
internal class HealthMonitor(
    private val now: () -> Long,
    private val postAt: (Runnable, Long) -> Unit,
    private val remove: (Runnable) -> Unit,
    private val probe: (complete: (Health) -> Unit) -> Unit
) {
    private class Run(val changed: (Health) -> Unit) {
        var previous: Health? = null
        var startingAttempts = 0
        var lastCompletion = 0L
    }

    private var run: Run? = null
    private var visible = false
    private var checking = false
    private val timer = Runnable { checkNow() }

    fun start(changed: (Health) -> Unit) {
        run = Run(changed)
        checkNow()
    }

    fun stop() {
        run = null
        remove(timer)
    }

    fun setVisible(value: Boolean) {
        if (visible == value) return
        visible = value
        val current = run ?: return
        if (visible) checkNow()
        else if (!checking && current.previous == Health.ONLINE) schedule(current)
    }

    fun connectionFailed() {
        // A failed relay or forward doesn't prove T3 is down. Confirm locally first.
        if (run?.previous == Health.ONLINE) checkNow()
    }

    private fun checkNow() {
        val current = run ?: return
        if (checking) return
        remove(timer)
        checking = true
        probe { result ->
            checking = false
            if (current !== run) {
                // A restart while this request was in flight must get its own first probe.
                checkNow()
                return@probe
            }
            current.lastCompletion = now()
            if (result == Health.ONLINE) current.startingAttempts = STARTUP_LIMIT
            else if (current.startingAttempts < STARTUP_LIMIT) current.startingAttempts++
            val health = if (result == Health.UNREACHABLE && current.startingAttempts < STARTUP_LIMIT)
                Health.STARTING else result
            if (health != current.previous) {
                current.previous = health
                current.changed(health)
            }
            if (run === current) schedule(current)
        }
    }

    private fun schedule(current: Run) {
        val delay = when {
            current.previous != Health.ONLINE -> 1_500L
            visible -> 5_000L
            else -> 30_000L
        }
        remove(timer)
        postAt(timer, current.lastCompletion + delay)
    }

    private companion object {
        const val STARTUP_LIMIT = 10
    }
}
