package com.vordhosbn.shellcase.navigation

import org.junit.Assert.*
import org.junit.Test

class ScreenRequestsTest {
    @Test fun onlyKnownScreenNamesAreAllowed() {
        for (target in Destination.entries) assertEquals(target, Destination.parse(target.key))
        for (invalid in listOf("intent://camera", "camera start", "command", "unlock", "camera\n", "permission"))
            assertNull(Destination.parse(invalid))
    }

    @Test fun tapMustBeCurrentUnexpiredAndSingleUse() {
        val pending = ScreenTicket()
        assertNull(pending.take("", 0))
        val first = pending.issue(Destination.CAMERA, 1)
        val second = pending.issue(Destination.GPS, 2)
        assertNull(pending.take(first, 3))
        assertNull(pending.take("forged", 3))
        assertEquals(Destination.GPS, pending.take(second, 4))
        assertNull(pending.take(second, 5))
        val third = pending.issue(Destination.USB, 6)
        assertNull(pending.take(third, 6 + ScreenTicket.TTL))
        assertNull(ScreenTicket().take(third, 7))
    }
}
