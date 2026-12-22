package com.vordhosbn.shellcase

import com.vordhosbn.shellcase.harnesses.Harness
import com.vordhosbn.shellcase.runtime.GuestProcess
import com.vordhosbn.shellcase.server.DirectRoute
import com.vordhosbn.shellcase.server.DirectSharing
import com.vordhosbn.shellcase.server.T3Server
import java.net.InetAddress
import org.junit.Assert.*
import org.junit.Test

class HostSessionsTest {
    private val sessions = HostSessions()

    private class Process(private val text: String = "") : GuestProcess {
        var stopped = false
        val replies = mutableListOf<String>()
        override fun sendLine(text: String) { replies.add(text) }
        override fun stop() { stopped = true }
        override fun drain(onText: (String) -> Unit): Int {
            onText(text)
            return if (stopped) -1 else 0
        }
    }

    @Test fun serverAndOneTaskCanRunTogetherOnlyWhenCompatible() {
        assertFalse(sessions.canStart(Job.PAIR))
        val server = requireNotNull(sessions.start(Job.SERVE))
        val process = Process("private pairing banner")
        server.run({ process }) {
            assertFalse(sessions.canStart(Job.PAIR))
            server.updateHealth(T3Server.Health.INITIALIZING)
            assertFalse(sessions.canStart(Job.PAIR))
            server.updateHealth(T3Server.Health.ONLINE)
            assertTrue(sessions.canStart(Job.PAIR))
            for (job in listOf(Job.SETUP, Job.SERVE, Job.T3, Job.CODEX, Job.CLAUDE, Job.ANTIGRAVITY)) {
                assertNull(sessions.start(job))
            }
            val task = requireNotNull(sessions.start(Job.LINK))
            assertNull(sessions.start(Job.RUN))
            task.finish("Completed")
            assertTrue(sessions.canStart(Job.RUN))
            sessions.stopAll()
            server.updateHealth(T3Server.Health.ONLINE)
            assertFalse(server.online)
            assertFalse(sessions.canStart(Job.PAIR))
        }
        assertTrue(process.stopped)
        assertEquals("", server.output)
        server.finish("Exited with code 1")
        assertEquals("Stopped", server.status)
        assertTrue(sessions.canStart(Job.SERVE))
    }

    @Test fun liveConnectActionsAndProbePreserveServerAndPreviousResult() {
        val server = requireNotNull(sessions.start(Job.SERVE))
        val process = Process()
        server.run({ process }) {
            server.updateHealth(T3Server.Health.ONLINE)
            val result = requireNotNull(sessions.start(Job.PAIR, T3Server.ADDRESS))
            result.run({ Process("pairing result") }) {}
            result.finish("Completed")
            val check = requireNotNull(sessions.start(Job.STATUS))
            assertNull(sessions.start(Job.STATUS))
            assertSame(result, sessions.task)
            assertEquals("pairing result", result.output)
            val link = requireNotNull(sessions.start(Job.LINK))
            assertTrue(check.cancelled)
            assertFalse(sessions.requestRestart())
            link.stop()
            link.finish("Cancelled")
            val logout = requireNotNull(sessions.start(Job.LOGOUT))
            assertFalse(logout.canStop)
            assertFalse(sessions.canStopAll)
            assertNull(sessions.start(Job.STATUS))
            logout.finish("Completed")
            assertTrue(server.online)
            assertFalse(process.stopped)
        }
    }

    @Test fun healthChecksStopOnCancellationAndUnexpectedExit() {
        var monitoring = true
        val host = HostSessions { monitoring = false }
        val server = requireNotNull(host.start(Job.SERVE))
        server.run({ Process() }) {
            host.stopServer()
            assertFalse(monitoring)
        }
        server.finish("Stopped")
        host.serverExited(server)

        val next = requireNotNull(host.start(Job.SERVE))
        monitoring = true
        host.serverExited(server)
        assertTrue(monitoring)
        next.finish("Exited")
        host.serverExited(next)
        assertFalse(monitoring)
    }

    @Test fun restartWaitsForExitAndStopAllCancelsPendingRestart() {
        val server = requireNotNull(sessions.start(Job.SERVE))
        server.run({ Process() }) {
            server.updateHealth(T3Server.Health.ONLINE)
            assertTrue(sessions.requestRestart())
            assertTrue(server.cancelled)
            assertFalse(sessions.requestRestart())
            assertFalse(sessions.serverExited(server))
            assertNull(sessions.start(Job.SERVE))
            assertNull(sessions.start(Job.STATUS))
        }
        server.finish("Stopped")
        assertTrue(sessions.serverExited(server))
        assertFalse(sessions.serverExited(server))
        val next = requireNotNull(sessions.start(Job.SERVE))
        assertTrue(sessions.requestRestart())
        sessions.stopAll()
        next.finish("Stopped")
        assertFalse(sessions.serverExited(next))
    }

