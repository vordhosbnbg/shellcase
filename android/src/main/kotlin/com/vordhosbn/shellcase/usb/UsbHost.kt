package com.vordhosbn.shellcase.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import java.io.IOException
import java.util.Locale

internal class UsbHost(private val context: Context) {
    private val manager = context.getSystemService(UsbManager::class.java)
    val supported = manager != null && context.packageManager.hasSystemFeature(PackageManager.FEATURE_USB_HOST)
    private val permission = "${context.packageName}.USB_PERMISSION"
    private val prober = UsbSerialProber.getDefaultProber()
    private var nextId = 1
    private data class Attachment(val device: UsbDevice, val access: UsbAccess)
    private val attached = mutableMapOf<String, Attachment>()

    // Keep an unavailable socket from breaking unrelated Ubuntu commands.
    val socket by lazy {
        if (!supported) null else try { UsbBridge(this).listen() } catch (_: IOException) { null }
    }

    @Suppress("DEPRECATION")
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = synchronized(this@UsbHost) {
            when (intent.action) {
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    val device = intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                    if (device != null) attached.remove(device.deviceName)?.access?.stop()
                }
                permission -> {
                    val token = intent.identifier ?: return@synchronized
                    refresh()
                    for ((_, entry) in attached) {
                        if (entry.access.info.access == UsbInfo.Access.PENDING) {
                            entry.access.complete(token, manager.hasPermission(entry.device))
                        }
                    }
                }
            }
            Unit
        }
    }

    init {
        if (supported) {
            val filter = IntentFilter(permission).apply { addAction(UsbManager.ACTION_USB_DEVICE_DETACHED) }
            // Before API 33 the permission reply is authenticated by its one-time identifier.
            val flags = if (Build.VERSION.SDK_INT >= 33) Context.RECEIVER_NOT_EXPORTED else 0
            context.registerReceiver(receiver, filter, flags)
        }
    }

    private fun refresh() {
        if (!supported) return
        val devices = manager.deviceList
        attached.entries.removeAll { (path, entry) ->
            val current = devices[path]
            val removed = current == null || current.vendorId != entry.device.vendorId ||
                current.productId != entry.device.productId
            if (removed || entry.access.info.shared && !manager.hasPermission(entry.device)) entry.access.stop()
            removed
        }
        for ((path, device) in devices) {
            attached.getOrPut(path) {
                val name = device.productName.orEmpty().filterNot { it.isISOControl() || it.category == CharCategory.FORMAT }
                    .take(64).trim().ifEmpty { "USB device" }
                val vidPid = String.format(Locale.ROOT, "%04x:%04x", device.vendorId, device.productId)
                val ports = runCatching { prober.probeDevice(device)?.ports?.size }.getOrNull() ?: 0
                Attachment(device, UsbAccess(UsbInfo(nextId++, name, vidPid, ports)))
            }
        }
    }

    @Synchronized fun devices(): List<UsbInfo> {
        refresh()
        return attached.values.map { it.access.info }
    }

    private fun find(id: Int): Attachment {
        refresh()
        return attached.values.firstOrNull { it.access.info.id == id } ?: error("Device disconnected. Run shellcase-usb list.")
    }

    @Synchronized fun share(id: Int) {
        val (device, access) = find(id)
        val token = access.request()
        if (manager.hasPermission(device)) {
            access.complete(token, true)
            return
        }
        // Only our original immutable token is used. Recheck the platform permission on return.
        val intent = Intent(permission).setPackage(context.packageName).setIdentifier(token)
        val reply = PendingIntent.getBroadcast(context, id, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
        try {
            manager.requestPermission(device, reply)
        } catch (_: RuntimeException) {
            reply.cancel()
            access.complete(token, false)
        }
    }

    @Synchronized fun stop(id: Int) {
        attached.values.firstOrNull { it.access.info.id == id }?.access?.stop()
    }

    @Synchronized fun inUse() = attached.values.any { it.access.inUse }
    @Synchronized fun sharing() = attached.values.any { it.access.info.shared }
    @Synchronized fun pending() = attached.values.any { it.access.info.access == UsbInfo.Access.PENDING }

    @Synchronized fun stopAll() {
        attached.values.forEach { it.access.stop() }
    }

    private fun open(device: UsbDevice) = manager.openDevice(device) ?: error("Android could not open this device.")

    @Synchronized fun export(id: Int, send: (Int) -> Unit) {
        val entry = find(id)
        entry.access.export {
            val connection = open(entry.device)
            try { send(connection.fileDescriptor) } finally { connection.close() }
        }
    }

    fun serial(
        id: Int, port: Int, baud: Int, cancel: () -> Unit, stream: (UsbSerialPort) -> Unit
    ) {
        val entry = synchronized(this) {
            find(id).also { it.access.beginSerial(port, cancel) }
        }
        try {
            val driver = prober.probeDevice(entry.device) ?: error("Unsupported serial adapter.")
            val serial = driver.ports[port]
            val connection = synchronized(this) {
                check(find(id) === entry && entry.access.info.shared) { "Sharing stopped." }
                open(entry.device)
            }
            try {
                serial.open(connection)
                serial.use {
                    it.setParameters(baud, UsbSerialPort.DATABITS_8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
                    stream(it)
                }
            } finally { connection.close() }
        } finally {
            synchronized(this) { entry.access.endSerial() }
        }
    }
}
