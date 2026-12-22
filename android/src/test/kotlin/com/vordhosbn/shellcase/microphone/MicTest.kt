package com.vordhosbn.shellcase.microphone

import com.vordhosbn.shellcase.runtime.bridgeRequest
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class MicTest {
    private val levels = MicOptions(1)
    private val audio = levels.copy(access = MicAccess.AUDIO)
    private fun command(wire: String) = MicCommand.parse(("$wire\n").byteInputStream().bridgeRequest())

    @Test fun noBridgeCommandCanStartOrChangeSharing() {
        for (op in listOf("list", "info", "status")) assertEquals(op, command(op).op)
        for (invalid in listOf("start", "status audio", "record 0 0 0", "record 3601 0 0",
            "stream 1 8001 1", "stream 0 0 3", "stream -1 0 1", "stream 1 0 1 2",
            "levels 2 0 json", "levels 1 50 json", "levels 2 111 json", "levels 1 5100 json",
            "levels 0 100 pcm", "capture 1 0 0", "stream 1 0 1\u0000")) {
            assertThrows(invalid, IllegalArgumentException::class.java) { command(invalid) }
        }
        assertEquals(MicAccess.LEVELS, levels.access)
        for (op in listOf("stream 0 0 0", "record 1 0 0", "levels 0 100 json")) {
            assertThrows(MicError::class.java) { command(op).authorize(MicMode.PREVIEW, audio) }
            for (mode in listOf(MicMode.VISIBLE, MicMode.BACKGROUND)) {
                if (op.startsWith("levels")) command(op).authorize(mode, levels)
                else assertThrows(MicError::class.java) { command(op).authorize(mode, levels) }
                command(op).authorize(mode, audio)
            }
        }
        for (op in listOf("record 1 44100 1", "stream 0 48000 2")) {
            assertThrows(MicError::class.java) { command(op).authorize(MicMode.VISIBLE, audio) }
        }
    }

    @Test fun signedSamplesIncludeNegativeFullScaleAndLongSums() {
        val low = Levels.measure(byteArrayOf(0, -128))
        val high = Levels.measure(byteArrayOf(-1, 127))
        assertEquals(32768, low.peak)
        assertEquals(32767, high.peak)
        assertEquals(-96.0, Levels.measure(ByteArray(2)).rmsDb, 0.0)
        val mixed = low + high + Levels.measure(ByteArray(4))
        assertEquals(0.0, mixed.peakDb, 0.0)
        assertEquals(-3.0, mixed.rmsDb, 0.0)
        val full = Levels.measure(ByteArray(19200) { if (it % 2 == 0) 0 else -128 })
        assertEquals(0.0, full.rmsDb, 0.0)
        assertEquals(9600 * 32768L * 32768, full.squares)
    }

    @Test fun wavHeaderMatchesPcmForAllFormats() {
        for (rate in MicOptions.rates) for (channels in 1..2) {
            val settings = audio.copy(rate = rate, channels = channels)
            val h = ByteBuffer.wrap(settings.wavHeader(3600)).order(ByteOrder.LITTLE_ENDIAN)
            val bytes = rate * channels * 2 * 3600
            assertEquals(44, h.limit())
            assertEquals("RIFF", String(h.array(), 0, 4))
            assertEquals("WAVEfmt ", String(h.array(), 8, 8))
            assertEquals(bytes + 36, h.getInt(4))
            assertEquals(channels, h.getShort(22).toInt())
            assertEquals(rate, h.getInt(24))
            assertEquals(rate * channels * 2, h.getInt(28))
            assertEquals(16, h.getShort(34).toInt())
            assertEquals("data", String(h.array(), 36, 4))
            assertEquals(bytes, h.getInt(40))
        }
    }

    // Publish the next window only when the reader has written the previous one.
    private fun capture(wire: String, options: MicOptions): List<ByteArray> {
        val feed = MicFeed(options, MicMode.VISIBLE, 0L)
        val bytes = ByteArrayOutputStream()
        val request = command(wire)
        val block = ByteArray(options.blockBytes) { if (it % 2 == 0) 0 else 64 }
        var sentAt = -1
        feed.send(request, DataOutputStream(bytes)) {
            if (feed.readerCount > 0 && sentAt != bytes.size()) {
                sentAt = bytes.size()
                repeat(request.interval / 100) { feed.publish(block, Levels.measure(block)) }
            }
            true
        }
        assertEquals(0, feed.readerCount)
        val input = DataInputStream(bytes.toByteArray().inputStream())
        assertEquals("OK\n", String(input.readNBytes(3)))
        val packets = generateSequence { input.readInt().takeIf { it > 0 } }
            .map { input.readNBytes(it) }.toList()
        assertEquals(-1, input.read())
        return packets
    }

    @Test(timeout = 3000) fun levelsOnlyContainsAggregatesIncludingTheFinalPartialInterval() {
        val packets = capture("levels 1 300 json", levels)
        assertEquals(4, packets.size)
        val rows = packets.map { JSONObject(String(it)) }
        assertEquals(listOf(300, 600, 900, 1000), rows.map { it.getInt("elapsed_ms") })
        for (row in rows) {
            assertEquals(setOf("peak_dbfs", "rms_dbfs", "elapsed_ms"), row.keySet())
            assertEquals(-6.0, row.getDouble("rms_dbfs"), 0.0)
        }
    }

    @Test(timeout = 3000) fun previewIsImmediateButSharingWaitsAndResetsBetweenRequests() {
        assertNotNull(MicFeed(levels, MicMode.PREVIEW, 0).awaitDemand { 0 })
        assertNull(MicFeed(levels, MicMode.BACKGROUND, 0).awaitDemand { 900000 })
        for (mode in listOf(MicMode.VISIBLE, MicMode.BACKGROUND)) {
            val feed = MicFeed(levels, mode, 0)
            val out = DataOutputStream(ByteArrayOutputStream())
            val thread = Executors.newSingleThreadExecutor()
            try {
                fun start() = thread.submit<Long?> { feed.awaitDemand { 0 } }
                val first = start()
                assertThrows(MicError::class.java) {
                    feed.send(command("stream 1 0 0"), out) { true }
                }
                assertFalse(first.isDone)
                var last = -1L
                repeat(2) { i ->
                    val pending = if (i == 0) first else start()
                    val pcm = ByteArray(levels.blockBytes)
                    var sentAt = -1
                    var delivered = false
                    feed.send(command("levels 1 100 json"), out) {
                        if (feed.readerCount > 0) {
                            val epoch = requireNotNull(pending.get(1, TimeUnit.SECONDS))
                            if (!delivered) {
                                assertNotEquals(last, epoch)
                                repeat(6) { feed.publish(pcm, Levels.measure(pcm), last) }
                                last = epoch
                                delivered = true
                            }
                            if (out.size() > 0 && out.size() != sentAt) {
                                sentAt = out.size()
                                feed.publish(pcm, Levels.measure(pcm), epoch)
                            }
                        }
                        true
                    }
                    assertFalse(feed.demanded(last, 0))
                    assertEquals(0, feed.readerCount)
                }
                val waiting = start()
                feed.close()
                assertNull(waiting.get(1, TimeUnit.SECONDS))
            } finally { thread.shutdownNow() }
        }
    }

    @Test(timeout = 3000) fun disconnectingOneReaderKeepsTheRecorderForTheOther() {
        val feed = MicFeed(levels, MicMode.BACKGROUND, 0)
        val workers = Executors.newFixedThreadPool(2)
        val headers = CountDownLatch(2)
        fun reader(disconnect: CountDownLatch) = workers.submit {
            val socket = object : java.io.OutputStream() {
                override fun write(b: Int) {
                    headers.countDown()
                    disconnect.await()
                    throw IOException("Disconnected")
                }
            }
            assertThrows(IOException::class.java) {
                feed.send(command("levels 1 100 json"), DataOutputStream(socket)) { true }
            }
        }
        try {
            val a = CountDownLatch(1)
            val b = CountDownLatch(1)
            val first = reader(a)
            val second = reader(b)
            assertTrue(headers.await(1, TimeUnit.SECONDS))
            val epoch = requireNotNull(feed.awaitDemand { 0 })
            assertEquals(2, feed.readerCount)
            a.countDown()
            first.get(1, TimeUnit.SECONDS)
            assertEquals(1, feed.readerCount)
            assertTrue(feed.demanded(epoch, 0))
            b.countDown()
            second.get(1, TimeUnit.SECONDS)
            assertEquals(0, feed.readerCount)
            assertFalse(feed.demanded(epoch, 0))
        } finally { workers.shutdownNow() }
    }

    @Test(timeout = 3000) fun exactFiniteRawAndWavStreams() {
        val raw = capture("stream 1 48000 1", audio)
        val wav = capture("record 1 0 0", audio)
        assertEquals(10, raw.size)
        assertEquals(11, wav.size)
        assertArrayEquals(audio.wavHeader(1), wav.first())
        for (i in raw.indices) {
            assertEquals(9600, raw[i].size)
            assertArrayEquals(raw[i], wav[i + 1])
        }
    }

    @Test(timeout = 3000) fun expiryRevocationAndBackpressureCannotProduceACompleteRecording() {
        val timed = MicFeed(levels.copy(minutes = 1), MicMode.BACKGROUND, 1000)
        assertTrue(timed.active(60999))
        assertFalse(timed.active(61000))
        for (close in listOf(false, true)) {
            val feed = MicFeed(audio.copy(minutes = 0), MicMode.BACKGROUND, 0)
            assertTrue(feed.active(3600000))
            val bytes = ByteArrayOutputStream()
            assertThrows(IOException::class.java) {
                feed.send(command("stream 1 0 0"), DataOutputStream(bytes)) {
                    if (feed.readerCount > 0) {
                        val block = ByteArray(audio.blockBytes)
                        repeat(if (close) 1 else 6) { feed.publish(block, Levels.measure(block)) }
                        if (close) feed.close()
                    }
                    true
                }
            }
            assertEquals(0, feed.readerCount)
            assertEquals("OK\n", bytes.toString())
            feed.close()
            assertFalse(feed.active(0))
            assertThrows(MicError::class.java) {
                feed.send(command("stream 1 0 0"), DataOutputStream(bytes)) { true }
            }
        }
    }
}
