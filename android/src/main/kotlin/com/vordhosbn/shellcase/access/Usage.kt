package com.vordhosbn.shellcase.access

import android.os.SystemClock

/** One per host. Only phone-approved, temporary grants have a window.
 * A late close from a previous grant must never consume or stop its replacement. */
internal class Usage(private val now: () -> Long = SystemClock::elapsedRealtime) {
    class Window(val once: Boolean, val expires: Long, val finished: () -> Unit) {
        var claimed = false
    }

    private var generation = Any()
    @Volatile private var users = 0
    @Volatile var window: Window? = null
        private set
    val busy get() = users != 0
    val valid get() = window?.let { now() < it.expires } ?: true

    @Synchronized fun limit(once: Boolean, finished: () -> Unit): Window {
        check(window == null && !busy)
        return Window(once, now() + 15 * 60_000L, finished).also { window = it }
    }

    @Synchronized fun reset() {
        generation = Any()
        window = null
        users = 0
    }

    @Synchronized fun acquire(current: () -> Boolean): AutoCloseable? {
        val grant = window
        if (!current() || !valid || grant?.claimed == true) return null
        if (grant?.once == true) grant.claimed = true
        users++
        val owner = generation
        var released = false
        return AutoCloseable {
            synchronized(this) {
                if (!released && generation === owner) {
                    released = true
                    users--
                    if (grant?.once == true) grant.finished()
                }
            }
        }
    }
}
