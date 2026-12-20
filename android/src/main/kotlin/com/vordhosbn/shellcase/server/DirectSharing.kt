package com.vordhosbn.shellcase.server

import java.net.Inet4Address
import java.net.InetAddress

/** An IP alone can be reassigned to an entirely different network. */
@ConsistentCopyVisibility
internal data class DirectRoute private constructor(
    val network: Long,
    val device: String,
    val transport: Transport,
    val address: Inet4Address
) {
    enum class Transport(val label: String) { VPN("VPN"), WIFI("Wi-Fi") }
    val host: String get() = address.hostAddress!!
    val url get() = "http://$host:${T3Server.PORT}"

    companion object {
        fun privateAddress(network: Long, device: String, transport: Transport, address: InetAddress): DirectRoute? {
            if (device.isBlank() || address !is Inet4Address) return null
            // Some VPNs, including Tailscale, allocate addresses from 100.64.0.0/10.
            val bytes = address.address
            val shared = bytes[0].toInt() == 100 && (bytes[1].toInt() and 0xc0) == 0x40
            if (!address.isSiteLocalAddress && !(transport == Transport.VPN && shared)) return null
            return DirectRoute(network, device, transport, address)
        }
    }
}

/** Main-thread state for a single server run. Listener events arrive on the same thread. */
internal class DirectSharing(
    private val listen: (DirectRoute, (Boolean) -> Unit) -> AutoCloseable,
    private val changed: () -> Unit
) : AutoCloseable {
    data class State(
        val available: List<DirectRoute> = emptyList(),
        val active: DirectRoute? = null,
        val starting: DirectRoute? = null,
        val notice: String? = null
    ) {
        val pairingUrl get() = if (starting == null) active?.url ?: T3Server.ADDRESS else null
    }

    var state = State()
        private set
    private var listener: AutoCloseable? = null
    private var generation = 0

    fun update(routes: List<DirectRoute>) {
        // A socket bound to an IP cannot distinguish two networks advertising that IP.
        val available = routes.distinct().groupBy { it.address }.values.mapNotNull { it.singleOrNull() }
            .sortedWith(compareBy({ it.transport }, { it.host }))
        state = state.copy(available = available)
        val selected = state.active ?: state.starting
        if (selected != null && selected !in available) {
            lost(selected)
        }
    }

    private fun lost(route: DirectRoute) {
        stop("Sharing stopped on ${route.host}. Direct access is back to this device only.")
    }

    fun select(route: DirectRoute) {
        if (route !in state.available || route == state.active || route == state.starting) return
        stop()
        state = state.copy(starting = route)
        val attempt = generation
        listener = listen(route) { bound ->
            // The worker can report a late bind or failure after a rapid switch, including A → B → A.
            if (generation == attempt) {
                if (bound) {
                    state = state.copy(active = route, starting = null)
                    changed()
                } else if (state.active == route) {
                    // Android may close the socket before reporting loss of the network.
                    lost(route)
                } else stop("Cannot share on ${route.host}. Check the network and port ${T3Server.PORT}.")
            }
        }
    }

    fun stop(notice: String? = null) {
        generation++
        listener?.close()
        listener = null
        state = state.copy(active = null, starting = null, notice = notice)
        changed()
    }

    override fun close() {
        state = State()
        stop()
    }
}
