package com.vordhosbn.shellcase.cellular

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.SystemClock
import java.io.IOException
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection

/** One phone-approved test. No process-wide routing changes, caller-supplied URLs or redirects. */
internal class ConnectionTest(context: Context) {
    companion object {
        const val HOST = "connectivitycheck.gstatic.com"
    }

    private val cm = context.getSystemService(ConnectivityManager::class.java)

    fun run(action: CellAction, cancelled: () -> Boolean): List<TestResult> {
        val targets = when (action) {
            CellAction.BOTH -> listOf("wifi", "cellular")
            CellAction.WIFI -> listOf("wifi")
            CellAction.MOBILE -> listOf("cellular")
            CellAction.SETTINGS -> emptyList()
        }
        return targets.map { name ->
            try {
                when {
                    cancelled() -> TestResult(name, "cancelled")
                    cm == null -> TestResult(name, "unavailable")
                    name == "wifi" -> wifi(cm, cancelled)
                    else -> mobile(cm, cancelled)
                }
            } catch (_: SecurityException) {
                TestResult(name, "denied")
            } catch (_: RuntimeException) {
                TestResult(name, "unavailable")
            }
        }
    }

    // Only use an existing Wi-Fi connection. Never join a new network for a test.
    @Suppress("DEPRECATION")
    private fun wifi(cm: ConnectivityManager, cancelled: () -> Boolean): TestResult {
        val network = cm.allNetworks.firstOrNull {
            val caps = cm.getNetworkCapabilities(it) ?: return@firstOrNull false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } ?: return TestResult("wifi", "unavailable")
        return probe("wifi", network, cancelled)
    }

    private fun mobile(cm: ConnectivityManager, cancelled: () -> Boolean): TestResult {
        val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
        val done = CountDownLatch(1)
        var network: Network? = null
        val listener = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(link: Network) {
                network = link
                done.countDown()
            }
            override fun onUnavailable() = done.countDown()
        }
        cm.requestNetwork(request, listener, 10_000)
        try {
            val deadline = SystemClock.elapsedRealtime() + 11_000
            while (!done.await(250, TimeUnit.MILLISECONDS)) {
                if (cancelled()) return TestResult("cellular", "cancelled")
                if (SystemClock.elapsedRealtime() >= deadline) return TestResult("cellular", "timeout")
            }
            val link = network ?: return TestResult("cellular", "unavailable")
            return probe("cellular", link, cancelled)
        } finally {
            cm.unregisterNetworkCallback(listener)
        }
    }

    private fun probe(name: String, network: Network, cancelled: () -> Boolean): TestResult {
        if (cancelled()) return TestResult(name, "cancelled")
        val start = SystemClock.elapsedRealtime()
        try {
            network.getAllByName(HOST)
        } catch (_: IOException) {
            return TestResult(name, "dns_failed")
        }
        if (cancelled()) return TestResult(name, "cancelled")
        val resolved = SystemClock.elapsedRealtime()
        val dnsMs = resolved - start
        return try {
            val connection = network.openConnection(URL("https://$HOST/generate_204")) as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.connectTimeout = 5000
                connection.readTimeout = 5000
                val state = if (connection.responseCode == 204) "ok" else "unexpected_response"
                TestResult(name, state, dnsMs, SystemClock.elapsedRealtime() - resolved)
            } finally { connection.disconnect() }
        } catch (_: IOException) {
            TestResult(name, "https_failed", dnsMs)
        }
    }
}
