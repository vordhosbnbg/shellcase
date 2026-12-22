package com.vordhosbn.shellcase.nfc

import java.io.EOFException
import java.nio.charset.CharacterCodingException
import org.junit.Assert.*
import org.junit.Test

class NfcTest {
    private fun command(wire: String) = NfcCommand.read(wire.byteInputStream())

    @Test fun headerAndPayloadAreSeparate() {
        val write = command("write text 0 10\n雪\nscan 1")
        assertEquals("雪\nscan 1", write.value)
        val raw = command("transceive isodep 37 2\n\u0000\n")
        assertEquals(37, raw.handle)
        assertEquals("000a", raw.payload.hex())
        assertEquals("00ff80", byteArrayOf(0, -1, -128).hex())
        assertEquals(120, command("read 120\n").limit)
        assertEquals(0, command("monitor 0\n").limit)
        assertEquals("https://example.org/", command("write uri 0 20\nhttps://example.org/").value)
    }

    @Test fun untrustedRequestsCannotSelectOtherOperations() {
        for (invalid in listOf("read 0", "read 121", "scan -1", "monitor 3601", "status extra",
            "write text -1 1", "write text 0 0", "write text 0 4097", "transceive other 0 1")) {
            assertThrows(IllegalArgumentException::class.java) { command("$invalid\n") }
        }
        assertThrows(NfcError::class.java) { command("lock\n") }
        assertThrows(EOFException::class.java) { command("write text 0 4\nab") }
        assertThrows(CharacterCodingException::class.java) {
            NfcCommand.read(("write text 0 1\n".toByteArray() + 0xff.toByte()).inputStream())
        }
        for (value in listOf("file:///data", "intent://x", "https://a@b", "https:invalid", "no schema")) {
            assertThrows(IllegalArgumentException::class.java) { command("write uri 0 ${value.length}\n$value") }
        }
    }

    @Test fun ndefTextHandlesLanguagesEncodingsAndTruncation() {
        assertEquals("en" to "Hi 雪", decodeText(byteArrayOf(2) + "enHi 雪".toByteArray()))
        assertEquals("bg" to "Здравей", decodeText(byteArrayOf(0x82.toByte()) +
            "bg".toByteArray() + "Здравей".toByteArray(Charsets.UTF_16)))
        assertNull(decodeText(byteArrayOf(10, 0)))
        assertNull(decodeText(byteArrayOf(0x40)))
        assertNull(decodeText(byteArrayOf()))
    }

    @Test fun readAndMonitorOnlyObserveSubsequentTaps() {
        val reader = NfcSession<String> { 0 }
        reader.discover(Tap(1, "first"))
        val scan = reader.subscribe()
        val monitor = reader.subscribe()
        assertTrue(scan.isEmpty())
        val next = Tap(2, "second")
        reader.discover(next)
        assertSame(next, scan.poll())
        reader.unsubscribe(scan)
        reader.discover(Tap(3, "third"))
        assertTrue(scan.isEmpty())
        assertEquals(listOf(2, 3), monitor.map { it.handle })
        reader.close()
        reader.discover(Tap(4, "late"))
        assertNull(reader.latest)
        assertThrows(NfcError::class.java) { reader.subscribe() }
    }

    @Test fun confirmationRequiresTheExactRequestAndDiscovery() {
        val reader = NfcSession<String> { 0 }
        val write = command("write text 0 1\nx")
        val tag = Tap(1, "tag")
        reader.discover(tag)
        val request = reader.request(write)
        assertNull(request.target)
        assertFalse(reader.approve(request, tag))
        assertThrows(NfcError::class.java) { reader.request(write) }
        val tapped = Tap(2, "tag")
        reader.discover(tapped)
        assertThrows(NfcError::class.java) { reader.checkApproved(request) }
        assertFalse(reader.approve(request, tag))
        assertTrue(reader.approve(request, tapped))
        assertFalse(reader.approve(request, tapped))
        assertSame(tapped, reader.checkApproved(request))
        reader.finish(request, "done")
        assertThrows(NfcError::class.java) { reader.checkApproved(request) }
    }

    @Test fun sameUidRetapCancelsPendingOrActiveIo() {
        val reader = NfcSession<String> { 0 }
        val tag = Tap(3, "same uid")
        val send = command("transceive nfca 3 1\nx")
        assertThrows(NfcError::class.java) { reader.request(send) }
        reader.discover(tag)
        val first = reader.request(send)
        reader.discover(Tap(4, "same uid"))
        assertFalse(reader.approve(first, tag))
        assertEquals(0L, first.decision.count)
        reader.finish(first, "done")
        assertThrows(NfcError::class.java) { reader.request(send) }
        val second = reader.request(command("transceive nfca 4 1\nx"))
        assertTrue(reader.approve(second, reader.latest!!))
        var cancelled = 0
        reader.checkApproved(second) { cancelled++ }
        reader.discover(Tap(5, "same uid"))
        assertThrows(NfcError::class.java) { reader.checkApproved(second) }
        reader.close()
        assertEquals(1, cancelled)
    }

    @Test fun declineExpiryAndShutdownRevokePermission() {
        var clock = 0L
        val reader = NfcSession<String> { clock }
        val tag = Tap(7, "tag")
        reader.discover(tag)
        val write = command("write text 7 1\nx")
        val first = reader.request(write)
        reader.cancel(first, "declined")
        assertFalse(reader.approve(first, tag))
        reader.finish(first, "done")
        val second = reader.request(write)
        clock += 60_000
        assertFalse(reader.approve(second, tag))
        reader.finish(second, "expired")
        val third = reader.request(write)
        assertTrue(reader.approve(third, tag))
        var closed = false
        reader.checkApproved(third) { closed = true }
        reader.close()
        assertTrue(closed)
        assertNull(reader.pending)
        assertThrows(NfcError::class.java) { reader.checkApproved(third) }
        assertThrows(NfcError::class.java) { reader.request(write) }
    }
}
