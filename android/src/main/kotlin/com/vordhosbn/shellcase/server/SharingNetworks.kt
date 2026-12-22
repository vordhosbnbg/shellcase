package com.vordhosbn.shellcase.server

import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import com.vordhosbn.shellcase.server.DirectRoute.Transport
import java.net.InetSocketAddress
import kotlin.concurrent.thread

/** Observe all app-visible Wi-Fi and VPN links, including Wi-Fi underneath a VPN. */
internal class SharingNetworks(
    private val connectivity: ConnectivityManager,
    private val main: Handler,
    changed: () -> Unit,
    private val connectionFailed: () -> Unit
) : AutoCloseable {
    val sharing = DirectSharing(::listen, changed)
    private val transports = mutableMapOf<Network, Transport>()
    private val links = mutableMapOf<Network, LinkProperties>()
    private val blocked = mutableSetOf<Network>()
    private val registered: Boolean
    private var closed = false

    private fun publish() {
        if (closed) return
        sharing.update(links.flatMap { (network, link) ->
            if (network in blocked) return@flatMap emptyList()
            val kind = transports[network] ?: return@flatMap emptyList()
            val device = link.interfaceName ?: return@flatMap emptyList()
            link.linkAddresses.mapNotNull {
                DirectRoute.privateAddress(network.networkHandle, device, kind, it.address)
            }
        })
    }

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> transports[network] = Transport.VPN
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                    !caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> transports[network] = Transport.WIFI
                else -> transports.remove(network)
            }
            publish()
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            links[network] = linkProperties
            publish()
        }

        override fun onBlockedStatusChanged(network: Network, isBlocked: Boolean) {
            if (isBlocked) blocked.add(network) else blocked.remove(network)
            publish()
        }

        override fun onLost(network: Network) {
            blocked.remove(network)
            transports.remove(network)
            links.remove(network)
            publish()
        }
    }

    init {
        val request = NetworkRequest.Builder()
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
            .build()
        registered = try {
            connectivity.registerNetworkCallback(request, callback, main)
            true
        } catch (_: RuntimeException) {
            // Android can deny network callbacks. Loopback pairing is still usable.
            sharing.stop("Network discovery unavailable. Direct access is limited to this device.")
            false
        }
    }

    private fun listen(route: DirectRoute, result: (Boolean) -> Unit): AutoCloseable {
        val forwarder = TcpForwarder(InetSocketAddress(route.address, T3Server.PORT),
            InetSocketAddress("127.0.0.1", T3Server.PORT)) {
            main.post { if (!closed) connectionFailed() }
        }
        thread(name = "T3 direct listener") {
            try {
                forwarder.serve { main.post { result(true) } }
            } catch (_: Exception) {
                main.post { result(false) }
            }
        }
        return forwarder
    }

    override fun close() {
        closed = true
        sharing.close()
        if (registered) connectivity.unregisterNetworkCallback(callback)
    }
}
