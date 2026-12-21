package com.vordhosbn.shellcase.usb

import org.junit.Assert.*
import org.junit.Test

class UsbAccessTest {
    private val device = UsbInfo(1, "untrusted name\n", "2e8b:0603", 1)
    private val access = UsbAccess(device)

    @Test fun sharingRequiresExplicitGrantForThisAttachment() {
        assertEquals("1\t2e8b:0603\t1\toff\n", access.info.listing())
        val first = access.request()
        assertThrows(IllegalStateException::class.java) { access.export { fail() } }
        access.complete(first, false)
        assertEquals(UsbInfo.Access.DENIED, access.info.access)
        val second = access.request()
        access.complete(first, true)
        assertFalse(access.info.shared)
        access.complete(second, true)
        assertTrue(access.info.shared)
        access.export {}
        access.stop()
        assertTrue(access.info.exported)
        assertThrows(IllegalStateException::class.java) { access.export { fail() } }
        assertThrows(IllegalStateException::class.java) { access.beginSerial(0) {} }
    }

    @Test fun detachedRequestsCannotGrantAccessAfterReconnect() {
        val token = access.request()
        access.stop()
        access.complete(token, true)
        assertFalse(access.info.shared)
        val next = UsbAccess(device.copy(id = 2))
        next.request()
        next.complete(token, true)
        assertFalse(next.info.shared)
    }

    @Test fun serialSessionsAreExclusiveAndCancelledOnStop() {
        access.complete(access.request(), true)
        assertThrows(IllegalStateException::class.java) { access.beginSerial(1) {} }
        var closed = false
        access.beginSerial(0) { closed = true }
        assertThrows(IllegalStateException::class.java) { access.beginSerial(0) {} }
        assertThrows(IllegalStateException::class.java) { access.export { fail() } }
        access.stop()
        assertTrue(closed)
        access.endSerial()
        access.complete(access.request(), true)
        access.beginSerial(0) {}
    }

    @Test fun failedHandoffDoesNotReportAnExportedHandle() {
        access.complete(access.request(), true)
        assertThrows(IllegalStateException::class.java) { access.export { error("disconnected") } }
        assertFalse(access.info.exported)
    }
}
