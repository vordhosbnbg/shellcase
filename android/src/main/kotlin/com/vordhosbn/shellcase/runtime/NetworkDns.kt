package com.vordhosbn.shellcase.runtime

import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.os.Handler
import android.os.HandlerThread

/** Watch the default network for the lifetime of the foreground service. */
class NetworkDns(private val connectivity: ConnectivityManager, refresh: () -> Unit) : AutoCloseable {
    private val worker = HandlerThread("Shellcase DNS")
    private val handler: Handler
    private val update = Runnable(refresh)
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            // A new default network also gets this callback. Coalesce bursts off the main thread.
            handler.removeCallbacks(update)
            handler.postDelayed(update, 250)
        }
    }

    init {
        worker.start()
        handler = Handler(worker.looper)
        connectivity.registerDefaultNetworkCallback(callback, handler)
    }

    override fun close() {
        connectivity.unregisterNetworkCallback(callback)
        handler.removeCallbacks(update)
        worker.quitSafely()
    }
}
