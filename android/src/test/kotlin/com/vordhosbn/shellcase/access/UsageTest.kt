package com.vordhosbn.shellcase.access

import com.vordhosbn.shellcase.navigation.Destination
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class UsageTest {
    @Test fun onlyAccessFeaturesCanBeRequestedAndNoOptionsAreAccepted() {
        for (target in Destination.entries) {
            val allowed = target.page == Destination.ACCESS && target != Destination.ACCESS
            assertEquals(target.takeIf { allowed }, requestTarget(listOf("request", target.key)))
        }
        for (request in listOf("request", "request microphone audio", "request gps 15",
            "request unknown", "start camera", "stop all", "request camera\nstop"))
            assertNull(requestTarget(request.split(' ')))
    }

    @Test fun onlyOneConcurrentCommandCanUseAnApproval() {
        var ends = 0
        val usage = Usage { 0 }
        usage.limit(true) { ends++ }
        assertNull(usage.acquire { false })
        val pool = Executors.newFixedThreadPool(8)
        try {
            val start = CountDownLatch(1)
            val attempts = (1..8).map { pool.submit<AutoCloseable?> {
                start.await()
                usage.acquire { true }
            } }
            start.countDown()
            val one = attempts.mapNotNull { it.get(2, TimeUnit.SECONDS) }.single()
            assertTrue(usage.busy)
            one.close()
            one.close()
            assertEquals(1, ends)
            assertFalse(usage.busy)
            assertNull(usage.acquire { true })
        } finally { pool.shutdownNow() }
    }

    @Test fun elapsedTimeLimitsBothKindsAndLateClosesCannotCancelNewGrants() {
        for (once in listOf(true, false)) {
            var now = 42L
            val usage = Usage { now }
            val window = usage.limit(once) { error("Old approval stopped a new session") }
            val old = requireNotNull(usage.acquire { true })
            assertEquals(!once, usage.acquire { true } != null)
            now += 900_000
            assertEquals(now, window.expires)
            assertFalse(usage.valid)
            assertNull(usage.acquire { true })
            usage.reset()
            val current = requireNotNull(usage.acquire { true })
            old.close()
            assertTrue(usage.busy)
            current.close()
            assertFalse(usage.busy)
        }
    }
}