    @Test fun pairingWaitsForListenerAndServerStopClosesIt() {
        val server = requireNotNull(sessions.start(Job.SERVE))
        server.run({ Process() }) {
            server.updateHealth(T3Server.Health.ONLINE)
            assertEquals(T3Server.ADDRESS, sessions.pairingUrl)
            lateinit var result: (Boolean) -> Unit
            var closed = false
            val sharing = DirectSharing({ _, report ->
                result = report
                AutoCloseable { closed = true }
            }, sessions::discardPairing)
            sessions.sharing = sharing
            val route = requireNotNull(DirectRoute.privateAddress(1, "wlan0", DirectRoute.Transport.WIFI,
                InetAddress.getByName("192.168.1.5")))
            sharing.update(listOf(route))
            val local = requireNotNull(sessions.start(Job.PAIR, T3Server.ADDRESS))
            local.run({ Process("old link") }) {}
            local.finish("Completed")
            sharing.select(route)
            assertNull(sessions.task)
            assertEquals("", local.output)
            assertNull(sessions.start(Job.PAIR, T3Server.ADDRESS))
            result(true)
            assertEquals(route.url, sessions.pairingUrl)
            assertTrue(sessions.canStart(Job.PAIR))
            assertNull(sessions.start(Job.PAIR, T3Server.ADDRESS))
            val remote = requireNotNull(sessions.start(Job.PAIR, route.url))
            val process = Process()
            remote.run({ process }) { sharing.update(emptyList()) }
            assertTrue(process.stopped)
            assertTrue(remote.cancelled)
            remote.finish("Stopped")
            assertTrue(closed)
            assertNull(sessions.start(Job.PAIR, route.url))
            assertEquals(T3Server.ADDRESS, sessions.pairingUrl)

            sharing.update(listOf(route))
            closed = false
            sharing.select(route)
            result(true)
            sessions.stopServer()
            assertTrue(closed)
            assertNull(sessions.pairingUrl)
        }
    }

    @Test fun providerAccountsRequireAnOnlineServer() {
        val actions = listOf(
            Job.CLAUDE_LOGIN, Job.CLAUDE_CHECK, Job.CLAUDE_SIGN_OUT,
            Job.ANTIGRAVITY_LOGIN, Job.ANTIGRAVITY_CHECK, Job.ANTIGRAVITY_SIGN_OUT
        )
        assertTrue(actions.none(sessions::canStart))
        val server = requireNotNull(sessions.start(Job.SERVE))
        server.run({ Process() }) {
            assertTrue(actions.none(sessions::canStart))
            server.updateHealth(T3Server.Health.ONLINE)
            for (action in actions) {
                val task = requireNotNull(sessions.start(action))
                assertEquals(action != task.harness?.signOut, sessions.canStopAll)
                val process = Process()
                task.run({ process }) { task.send("test") }
                assertEquals(action.providerLogin, process.replies.isNotEmpty())
                task.finish("Completed")
                assertTrue(sessions.canStopAll)
            }
            server.stop()
            assertTrue(actions.none(sessions::canStart))
        }
    }

    @Test fun harnessRemovalIsExclusiveAndSeparateFromConnectLogout() {
        assertNull(Harness.forJob(Job.LOGOUT))
        for (harness in Harness.entries) {
            for (action in listOf(harness.signOut, harness.uninstall)) {
                val task = Session(action)
                assertSame(harness, task.harness)
                assertEquals(action == harness.uninstall, task.uninstalling)
                assertFalse(task.canStop)
                task.stop()
                assertFalse(task.cancelled)
            }
        }
        val stoppedOnly = Harness.entries.map { it.uninstall } + Job.CODEX_SIGN_OUT
        val server = requireNotNull(sessions.start(Job.SERVE))
        server.run({ Process() }) {
            assertTrue(stoppedOnly.none(sessions::canStart))
            server.updateHealth(T3Server.Health.ONLINE)
            assertTrue(stoppedOnly.none(sessions::canStart))
        }
        server.finish("Stopped")
        for (action in stoppedOnly) {
            val task = requireNotNull(sessions.start(action))
            assertNull(sessions.start(Job.SERVE))
            assertNull(sessions.start(Job.RUN))
            task.finish("Completed")
        }
    }

    @Test fun protectPackageTransactionsButAllowDownloadCancellation() {
        val setup = requireNotNull(sessions.start(Job.SETUP))
        sessions.stopAll()
        assertFalse(setup.cancelled)
        setup.finish("Ready")
        val codex = requireNotNull(sessions.start(Job.CODEX))
        assertTrue(codex.canStop)
        val process = Process()
        codex.run({
            sessions.stopAll()
            assertFalse(codex.cancelled)
            process
        }) {
            assertFalse(codex.canStop)
            sessions.stopAll()
            assertFalse(process.stopped)
        }
        codex.finish("Completed")
        assertFalse(codex.cancelled)
        val download = requireNotNull(sessions.start(Job.CODEX))
        download.stop()
        assertTrue(download.cancelled)
        assertEquals(-1, download.run({ error("Started a cancelled package transaction") }) {})
    }

    @Test fun cancellationDuringLaunchStopsTheNewProcess() {
        val task = requireNotNull(sessions.start(Job.RUN))
        val process = Process()
        assertEquals(-1, task.run({ task.stop(); process }) { fail("Should not monitor a cancelled process") })
        assertTrue(process.stopped)
        assertFalse(task.active)
    }

    @Test fun limitOutputAndOnlyAcceptInputForInteractiveCommands() {
        for (job in listOf(Job.RUN, Job.LINK, Job.LOGIN)) {
            val session = requireNotNull(sessions.start(job))
            val process = Process("x".repeat(13000) + "tail")
            session.run({ process }) { session.send("response") }
            session.send("late reply")
            assertEquals(if (job == Job.LOGIN) emptyList() else listOf("response"), process.replies)
            assertEquals(12000, session.output.length)
            assertTrue(session.output.endsWith("tail"))
            session.finish("Completed")
        }
    }

    @Test fun expiringAnOldResultLeavesTheCurrentTaskIntact() {
        val older = requireNotNull(sessions.start(Job.LOGIN))
        older.run({ Process("temporary code") }) {}
        older.finish("Completed")
        val current = requireNotNull(sessions.start(Job.RUN))
        sessions.clear(older)
        assertEquals("", older.output)
        assertSame(current, sessions.task)
        current.finish("Completed")
        sessions.clear(current)
        assertNull(sessions.task)
    }
}
