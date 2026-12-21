package com.vordhosbn.shellcase.bluetooth

internal data class BluetoothPeer(
    val id: Int, val name: String, val type: String, val paired: Boolean,
    val active: Boolean = false
) {
    fun listing() = "$id\t$type\t${if (paired) "paired" else "nearby"}\t${if (active) "busy" else "idle"}\t$name\n"
}

/** Serialized by BluetoothHost. Android identities stay on the phone and IDs are never recycled. */
internal class BluetoothRegistry<T> {
    private class Entry(var peer: BluetoothPeer, var cancel: (() -> Unit)? = null)
    private var nextId = 1
    private val devices = linkedMapOf<T, Entry>()
    val peers get() = devices.values.map { it.peer }
    val busy get() = devices.values.any { it.cancel != null }

    fun remember(key: T, label: String?, type: String, paired: Boolean): BluetoothPeer {
        val name = label.orEmpty().filterNot { it.isISOControl() || it.category == CharCategory.FORMAT ||
            it.category == CharCategory.LINE_SEPARATOR || it.category == CharCategory.PARAGRAPH_SEPARATOR }
            .trim().take(64).ifEmpty { "Unnamed device" }
        val entry = devices.getOrPut(key) { Entry(BluetoothPeer(nextId++, name, type, paired)) }
        val peer = entry.peer
        entry.peer = peer.copy(name = name, type = type, paired = peer.paired || paired)
        return entry.peer
    }

    fun updateBonds(paired: Set<T>) {
        devices.entries.removeAll { (key, entry) ->
            val lost = entry.peer.paired && key !in paired
            if (lost) entry.cancel?.invoke()
            lost
        }
    }

    fun clearNearby() {
        devices.values.removeAll { !it.peer.paired && it.cancel == null }
    }

    fun clear() {
        devices.values.forEach { it.cancel?.invoke() }
        devices.clear()
    }

    private fun find(id: Int) = devices.entries.firstOrNull { it.value.peer.id == id }
        ?: error("Unknown Bluetooth device. Check paired devices or scan again.")

    fun acquire(id: Int, serial: Boolean, cancel: () -> Unit): T {
        val (key, entry) = find(id)
        val peer = entry.peer
        check(entry.cancel == null) { "Device $id is busy." }
        if (serial) {
            check(peer.type != "BLE") { "Use GATT for a BLE device." }
            check(peer.paired) { "Pair in Android Bluetooth settings before using serial." }
        } else check(peer.type != "Classic") { "GATT requires a BLE device." }
        entry.cancel = cancel
        entry.peer = peer.copy(active = true)
        return key
    }

    fun release(id: Int) {
        val entry = devices.values.firstOrNull { it.peer.id == id } ?: return
        entry.cancel = null
        entry.peer = entry.peer.copy(active = false)
    }
}
