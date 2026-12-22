package com.vordhosbn.shellcase.bluetooth

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.vordhosbn.shellcase.runtime.listenLocal
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** One opt-in covers all Bluetooth devices. Recheck Android grants on every request. */
@SuppressLint("MissingPermission")
internal class BluetoothHost(private val context: Context) {
    private val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
    private val main = Handler(Looper.getMainLooper())
    private val registry = BluetoothRegistry<BluetoothDevice>()
    @Volatile private var access = false
    val sharing get() = access
    val permitted get() = granted(connectPermission)
    private var scan: Scan? = null
    private var scanError: String? = null

    val socket by lazy {
        try { listenLocal("bt", BluetoothBridge(context, this)::serve) } catch (_: IOException) { null }
    }

    data class State(
        val supported: Boolean, val access: Boolean, val radio: Boolean, val canScan: Boolean,
        val scanning: Boolean, val error: String?, val devices: List<BluetoothPeer>
    ) {
        fun summary() = when {
            !supported -> "Bluetooth unavailable"
            !access -> "Access off"
            !radio -> "Bluetooth is off"
            scanning -> "Scanning…"
            else -> "${devices.count { it.paired }} paired · ${devices.count { it.active }} in use"
        }

        fun status() = "supported=$supported access=$access radio=${if (access) radio else "unknown"} " +
            "discovery=$canScan scanning=$scanning paired=${devices.count { it.paired }} active=${devices.count { it.active }}\n"
    }

    class Scan {
        private val done = CountDownLatch(1)
        private var results = emptyList<BluetoothPeer>()
        private var error: String? = null
        fun finish(peers: List<BluetoothPeer>, failure: String?) {
            results = peers
            error = failure
            done.countDown()
        }
        fun await(): List<BluetoothPeer> {
            check(done.await(28, TimeUnit.SECONDS)) { "Bluetooth discovery timed out." }
            error?.let { error(it) }
            return results
        }
    }

    val connectPermission = if (Build.VERSION.SDK_INT >= 31) Manifest.permission.BLUETOOTH_CONNECT
        else Manifest.permission.BLUETOOTH
    val scanPermission = if (Build.VERSION.SDK_INT >= 31) Manifest.permission.BLUETOOTH_SCAN
        else Manifest.permission.ACCESS_FINE_LOCATION

    private fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    // Only protected framework Bluetooth broadcasts belong on this receiver. They originate
    // in the Bluetooth service, which runs under a different UID from the system server.
    @Suppress("DEPRECATION")
    private val events = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            synchronized(this@BluetoothHost) {
                if (!access) return
                try {
                    when (intent.action) {
                        BluetoothAdapter.ACTION_STATE_CHANGED -> {
                            if (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1) != BluetoothAdapter.STATE_ON)
                                clearRadio()
                            else refreshPaired()
                        }
                        BluetoothDevice.ACTION_BOND_STATE_CHANGED -> refreshPaired()
                        BluetoothDevice.ACTION_FOUND -> {
                            if (scan == null || !granted(scanPermission)) return
                            val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
                            if (foundIds.size < 100) {
                                remember(device, false, intent.getStringExtra(BluetoothDevice.EXTRA_NAME))
                            }
                        }
                        BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> finishScan()
                    }
                } catch (_: SecurityException) { disable() }
            }
        }
    }

    private val foundIds = mutableSetOf<Int>()
    private val timeout = Runnable {
        synchronized(this) { finishScan("Discovery timed out. Try again.") }
    }

    private fun remember(device: BluetoothDevice, paired: Boolean, label: String? = null) {
        val type = when (device.type) {
            BluetoothDevice.DEVICE_TYPE_CLASSIC -> "Classic"
            BluetoothDevice.DEVICE_TYPE_LE -> "BLE"
            BluetoothDevice.DEVICE_TYPE_DUAL -> "Dual"
            else -> "Unknown"
        }
        val peer = registry.remember(device, label ?: device.name, type, paired)
        if (!paired) foundIds.add(peer.id)
    }

    private fun refreshPaired() {
        val paired = adapter?.bondedDevices.orEmpty()
        registry.updateBonds(paired)
        paired.forEach { remember(it, true) }
    }

    @Synchronized fun enable() {
        check(adapter != null && granted(connectPermission)) { "Allow Bluetooth access in Android settings." }
        if (access) return
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
        }
        val flags = if (Build.VERSION.SDK_INT >= 33) Context.RECEIVER_EXPORTED else 0
        context.registerReceiver(events, filter, flags)
        access = true
        try {
            if (adapter.isEnabled) refreshPaired()
        } catch (e: Exception) {
            disable()
            throw e
        }
    }

    private fun clearRadio() {
        finishScan("Discovery stopped.")
        scanError = null
        registry.clear()
    }

    @Synchronized fun disable() {
        if (!access) return
        access = false
        clearRadio()
        context.unregisterReceiver(events)
    }

    @Synchronized fun inUse() = scan != null || registry.peers.any { it.active }

    @Synchronized fun state(): State {
        if (access && !granted(connectPermission)) disable()
        val on = access && adapter?.isEnabled == true
        if (!on && access) clearRadio()
        val canScan = on && granted(scanPermission)
        if (!canScan && scan != null) finishScan("Discovery permission lost.")
        return State(adapter != null, access, on, canScan, scan != null, scanError, registry.peers)
    }

    private fun requireRadio(): State {
        val current = state()
        check(current.access) { "Enable access in Shellcase > Access > Bluetooth." }
        check(current.radio) { "Turn on Bluetooth in Android settings." }
        return current
    }

    @Synchronized fun paired(): List<BluetoothPeer> {
        requireRadio()
        refreshPaired()
        return registry.peers.filter { it.paired }
    }

    @Synchronized fun startScan(): Scan {
        check(requireRadio().canScan) { "Grant Android scan permission in Access > Bluetooth > Scan nearby." }
        val radio = checkNotNull(adapter)
        check(scan == null && !radio.isDiscovering) { "Discovery already in progress." }
        check(!registry.busy) { "Close Bluetooth sessions before scanning." }
        // Android runs a simultaneous LE scan during classic discovery on dual-mode phones.
        check(radio.startDiscovery()) { "Android couldn’t start discovery. Check Bluetooth and location settings." }
        registry.clearNearby()
        scanError = null
        main.postDelayed(timeout, 25_000)
        return Scan().also { scan = it }
    }

    private fun finishScan(error: String? = null) {
        val pending = scan ?: return
        scan = null
        main.removeCallbacks(timeout)
        if (error != null) runCatching { adapter?.cancelDiscovery() }
        val results = registry.peers.filter { peer -> peer.id in foundIds }
        foundIds.clear()
        scanError = error
        pending.finish(results, error)
    }

    @Synchronized fun acquire(command: BluetoothCommand, cancel: () -> Unit): BluetoothDevice {
        requireRadio()
        check(scan == null) { "Wait for discovery to finish." }
        refreshPaired()
        return registry.acquire(command.id, command.op == "serial", cancel)
    }

    @Synchronized fun release(id: Int) {
        registry.release(id)
    }
}
