package com.vordhosbn.shellcase.gps

import org.junit.Assert.*
import org.junit.Test

class GpsTest {
    private fun command(request: String) = GpsCommand.parse(request.split(' '))
    private fun sample(time: Long) = Sample(time) { error("Unrequested data formatted") }

    @Test fun guestCannotEnableOrExtendAccess() {
        assertEquals(Feed.FIX, command("monitor 300 0 60").feed)
        assertEquals(Feed.SATELLITES, command("satellites 1 1 1").feed)
        assertNull(command("status").feed)
        for (request in listOf("enable", "background 1 1 1", "last 1 1 1", "settings now",
            "fix 0 1 1", "fix 301 1 1", "fix 1 2 1", "satellites 1 0 1", "monitor 1 -1 1",
            "monitor 1 3601 1", "monitor 1 1 61", "monitor 1 1 0", "raw 1 1 2", "navigation")) {
            assertThrows(IllegalArgumentException::class.java) { command(request) }
        }
    }

    @Test fun onlyNewFixesReachEachSubscriberAtItsRequestedInterval() {
        val session = GpsSession(GpsMode.VISIBLE)
        session.subscribe(Feed.SATELLITES, 1000, 1)
        session.fix(sample(999))
        assertNull(session.lastFixMs)
        session.fix(sample(1200))
        assertEquals(200, session.firstFixMs)
        val a = session.subscribe(Feed.FIX, 1500, 1)
        val b = session.subscribe(Feed.FIX, 1700, 2)
        listOf(1400L, 1500L, 1700L, 1700L, 2500L, 1900L, 3700L).forEach { session.fix(sample(it)) }
        assertEquals(listOf(1500L, 2500L, 3700L), a.samples.map { it.elapsedMs })
        assertEquals(listOf(1700L, 3700L), b.samples.map { it.elapsedMs })
        assertEquals(200, session.firstFixMs)
        assertEquals(3700L, session.lastFixMs)
    }

    @Test fun closingEitherModeClearsQueuesAndRevokesCallbacks() {
        for (mode in GpsMode.entries) {
            val session = GpsSession(mode)
            var released = 0
            val raw = session.subscribe(Feed.RAW, 0, 1) { { released++ } }
            val sky = session.subscribe(Feed.SATELLITES, 0, 1)
            session.sky(8, 3, sample(1))
            session.fix(sample(2))
            assertEquals(8 to 3, session.satellites)
            assertEquals(1, sky.samples.size)
            assertTrue(raw.samples.isEmpty())
            for (i in 1..100) session.offer(raw, sample(i.toLong()))
            assertEquals(listOf(97L, 98L, 99L, 100L), raw.samples.map { it.elapsedMs })
            session.close()
            session.close()
            raw.close()
            session.offer(raw, sample(101))
            session.sky(5, 1, sample(102))
            session.fix(sample(103))
            assertEquals(1, released)
            assertTrue(raw.samples.isEmpty() && sky.samples.isEmpty())
            assertNull(session.lastFixMs)
            assertNull(session.satellites)
            assertNull(session.firstFixMs)
            assertEquals(0, session.clientCount)
            assertThrows(GpsError::class.java) { session.subscribe(Feed.NMEA, 0, 1) }
        }
    }

    @Test fun firstReaderStartsAndLastReaderStopsEvenOnFailure() {
        var running = 0
        val session = GpsSession(GpsMode.BACKGROUND, { running++ }, { running-- })
        assertEquals(0, running)
        assertThrows(GpsError::class.java) {
            session.subscribe(Feed.NMEA, 10, 1) { throw GpsError("Unavailable") }
        }
        assertEquals(0, running)
        val a = session.subscribe(Feed.FIX, 30, 1)
        val b = session.subscribe(Feed.SATELLITES, 40, 1)
        assertEquals(1, running)
        session.fix(sample(120))
        assertEquals(90, session.firstFixMs)
        a.close()
        assertEquals(1, running)
        b.close()
        session.fix(sample(150))
        assertNull(session.firstFixMs)
        assertEquals(0, running)
        session.subscribe(Feed.FIX, 500, 1)
        session.fix(sample(510))
        assertEquals(10, session.firstFixMs)
        session.close()
        assertEquals(0, running)
    }

    @Test fun clientsAreIndependentAndRegistrationCanFail() {
        val session = GpsSession(GpsMode.BACKGROUND)
        val first = session.subscribe(Feed.NMEA, 0, 1)
        val second = session.subscribe(Feed.NMEA, 0, 1)
        assertThrows(GpsError::class.java) {
            session.subscribe(Feed.RAW, 0, 1) { throw GpsError("Unavailable.") }
        }
        first.close()
        session.offer(first, sample(2))
        session.offer(second, sample(2))
        assertTrue(first.samples.isEmpty())
        assertEquals(1, second.samples.size)
        assertEquals(1, session.clientCount)
        assertTrue(session.open)
    }

    @Test fun nmeaPreservesChecksumsAndOnlyAllowsOneSentencePerLine() {
        assertEquals("\$GPGGA,*7A", nmeaLine("\$GPGGA,*7A\r\n"))
        assertEquals("!test", nmeaLine("!test"))
        assertNull(nmeaLine("bad"))
        assertNull(nmeaLine("\$a\n\$b"))
        assertNull(nmeaLine("\$a\u0000"))
    }
}
