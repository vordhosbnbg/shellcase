package com.vordhosbn.shellcase.server

import com.vordhosbn.shellcase.server.T3Server.Health
import com.vordhosbn.shellcase.server.T3Server.Health.*
import org.junit.Assert.*
import org.junit.Test

class HealthMonitorTest {
    private var now = 0L
    private var timer: Runnable? = null
    private var due = 0L
    private var pending: ((Health) -> Unit)? = null
    private val changes = mutableListOf<Health>()
    private val monitor = HealthMonitor(
        now = { now },
        postAt = { task, time ->
            assertNull(timer)
            timer = task
            due = time
        },
        remove = { if (timer === it) timer = null },
        probe = {
            assertNull("Overlapping probes", pending)
            assertNull(timer)
            pending = it
        }
    )

    private fun finish(result: Health) {
        val complete = checkNotNull(pending)
        pending = null
        complete(result)
    }

    private fun tick(after: Long) {
        val task = checkNotNull(timer)
        assertEquals(after, due - now)
        now = due
        timer = null
        task.run()
        assertNotNull(pending)
    }

    @Test fun startupAndRecoveryAreFastInBackground() {
        monitor.start { changes.add(it) }
        repeat(9) {
            finish(UNREACHABLE)
            tick(1_500)
        }
        finish(UNREACHABLE)
        tick(1_500)
        finish(INITIALIZING)
        tick(1_500)
        finish(ONLINE)
        tick(30_000)
        finish(UNREACHABLE)
        tick(1_500)
        finish(ONLINE)
        tick(30_000)
        assertEquals(listOf(STARTING, UNREACHABLE, INITIALIZING, ONLINE, UNREACHABLE, ONLINE), changes)
    }

    @Test fun foregroundWakesAndBackgroundExtendsOnlyTheHealthyDelay() {
        monitor.setVisible(true)
        assertNull(pending)
        monitor.start { changes.add(it) }
        finish(ONLINE)
        tick(5_000)
        finish(ONLINE)
        now += 4_000
        monitor.setVisible(false)
        tick(26_000)
        finish(ONLINE)
        now += 10
        monitor.setVisible(true)
        finish(ONLINE)
        monitor.setVisible(true)
        tick(5_000)
        finish(UNREACHABLE)
        monitor.setVisible(false)
        tick(1_500)
        assertEquals(listOf(ONLINE, UNREACHABLE), changes)
    }

    @Test fun failedConnectionsConfirmLocallyAndCoalesceWithSlowRequests() {
        monitor.start { changes.add(it) }
        finish(ONLINE)
        monitor.connectionFailed()
        repeat(10) { monitor.connectionFailed() }
        monitor.setVisible(true)
        now += 1_100
        finish(ONLINE)
        tick(5_000)
        monitor.setVisible(false)
        finish(UNREACHABLE)
        monitor.connectionFailed()
        tick(1_500)
        finish(ONLINE)
        tick(30_000)
        assertEquals(listOf(ONLINE, UNREACHABLE, ONLINE), changes)
    }

    @Test fun restartWaitsForOutstandingProbeAndDiscardsItsResult() {
        monitor.start { fail("Old server published a result") }
        monitor.stop()
        monitor.start { changes.add(it) }
        finish(ONLINE)
        finish(UNREACHABLE)
        assertEquals(listOf(STARTING), changes)
        monitor.stop()
        monitor.setVisible(true)
        monitor.connectionFailed()
        assertNull(timer)
        assertNull(pending)
    }

    @Test fun stopDuringProbeNeverSchedulesAnother() {
        monitor.start { fail("Stopped server published a result") }
        monitor.stop()
        finish(ONLINE)
        assertNull(timer)
        assertNull(pending)
    }
}
