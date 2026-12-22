package com.vordhosbn.shellcase.microphone

import java.io.DataOutputStream
import java.io.IOException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/** The recorder never waits on Ubuntu. Disconnect a slow reader instead of losing samples silently. */
internal class MicFeed(val options: MicOptions, val mode: MicMode, now: Long) {
    val deadline = if (options.minutes == 0) Long.MAX_VALUE else now + options.minutes * 60_000L
    @Volatile var closed = false
        private set
    private val readers = mutableSetOf<Reader>()
    val readerCount get() = synchronized(this) { readers.size }
    fun active(now: Long) = !closed && now < deadline

    private class Reader(val command: MicCommand) {
        val queue = ArrayBlockingQueue<ByteArray>(5)
        @Volatile var overflow = false
        var blocks = 0
        var sum: Levels? = null

        fun publish(pcm: ByteArray, levels: Levels) {
            if (overflow) return
            blocks++
            val end = command.seconds * 10
            if (end != 0 && blocks > end) return
            val data = if (command.op == "levels") {
                val combined = sum?.plus(levels) ?: levels
                if (blocks * 100 % command.interval != 0 && blocks != end) {
                    sum = combined
                    return
                }
                sum = null
                combined.line(blocks * 100, command.json).toByteArray()
            } else pcm
            if (!queue.offer(data)) overflow = true
        }
    }

    @Synchronized fun publish(pcm: ByteArray, levels: Levels) {
        if (closed || mode == MicMode.PREVIEW) return
        require(pcm.size == options.blockBytes)
        readers.forEach { it.publish(pcm, levels) }
    }

    @Synchronized fun close() {
        closed = true
        readers.forEach { it.queue.clear() }
        readers.clear()
    }

    // Success ends with an explicit zero frame. Revocation, stalls and disconnects produce a short read.
    fun send(command: MicCommand, out: DataOutputStream, allowed: () -> Boolean) {
        command.authorize(mode, options)
        val reader = Reader(command)
        synchronized(this) {
            if (closed || !allowed()) throw MicError("Microphone sharing ended.")
            if (readers.size >= 4) throw MicError("Too many microphone readers.")
            readers.add(reader)
        }
        try {
            fun checkAccess() {
                if (closed || reader.overflow || !allowed()) throw IOException("Microphone stream interrupted.")
            }
            fun frame(bytes: ByteArray) {
                checkAccess()
                out.writeInt(bytes.size)
                out.write(bytes)
            }
            out.writeBytes("OK\n")
            if (command.op == "record") frame(options.wavHeader(command.seconds))
            var ms = 0L
            while (command.seconds == 0 || ms < command.seconds * 1000L) {
                checkAccess()
                val packet = reader.queue.poll(250, TimeUnit.MILLISECONDS) ?: continue
                frame(packet)
                ms += command.interval
            }
            checkAccess()
            out.writeInt(0)
        } finally {
            synchronized(this) { readers.remove(reader) }
        }
    }
}
