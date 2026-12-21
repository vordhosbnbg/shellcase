package com.vordhosbn.shellcase.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/** One connection per command. Callback threads never wait for the guest to read its socket. */
@SuppressLint("MissingPermission")
@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
internal class GattSession : BluetoothGattCallback() {
    private data class Event(val step: String, val status: Int = 0, val bytes: ByteArray = byteArrayOf())
    private val replies = ArrayBlockingQueue<Event>(4)
    private val notifications = ArrayBlockingQueue<Event>(128)
    @Volatile private var target: BluetoothGattCharacteristic? = null

    private fun disconnected(status: Int) {
        val event = Event("disconnected", status)
        replies.clear()
        replies.offer(event)
        notifications.clear()
        notifications.offer(event)
    }

    override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
        if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS)
            replies.offer(Event("connect"))
        else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS)
            disconnected(status)
    }

    override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
        replies.offer(Event("services", status))
    }

    override fun onCharacteristicRead(
        gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray, status: Int
    ) {
        if (characteristic === target) replies.offer(Event("read", status, value.copyOf()))
    }

    override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) =
        onCharacteristicRead(gatt, characteristic, characteristic.value ?: byteArrayOf(), status)

    override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
        if (descriptor.characteristic === target) replies.offer(Event("subscribe", status))
    }

    override fun onCharacteristicChanged(
        gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray
    ) {
        if (characteristic === target && !notifications.offer(Event("value", bytes = value.copyOf())))
            disconnected(-1)
    }

    override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) =
        onCharacteristicChanged(gatt, characteristic, characteristic.value ?: byteArrayOf())

    private fun await(step: String): ByteArray {
        val reply = replies.poll(18, TimeUnit.SECONDS) ?: error("BLE $step timed out.")
        check(reply.step == step && reply.status == BluetoothGatt.GATT_SUCCESS) {
            "BLE $step failed (${reply.step}, status ${reply.status})."
        }
        return reply.bytes
    }

    private fun subscribe(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
        val value = when {
            characteristic.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0 ->
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            characteristic.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0 ->
                BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            else -> error("Characteristic has no notifications or indications.")
        }
        val descriptor = characteristic.getDescriptor(bluetoothUuid("2902"))
            ?: error("Missing client characteristic configuration descriptor.")
        check(gatt.setCharacteristicNotification(characteristic, true)) { "Cannot register for notifications." }
        val accepted = if (Build.VERSION.SDK_INT >= 33) {
            gatt.writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS
        } else {
            descriptor.value = value
            gatt.writeDescriptor(descriptor)
        }
        check(accepted) { "Cannot enable notifications." }
        await("subscribe")
    }

    private fun listing(gatt: BluetoothGatt) = buildString {
        for (service in gatt.services) {
            append("service\t${service.uuid}\n")
            for (item in service.characteristics) {
                val flags = buildList {
                    if (item.properties and BluetoothGattCharacteristic.PROPERTY_READ != 0) add("read")
                    if (item.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) add("notify")
                    if (item.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0) add("indicate")
                }
                append("characteristic\t${item.uuid}\t${flags.joinToString(",").ifEmpty { "-" }}\n")
            }
        }
    }

    fun run(
        context: Context, device: BluetoothDevice, command: BluetoothCommand,
        session: BluetoothSession, ready: () -> Unit, send: (String) -> Unit
    ) {
        val gatt = device.connectGatt(context, false, this, BluetoothDevice.TRANSPORT_LE)
            ?: error("Could not start BLE connection.")
        session.onClose {
            disconnected(-1)
            try { gatt.disconnect() } finally { gatt.close() }
        }
        await("connect")
        check(gatt.discoverServices()) { "Could not start service discovery." }
        await("services")
        if (command.op == "services") {
            val result = listing(gatt)
            ready()
            send(result)
            return
        }
        val item = command.select(gatt.services.flatMap { it.characteristics }) { it.service.uuid to it.uuid }
        target = item
        if (command.op == "read") {
            check(item.properties and BluetoothGattCharacteristic.PROPERTY_READ != 0) { "Characteristic is not readable." }
            check(gatt.readCharacteristic(item)) { "Cannot start BLE read." }
            val result = await("read")
            ready()
            send(result.hexLine())
        } else {
            subscribe(gatt, item)
            ready()
            while (!session.closed) {
                val event = notifications.take()
                if (event.step != "value") break
                send(event.bytes.hexLine())
            }
        }
    }
}
