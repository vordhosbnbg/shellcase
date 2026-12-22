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
    private val lock = Object()
    val readerCount get() = synchronized(lock) { readers.size }
    // A new group of readers must never receive bytes buffered for the previous group.
    @Volatile private var generation = 0L
    fun demanded(epoch: Long, now: Long) = active(now) && generation == epoch

    fun awaitDemand(clock: () -> Long): Long? = synchronized(lock) {
        while (!closed && mode != MicMode.PREVIEW && readers.isEmpty()) {
            val left = deadline - clock()
            if (left <= 0) return null
            lock.wait(if (deadline == Long.MAX_VALUE) 0 else left)
        }
        generation.takeIf { active(clock()) }
    }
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

    fun publish(pcm: ByteArray, levels: Levels, epoch: Long = generation) = synchronized(lock) {
        if (epoch != generation || closed || mode == MicMode.PREVIEW) return
        require(pcm.size == options.blockBytes)
        readers.forEach { it.publish(pcm, levels) }
    }

    fun close() = synchronized(lock) {
        closed = true
        readers.forEach { it.queue.clear() }
        readers.clear()
        lock.notifyAll()
    }

    // Success ends with an explicit zero frame. Revocation, stalls and disconnects produce a short read.
    fun send(command: MicCommand, out: DataOutputStream, allowed: () -> Boolean) {
        command.authorize(mode, options)
        val reader = Reader(command)
        synchronized(lock) {
            if (closed || !allowed()) throw MicError("Microphone sharing ended.")
            if (readers.size >= 4) throw MicError("Too many microphone readers.")
            readers.add(reader)
            lock.notifyAll()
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
            synchronized(lock) {
                if (readers.remove(reader) && readers.isEmpty()) generation++
            }
        }
    }
}
