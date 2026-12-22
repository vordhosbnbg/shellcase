package com.vordhosbn.shellcase.wifi

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.ScanResult
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import com.vordhosbn.shellcase.runtime.RadioError
import com.vordhosbn.shellcase.runtime.listenLocal
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal class WifiHost(private val context: Context) {
    private val wifi = context.getSystemService(WifiManager::class.java)
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val location = context.getSystemService(LocationManager::class.java)
    private val scanning = AtomicBoolean()
    val access = WifiAccess(SystemClock::elapsedRealtime)
    val hotspot = LocalHotspot(wifi)
    val supported = wifi != null && context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI)
    val socket by lazy {
        try { listenLocal("wifi", WifiBridge(this)::serve) } catch (_: IOException) { null }
    }

    val precise get() = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED
    val locationEnabled get() = location?.isLocationEnabled == true
    private val canReadDetails get() = access.details != null && precise && locationEnabled

    fun disable() {
        access.disable()
        hotspot.stop()
    }

    @Suppress("DEPRECATION")
    fun linkSummary(): String {
        if (wifi?.isWifiEnabled != true) return "Wi-Fi is off"
        val info = wifi.connectionInfo ?: return "No Wi-Fi link"
        if (info.frequency <= 0) return "No Wi-Fi link"
        return listOfNotNull(
            "${info.frequency} MHz",
            channel(info.frequency)?.let { "Channel $it" },
            info.rssi.takeIf { it in -126..0 }?.let { "$it dBm" }
        ).joinToString(" · ")
    }

    fun capabilities(): JSONObject {
        val result = JSONObject().put("supported", supported).put("raw_80211", false)
        val manager = wifi?.takeIf { supported } ?: return result
        return result.put("band_5ghz", manager.is5GHzBandSupported)
            .put("band_6ghz", if (Build.VERSION.SDK_INT >= 30) manager.is6GHzBandSupported else null)
            .put("band_60ghz", if (Build.VERSION.SDK_INT >= 31) manager.is60GHzBandSupported else null)
            .put("wifi_direct", manager.isP2pSupported)
            .put("wifi_aware", context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_AWARE))
            .put("wifi_rtt", context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_RTT))
            .put("wpa3_sae", manager.isWpa3SaeSupported)
            .put("concurrent_station_hotspot", if (Build.VERSION.SDK_INT >= 30) manager.isStaApConcurrencySupported else null)
    }

    fun status(): JSONObject {
        val session = access.session
        val result = JSONObject().put("supported", supported).put("access", session != null)
        if (session == null || wifi == null) return result
        val details = access.details
        val link = link()
        result.put("timestamp_ms", System.currentTimeMillis()).put("radio", wifi.isWifiEnabled)
            .put("connected", link != null).put("hotspot", hotspot.state)
            .put("pending", access.pending()?.action?.command)
        link?.let {
            result.put("interface", it.name).put("addresses", JSONArray(it.addresses))
                .put("gateways", JSONArray(it.gateways)).put("dns", JSONArray(it.dns))
                .put("validated", it.validated)
            it.info?.let { info ->
                result.frequency(info.frequency).put("rssi_dbm", info.rssi.takeIf { dbm -> dbm in -126..0 })
                    .put("rx_mbps", info.rxLinkSpeedMbps.takeIf { speed -> speed > 0 })
                    .put("tx_mbps", info.txLinkSpeedMbps.takeIf { speed -> speed > 0 })
            }
        }
        val share = details != null && access.details === details && canReadDetails
        result.put("details", share)
        if (share) link?.info?.let { result.identity(it.ssid?.removeSurrounding("\""), it.bssid, true) }
        if (access.session !== session) throw RadioError("Wi-Fi access ended.")
        return result
    }

    private data class Link(
        val name: String?, val addresses: List<String>, val gateways: List<String>, val dns: List<String>,
        val validated: Boolean, val info: WifiInfo?
    )

    // Read the physical Wi-Fi link even if a VPN or mobile data is the default route.
    // The legacy WifiInfo getter also works on API 29 and can include permitted identifiers
    // that Android redacts from synchronous NetworkCapabilities on newer releases.
    @Suppress("DEPRECATION")
    private fun link(): Link? {
        val cm = connectivity ?: return null
        val active = cm.activeNetwork
        for (network in cm.allNetworks.sortedByDescending { it == active }) {
            val caps = cm.getNetworkCapabilities(network) ?: continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) continue
            val props = cm.getLinkProperties(network) ?: continue
            val info = runCatching { wifi?.connectionInfo }.getOrNull()
                ?.takeIf { it.frequency > 0 } ?: (caps.transportInfo as? WifiInfo)
            return Link(props.interfaceName, props.linkAddresses.map { "${it.address.hostAddress}/${it.prefixLength}" },
                props.routes.filter { it.isDefaultRoute && it.hasGateway() }.mapNotNull { it.gateway?.hostAddress },
                props.dnsServers.mapNotNull { it.hostAddress },
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED), info)
        }
        return null
    }

    fun request(action: WifiAction): JSONObject {
        if (action == WifiAction.START && hotspot.busy) throw RadioError("A local hotspot is already active or starting.")
        if (action == WifiAction.STOP && !hotspot.busy) throw RadioError("No Shellcase hotspot is running.")
        val pending = access.queue(action)
        return JSONObject().put("pending", pending.action.command)
            .put("next", "Confirm in Shellcase > Access > Wi-Fi within 60 seconds. No change has been made.")
    }

    fun hotspotStatus(): JSONObject {
        access.requireSession()
        return JSONObject().put("hotspot", hotspot.state).put("error", hotspot.error)
            .put("pending", access.pending()?.action?.command)
    }

    private fun requireDetails(): Any {
        access.requireSession()
        val grant = access.details ?: throw RadioError("Share network details in Shellcase > Access > Wi-Fi.")
        if (!precise || !locationEnabled) throw RadioError("Enable precise location for Shellcase and turn on Android Location.")
        return grant
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun scan(op: String): JSONObject {
        val grant = requireDetails()
        val manager = wifi ?: throw RadioError("Wi-Fi unavailable.")
        val cached = op != "scan"
        if (!cached) refresh(manager, grant)
        if (grant !== requireDetails()) throw RadioError("Network sharing ended.")
        val points = manager.scanResults.map {
            val width = when (it.channelWidth) {
                ScanResult.CHANNEL_WIDTH_20MHZ -> "20"
                ScanResult.CHANNEL_WIDTH_40MHZ -> "40"
                ScanResult.CHANNEL_WIDTH_80MHZ -> "80"
                ScanResult.CHANNEL_WIDTH_160MHZ -> "160"
                ScanResult.CHANNEL_WIDTH_80MHZ_PLUS_MHZ -> "80+80"
                ScanResult.CHANNEL_WIDTH_320MHZ -> "320"
                else -> null
            }
            AccessPoint(it.SSID, it.BSSID, it.frequency, width, it.level, it.capabilities, it.timestamp)
        }
        val result = scanReport(points, cached, op == "channels", SystemClock.elapsedRealtimeNanos() / 1000)
        if (grant !== requireDetails()) throw RadioError("Network sharing ended.")
        return result
    }

    // Only the explicit scan command can initiate a scan. Android may throttle it.
    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    private fun refresh(manager: WifiManager, grant: Any) {
        if (!scanning.compareAndSet(false, true)) throw RadioError("Another Wi-Fi scan is in progress.")
        val done = CountDownLatch(1)
        var updated = false
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != WifiManager.SCAN_RESULTS_AVAILABLE_ACTION) return
                updated = intent.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false)
                done.countDown()
            }
        }
        try {
            val filter = IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
            if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else context.registerReceiver(receiver, filter)
            try {
                if (grant !== requireDetails()) throw RadioError("Network sharing ended.")
                if (!manager.startScan()) throw RadioError("Android refused or throttled the scan. Try scan --cached.")
                val deadline = SystemClock.elapsedRealtime() + 20_000
                while (!done.await(250, TimeUnit.MILLISECONDS)) {
                    if (grant !== access.details) throw RadioError("Network sharing ended.")
                    if (SystemClock.elapsedRealtime() >= deadline) throw RadioError("Wi-Fi scan timed out. Try scan --cached.")
                }
                if (!updated) throw RadioError("Android did not update scan results. Try scan --cached.")
            } finally { context.unregisterReceiver(receiver) }
        } finally { scanning.set(false) }
    }
}
