package com.vordhosbn.shellcase.gps

import android.annotation.SuppressLint
import android.location.GnssMeasurementsEvent
import android.location.GnssNavigationMessage
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.OnNmeaMessageListener
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.location.LocationManagerCompat

/** Share one GPS request among live subscribers. Open the higher-volume feeds only while subscribed. */
@SuppressLint("MissingPermission") // GpsHost checks precise access before starting and before delivery.
internal class GpsReceiver(
    private val manager: LocationManager, mode: GpsMode, private val disabled: (GpsReceiver) -> Unit
) : AutoCloseable {
    val session = GpsSession(mode, ::start, ::stop)
    private val handler = Handler(Looper.getMainLooper())
    private var skyAvailable = false
    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            session.fix(Sample(location.elapsedRealtimeNanos / 1_000_000L) { location.report().toString() })
        }
        override fun onProviderDisabled(provider: String) = disabled(this@GpsReceiver)
        override fun onProviderEnabled(provider: String) {}
        @Deprecated("Required before Android 11")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }
    private val sky = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            val total = status.satelliteCount
            session.sky(total, (0 until total).count(status::usedInFix),
                Sample(SystemClock.elapsedRealtime()) { status.report().toString() })
        }
    }

    private fun start() {
        manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, listener, handler.looper)
        skyAvailable = manager.registerGnssStatusCallback(sky, handler)
    }

    fun subscribe(command: GpsCommand): GpsSession.Subscription {
        val feed = requireNotNull(command.feed)
        return session.subscribe(feed, SystemClock.elapsedRealtime(), command.interval) register@{ client ->
            fun send(line: () -> String) = session.offer(client, Sample(SystemClock.elapsedRealtime(), line))
            when (feed) {
                Feed.FIX -> null
                Feed.SATELLITES -> {
                    if (!skyAvailable) throw GpsError("Satellite status unavailable.")
                    null
                }
                Feed.NMEA -> {
                    val callback = OnNmeaMessageListener { line, _ -> nmeaLine(line)?.let { send { it } } }
                    if (!manager.addNmeaListener(callback, handler)) throw GpsError("NMEA unavailable.")
                    return@register { manager.removeNmeaListener(callback) }
                }
                Feed.RAW -> {
                    val callback = object : GnssMeasurementsEvent.Callback() {
                        override fun onGnssMeasurementsReceived(event: GnssMeasurementsEvent) =
                            send { event.report().toString() }
                    }
                    // Compat avoids the Android 11 pre-QPR1 platform registration crash.
                    if (!LocationManagerCompat.registerGnssMeasurementsCallback(manager, callback, handler))
                        throw GpsError("Raw GNSS measurements unavailable.")
                    return@register { LocationManagerCompat.unregisterGnssMeasurementsCallback(manager, callback) }
                }
                Feed.NAVIGATION -> {
                    val callback = object : GnssNavigationMessage.Callback() {
                        override fun onGnssNavigationMessageReceived(event: GnssNavigationMessage) =
                            send { event.report().toString() }
                    }
                    if (!manager.registerGnssNavigationMessageCallback(callback, handler))
                        throw GpsError("Navigation messages unavailable.")
                    return@register { manager.unregisterGnssNavigationMessageCallback(callback) }
                }
            }
        }
    }

    override fun close() = session.close()

    private fun stop() {
        runCatching { manager.removeUpdates(listener) }
        if (skyAvailable) runCatching { manager.unregisterGnssStatusCallback(sky) }
        skyAvailable = false
    }
}
