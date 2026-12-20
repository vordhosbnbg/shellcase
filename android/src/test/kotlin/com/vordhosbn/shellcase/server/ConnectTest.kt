package com.vordhosbn.shellcase.server

import com.vordhosbn.shellcase.server.Connect.Phase
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ConnectTest {
    @get:Rule val folder = TemporaryFolder()
    private val connect = Connect()
    private val pending = """{"desired":true,"authenticated":true,"linked":false,"revoked":false,"reachability":null}"""
    private val off = """{"desired":false,"authenticated":false,"linked":false,"revoked":false,"reachability":null}"""
    private val linked = """{"desired":true,"authenticated":true,"linked":true,"revoked":false,
        "cloudUserId":"private-account","relayUrl":"private-url","relayClient":{"status":"available","path":"private-path"},
        "reachability":{"status":"reachable","protocol":"quic","readyConnections":4,"checkedAt":"now"}}"""
    private fun read(raw: String, now: Long = 1_000L, trace: ConnectTrace? = null) {
        connect.checked(requireNotNull(ConnectStatus.parse(raw, trace)), true, now)
    }

    private fun state(now: Long = 1_000L) = connect.state(true, true, now)

    @Test fun authorizationIsNotAConnectedTunnel() {
        read(off)
        assertEquals(Phase.OFF, state().phase)
        connect.linkFinished("✓ Authorized\nA T3 Code server is already running.", true, false, true)
        read(pending)
        assertEquals(Phase.RESTART, state().phase)
        assertTrue(state().needsRestart)
        connect.serverChanged()
        assertEquals(Phase.STOPPED, connect.state(false, false, 1_000).phase)
        read(pending)
        assertEquals(Phase.CONNECTING, state().phase)
        assertTrue(connect.due(6_001))
        read(linked)
        assertEquals(Phase.CONNECTED, state().phase)
        assertTrue(state().message.contains("4 connections"))
        assertTrue(state().message.contains("QUIC"))
        assertFalse(state().details!!.contains("private-"))
        assertFalse(state().message.contains("slots"))
        assertFalse(connect.due(6_001))
        connect.serverChanged()
        assertEquals(Phase.STOPPED, connect.state(false, false, 1_100).phase)
    }

    @Test fun quotaOnlyAppliesToTheCurrentAttemptAndIsNeverGuessed() {
        val log = folder.newFile()
        log.writeText("Relay managed tunnel limit reached: this account allows at most 3 tunnels\n")
        val trace = ConnectTrace(log)
        read(pending, trace = trace)
        assertEquals(Phase.CONNECTING, state().phase)
        log.appendText("""{"message":"Failed to reconcile T3 Connect desired link on startup","cause":{"code":"environment_link_limit_exceeded","maxTunnels":10}}""" + "\n")
        read(pending, trace = trace)
        assertEquals(Phase.LIMIT, state().phase)
        assertFalse(connect.due(120_000))
        assertTrue(state().message.contains("10"))
        assertTrue(state().needsRestart)
        read(linked, trace = trace)
        assertEquals(Phase.CONNECTED, state().phase)
        log.appendText("T3 Connect desired link reconciled on startup\n")
        assertNull(trace.limit())
        assertNull(TunnelLimit.find("No connection. 3 attempts. 4 ready connections."))
        assertNull(TunnelLimit.find("RelayEnvironmentLinkLimitExceededError")!!.maximum)
        assertEquals(100, TunnelLimit.find("Relay managed tunnel limit reached: this account allows at most 100 tunnels")!!.maximum)
        assertEquals(7, TunnelLimit.find("""{\"code\":\"environment_link_limit_exceeded\",\"maxTunnels\":7}""")!!.maximum)
    }

    @Test fun slowRelayGetsTimeToStartAndCanRecoverWithoutManualRefresh() {
        val starting = linked.replace("\"reachable\"", "\"unreachable\",\"cause\":\"no_connector\"")
        read(starting)
        read(starting, 54_000)
        assertEquals(Phase.CONNECTING, state(54_000).phase)
        assertFalse(state(54_000).needsRestart)
        assertTrue(connect.due(59_000))

        read(starting, 95_000)
        assertEquals(Phase.FAILED, state(95_000).phase)
        assertTrue(state(95_000).needsRestart)
        assertFalse(connect.due(100_000))
        assertTrue(connect.due(155_000))
        read(linked, 155_000)
        assertEquals(Phase.CONNECTED, state(155_000).phase)
        connect.checked(ConnectStatus.parse(starting), false, 160_000)
        assertFalse(connect.due(240_000))
    }

    @Test fun pendingTimesOutWithoutInventingAQuotaAndRefreshCanRecover() {
        read(pending)
        read(pending, 50_000)
        assertEquals(Phase.FAILED, state(50_000).phase)
        assertTrue(state(50_000).needsRestart)
        assertFalse(connect.due(100_000))
        connect.requestCheck()
        assertTrue(connect.due(100_000))
        read(linked, 101_000)
        assertEquals(Phase.CONNECTED, state(101_000).phase)
    }

    @Test fun offlineTunnelAndDnsAreNotSuccessfulChecksOrQuotaFailures() {
        val dns = linked.replace("\"reachable\"", "\"unreachable\",\"cause\":\"dns_failed\"")
        read(dns)
        assertEquals(Phase.CONNECTING, state().phase)
        read(dns, 50_000)
        assertEquals(Phase.FAILED, state(50_000).phase)
        assertTrue(state(50_000).message.contains("DNS"))
        assertFalse(state(50_000).needsRestart)
        assertNull(ConnectStatus.parse("bad JSON"))
        assertNull(ConnectStatus.parse("{}"))
        connect.checked(null, true, 51_000)
        assertEquals(Phase.FAILED, state().phase)
        connect.pause()
        assertFalse(connect.due(100_000))
        assertEquals(Phase.PAUSED, state().phase)
        connect.requestCheck()
        read(linked.replace("\"revoked\":false", "\"revoked\":true"))
        assertEquals(Phase.REVOKED, state().phase)
    }

    @Test fun partialDisconnectRequiresActionEvenOnExitZero() {
        read(linked)
        connect.logoutFinished("The running server could not stop its tunnel.\nCould not revoke the relay-side environment record before signing out.", true)
        read(off)
        assertEquals(Phase.INCOMPLETE, state().phase)
        assertTrue(state().needsRestart)
        assertTrue(state().message.contains("Deregister"))
        connect.serverChanged()
        assertFalse(state().needsRestart)
        assertTrue(state().message.contains("Deregister"))
        connect.logoutFinished("Signed out of T3 Connect locally.", true)
        read(off)
        assertEquals(Phase.OFF, state().phase)
    }

    @Test fun cancelledAndDeclinedLinkDoNotRequireRestart() {
        connect.linkFinished("T3 Connect setup cancelled. The relay client was not installed.", true, false, true)
        read(off)
        assertEquals(Phase.OFF, state().phase)
        connect.linkFinished("", false, true, true)
        read(off)
        assertEquals(Phase.OFF, state().phase)
        connect.linkFinished("", true, false, true)
        read(off)
        assertEquals(Phase.OFF, state().phase)
    }

    @Test fun failedLinkCanBeRetriedWithoutReportingOrKeepingPrivatePromptData() {
        connect.linkFinished("Code: private-code\nAccess denied", false, false, true)
        read(off)
        assertEquals(Phase.LINK_FAILED, state().phase)
        assertFalse(state().toString().contains("private-code"))
        connect.linkFinished("Authorized", true, false, false)
        read(pending)
        assertEquals(Phase.STOPPED, connect.state(false, false, 1_000).phase)
    }

    @Test fun incompleteRemovalCanBeSeparateFromALiveTunnelFailure() {
        connect.logoutFinished("The running server could not stop its tunnel.", true)
        read(off)
        assertTrue(state().needsRestart)
        connect.serverChanged()
        read(off)
        assertEquals(Phase.OFF, state().phase)
        connect.logoutFinished("The relay-side environment record was not revoked.", true)
        read(off)
        assertEquals(Phase.INCOMPLETE, state().phase)
        assertFalse(state().needsRestart)
        assertTrue(state().message.contains("Deregister"))
    }

    @Test fun noRestartWhenTheLinkIsAlreadyLiveAndFailedChecksCannotShowStaleSuccess() {
        connect.linkFinished("Authorized", true, false, true)
        read(linked)
        assertEquals(Phase.CONNECTED, state().phase)
        connect.checked(null, true, 2_000, "Status check timed out.")
        assertEquals(Phase.FAILED, state().phase)
        assertEquals("Status check timed out.", state().details)
        assertTrue(state().canDisconnect)
    }

    @Test fun privateSignInPromptWaitsForCompleteLines() {
        val install = "\u001b[36m? The T3 relay client is required for T3 Connect. Download and install version 2026.10.4? › (y/N)\u001b[0m"
        assertTrue(ConnectCli.prompt(install)!!.install)
        val url = "https://example.test/approve?code=example"
        val output = "$install\r\n✓ Relay client ready\r\nSign in to T3 Connect. Open on any device:\r\n  $url\r\nCode: EXAM"
        assertNull(ConnectCli.prompt(output))
        val full = "$output-PLE\r\nWaiting for approval."
        val prompt = requireNotNull(ConnectCli.prompt(full))
        assertEquals(url, prompt.url)
        assertEquals("EXAM-PLE", prompt.code)
        assertNull(ConnectCli.prompt(full.replace("https:", "http:")))
    }
}
