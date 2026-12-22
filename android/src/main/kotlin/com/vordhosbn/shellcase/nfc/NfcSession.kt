package com.vordhosbn.shellcase.nfc

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch

/** Each Android discovery has its own handle, even for the same UID. */
internal class Tap<T>(val handle: Int, val tag: T)

internal class NfcRequest<T>(
    val command: NfcCommand, val expires: Long, target: Tap<T>?
) {
    @Volatile var target = target
        internal set
    val decision = CountDownLatch(1)
    @Volatile var approved = false
        internal set
    @Volatile var error: String? = null
        internal set
}

internal class NfcSession<T>(private val now: () -> Long) {
    @Volatile var open = true
        private set
    @Volatile var latest: Tap<T>? = null
        private set
    @Volatile var pending: NfcRequest<T>? = null
        private set
    @Volatile var outcome: String? = null
        private set
    private val watchers = mutableSetOf<ArrayBlockingQueue<Tap<T>>>()
    private var cancelIo: (() -> Unit)? = null

    @Synchronized fun subscribe(): ArrayBlockingQueue<Tap<T>> {
        ensureOpen()
        return ArrayBlockingQueue<Tap<T>>(8).also { watchers.add(it) }
    }

    @Synchronized fun unsubscribe(queue: ArrayBlockingQueue<Tap<T>>) {
        watchers.remove(queue)
    }

    @Synchronized fun discover(tap: Tap<T>) {
        if (!open) return
        latest = tap
        outcome = null
        pending?.let {
            if (it.target == null) it.target = tap
            else cancel(it, "Tag changed. Submit a new request.")
        }
        // Never block Android's reader callback behind a slow consumer.
        watchers.forEach { it.offer(tap) }
    }

    fun ensureOpen() {
        if (!open) throw NfcError("NFC reader stopped.")
    }

    @Synchronized fun request(command: NfcCommand): NfcRequest<T> {
        ensureOpen()
        if (pending != null) throw NfcError("Another NFC operation is pending.")
        val target = if (command.handle == 0) null else latest?.takeIf { it.handle == command.handle }
            ?: throw NfcError("Stale tag handle. Scan the tag again.")
        outcome = null
        return NfcRequest(command, now() + 60_000, target).also { pending = it }
    }

    @Synchronized fun approve(request: NfcRequest<T>, tap: Tap<T>): Boolean {
        if (pending !== request || request.target !== tap || latest !== tap || request.approved ||
            request.error != null || now() >= request.expires || !open) return false
        request.approved = true
        request.decision.countDown()
        return true
    }

    @Synchronized fun checkApproved(request: NfcRequest<T>, cancel: (() -> Unit)? = null): Tap<T> {
        request.error?.let { throw NfcError(it) }
        ensureOpen()
        if (pending !== request || !request.approved || latest !== request.target || now() >= request.expires)
            throw NfcError("NFC approval expired.")
        if (cancel != null) cancelIo = cancel
        return checkNotNull(request.target)
    }

    @Synchronized fun cancel(request: NfcRequest<T>, reason: String) {
        if (pending !== request || request.error != null) return
        request.error = reason
        request.decision.countDown()
        cancelIo?.invoke()
        cancelIo = null
    }

    @Synchronized fun finish(request: NfcRequest<T>, message: String) {
        if (pending !== request) return
        pending = null
        cancelIo = null
        outcome = request.error ?: message
    }

    @Synchronized fun close() {
        open = false
        pending?.let { cancel(it, "NFC reader stopped.") }
        pending = null
        latest = null
        watchers.forEach { it.clear() }
        watchers.clear()
        outcome = null
    }
}
