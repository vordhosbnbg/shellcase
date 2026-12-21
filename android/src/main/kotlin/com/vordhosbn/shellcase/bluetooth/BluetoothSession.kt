package com.vordhosbn.shellcase.bluetooth

/** A revocation racing with setup must also close resources created after the revocation. */
internal class BluetoothSession {
    @Volatile var closed = false
        private set
    private val actions = mutableListOf<() -> Unit>()

    fun onClose(action: () -> Unit) {
        synchronized(this) {
            if (!closed) {
                actions.add(action)
                return
            }
        }
        runCatching { action() }
        error("Bluetooth session ended.")
    }

    fun close() {
        val pending = synchronized(this) {
            if (closed) return
            closed = true
            actions.toList().also { actions.clear() }
        }
        pending.forEach { runCatching { it() } }
    }
}
