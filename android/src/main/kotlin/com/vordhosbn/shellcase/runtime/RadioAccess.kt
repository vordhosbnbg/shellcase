package com.vordhosbn.shellcase.runtime

import com.vordhosbn.shellcase.access.Usage
import java.util.concurrent.CountDownLatch

internal class RadioRequest<A>(val action: A, val expires: Long)

/** A new grant never revives a monitor, scan or confirmation from a previous grant. */
internal open class RadioAccess<A>(private val label: String, private val now: () -> Long) {
    val usage = Usage()
    class Session {
        val monitors = java.util.concurrent.atomic.AtomicInteger()
        val ended = CountDownLatch(1)
    }

    @Volatile var session: Session? = null
        private set
    @Volatile var details: Any? = null
        private set
    private var request: RadioRequest<A>? = null

    @Synchronized fun enable() {
        if (session == null) session = Session()
    }

    @Synchronized open fun disable() {
        request = null
        shareDetails(false)
        session?.ended?.countDown()
        session = null
        usage.reset()
    }

    @Synchronized fun shareDetails(enabled: Boolean) {
        if (enabled) {
            requireSession()
            if (details == null) details = Any()
        } else {
            details = null
        }
    }

    fun requireSession() = session ?: throw RadioError("Enable access in Shellcase > Access > $label.")

    @Synchronized fun pending() = request?.takeIf { it.expires > now() }

    @Synchronized fun queue(action: A): RadioRequest<A> {
        requireSession()
        if (pending() != null) throw RadioError("A request is already pending in Access > $label.")
        return RadioRequest(action, now() + 60_000).also { request = it }
    }

    @Synchronized fun consume(expected: RadioRequest<A>): Boolean {
        if (pending() !== expected) return false
        request = null
        return true
    }
}
