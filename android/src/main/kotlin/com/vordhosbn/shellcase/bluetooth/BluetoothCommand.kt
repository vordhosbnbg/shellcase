package com.vordhosbn.shellcase.bluetooth

import java.util.UUID

internal fun bluetoothUuid(value: String): UUID {
    val full = when {
        value.matches(Regex("[a-fA-F0-9]{4}|[a-fA-F0-9]{8}")) ->
            value.padStart(8, '0') + "-0000-1000-8000-00805f9b34fb"
        value.matches(Regex("[a-fA-F0-9]{8}(-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}")) -> value
        else -> error("Expected a 4-digit, 8-digit or full UUID.")
    }
    return UUID.fromString(full)
}

internal data class BluetoothCommand(
    val op: String, val id: Int = 0, val service: UUID? = null, val characteristic: UUID? = null
) {
    companion object {
        fun parse(fields: List<String>): BluetoothCommand {
            val op = fields.first()
            if (op in listOf("status", "paired", "scan")) {
                require(fields.size == 1)
                return BluetoothCommand(op)
            }
            val id = fields.getOrNull(1)?.toIntOrNull()?.takeIf { it > 0 } ?: error("Invalid device ID.")
            return when (op) {
                "serial" -> {
                    require(fields.size in 2..3)
                    BluetoothCommand(op, id, bluetoothUuid(fields.getOrNull(2) ?: "1101"))
                }
                "services" -> {
                    require(fields.size == 2)
                    BluetoothCommand(op, id)
                }
                "read", "subscribe" -> {
                    require(fields.size == 3)
                    val parts = fields[2].split('/')
                    require(parts.size <= 2)
                    BluetoothCommand(op, id, if (parts.size == 2) bluetoothUuid(parts[0]) else null,
                        bluetoothUuid(parts.last()))
                }
                else -> error("Unknown Bluetooth command.")
            }
        }
    }

    fun <T> select(candidates: List<T>, ids: (T) -> Pair<UUID, UUID>): T {
        val matches = candidates.filter {
            val (parent, child) = ids(it)
            (service == null || service == parent) && characteristic == child
        }
        check(matches.isNotEmpty()) { "Characteristic not found. Run shellcase-bt services $id." }
        check(matches.size == 1) { "Ambiguous characteristic. Specify SERVICE_UUID/CHAR_UUID." }
        return matches.single()
    }
}

internal fun ByteArray.hexLine(): String = buildString(size * 2 + 1) {
    for (byte in this@hexLine) {
        append(((byte.toInt() and 255) shr 4).toString(16))
        append((byte.toInt() and 15).toString(16))
    }
    append('\n')
}
