package com.vordhosbn.shellcase.gps

import java.util.concurrent.ArrayBlockingQueue

internal enum class GpsMode { VISIBLE, BACKGROUND }
internal enum class Feed { FIX, SATELLITES, NMEA, RAW, NAVIGATION }
internal class GpsError(message: String) : IllegalStateException(message)

internal data class GpsCommand(
    val op: String, val feed: Feed? = null, val timeout: Int = 0, val count: Int = 1, val interval: Int = 1
) {
    companion object {
        fun parse(fields: List<String>): GpsCommand {
            val op = fields.first()
            if (fields.size == 1 && op in setOf("status", "capabilities", "settings")) return GpsCommand(op)
            require(fields.size == 4)
            val feed = when (op) {
                "monitor", "fix" -> Feed.FIX
                "satellites" -> Feed.SATELLITES
                "nmea" -> Feed.NMEA
                "raw" -> Feed.RAW
                "navigation" -> Feed.NAVIGATION
                else -> throw IllegalArgumentException()
            }
            val timeout = fields[1].toInt()
            val count = fields[2].toInt()
            val interval = fields[3].toInt()
            require(timeout in 1..300 && count in 0..3600 && interval in 1..60)
            require(op == "monitor" || interval == 1)
            require(count == 1 || op != "fix" && op != "satellites")
            return GpsCommand(op, feed, timeout, count, interval)
        }
    }
}

/** Format potentially large reports on the guest worker, outside Android's callbacks. */
internal class Sample(val elapsedMs: Long, val line: () -> String)

internal class GpsSession(
    val mode: GpsMode, private val start: () -> Unit = {}, private val stop: () -> Unit = {}
) : AutoCloseable {
    private var startedMs = 0L
    @Volatile var open = true
        private set
    @Volatile var lastFixMs: Long? = null
        private set
    @Volatile var satellites: Pair<Int, Int>? = null
        private set
    @Volatile var firstFixMs: Int? = null
        private set

    private val clients = mutableSetOf<Subscription>()
    val clientCount get() = synchronized(this) { clients.size }

    inner class Subscription(val feed: Feed, private val since: Long, private val gapMs: Long) : AutoCloseable {
        val samples = ArrayBlockingQueue<Sample>(if (feed == Feed.NMEA) 64 else 4)
        private var previous: Long? = null
        var release: (() -> Unit)? = null

        fun offer(sample: Sample) {
            if (sample.elapsedMs < since) return
            if (feed == Feed.FIX && previous?.let { sample.elapsedMs - it < gapMs } == true) return
            previous = sample.elapsedMs
            // Slow clients lose old samples rather than stalling Android or growing a track log.
            if (!samples.offer(sample)) {
                samples.poll()
                samples.offer(sample)
            }
        }

        override fun close() = unsubscribe(this)
    }

    @Synchronized fun subscribe(
        feed: Feed, since: Long, interval: Int,
        register: (Subscription) -> (() -> Unit)? = { null }
    ): Subscription {
        if (!open) throw GpsError("GPS sharing ended.")
        val client = Subscription(feed, since, interval * 1000L)
        try {
            if (clients.isEmpty()) {
                startedMs = since
                start()
            }
            client.release = register(client)
            clients.add(client)
            return client
        } finally {
            if (clients.isEmpty()) stop()
        }
    }

    @Synchronized private fun unsubscribe(client: Subscription) {
        if (!clients.remove(client)) return
        client.samples.clear()
        client.release?.let { runCatching(it) }
        client.release = null
        if (clients.isEmpty()) {
            stop()
            lastFixMs = null
            firstFixMs = null
            satellites = null
        }
    }

    @Synchronized fun offer(client: Subscription, sample: Sample) {
        if (open && client in clients) client.offer(sample)
    }

    @Synchronized fun fix(sample: Sample) {
        if (!open || clients.isEmpty() || sample.elapsedMs < startedMs || sample.elapsedMs <= (lastFixMs ?: -1L)) return
        if (lastFixMs == null) firstFixMs = (sample.elapsedMs - startedMs).toInt()
        lastFixMs = sample.elapsedMs
        clients.forEach { if (it.feed == Feed.FIX) it.offer(sample) }
    }

    @Synchronized fun sky(total: Int, used: Int, sample: Sample) {
        if (!open || clients.isEmpty() || sample.elapsedMs < startedMs) return
        satellites = total to used
        clients.forEach { if (it.feed == Feed.SATELLITES) it.offer(sample) }
    }

    @Synchronized override fun close() {
        open = false
        clients.toList().forEach { unsubscribe(it) }
    }
}

internal fun nmeaLine(message: String): String? = message.trimEnd('\r', '\n').takeIf {
    (it.startsWith('$') || it.startsWith('!')) && it.all { c -> c in ' '..'~' }
}
