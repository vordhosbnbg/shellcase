@file:Suppress("DEPRECATION")

package com.vordhosbn.shellcase.cellular

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.SystemClock
import android.telephony.*
import com.vordhosbn.shellcase.runtime.RadioAccess
import com.vordhosbn.shellcase.runtime.RadioError
import com.vordhosbn.shellcase.runtime.listenLocal
import com.vordhosbn.shellcase.runtime.serveRadio
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Only explicitly selected fields cross the bridge. Never serialize framework objects. */
@SuppressLint("MissingPermission")
internal class CellHost(private val context: Context) {
    companion object {
        val commands = setOf("status", "capabilities", "signal", "cells", "cells cached", "sims",
            "settings", "test status", "test cellular", "test wifi", "test both")
    }

    private val phone = context.getSystemService(TelephonyManager::class.java)
    private val subscriptions = context.getSystemService(SubscriptionManager::class.java)
    private val location = context.getSystemService(LocationManager::class.java)
    private val refreshing = AtomicBoolean()
    private val features = context.packageManager
    val supported = phone != null && features.hasSystemFeature(
        if (Build.VERSION.SDK_INT >= 33) PackageManager.FEATURE_TELEPHONY_RADIO_ACCESS
        else PackageManager.FEATURE_TELEPHONY)
    val access = CellAccess(SystemClock::elapsedRealtime)
    val socket by lazy {
        try {
            listenLocal("cell") { serveRadio(it, "Cellular", access, commands, ::monitorsChanged, ::handle) }
        } catch (_: IOException) { null }
    }

    private fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    val precise get() = granted(Manifest.permission.ACCESS_FINE_LOCATION)
    val phonePermission get() = granted(Manifest.permission.READ_PHONE_STATE)
    val locationEnabled get() = location?.isLocationEnabled == true
    private val canReadCells get() = access.details != null && precise && locationEnabled
    private val canReadSims get() = access.sims != null && phonePermission
    private val activeId get() = if (Build.VERSION.SDK_INT >= 30) SubscriptionManager.getActiveDataSubscriptionId()
        else SubscriptionManager.getDefaultDataSubscriptionId()

    private fun manager(id: Int): TelephonyManager {
        val base = phone ?: throw RadioError("Cellular unavailable.")
        return if (SubscriptionManager.isValidSubscriptionId(id)) base.createForSubscriptionId(id) else base
    }

    // LISTEN_SERVICE_STATE also works on Android 10 and 11. Retain only the registration state.
    private var listener: PhoneStateListener? = null
    private var observed: TelephonyManager? = null
    private var observedId: Int? = null
    @Volatile private var registration: Pair<Int, String>? = null

    private fun observe(id: Int) {
        if (observedId == id) return
        stopObserving()
        val manager = manager(id)
        val current = object : PhoneStateListener(context.mainExecutor) {
            override fun onServiceStateChanged(state: ServiceState) {
                if (listener !== this) return
                registration = id to when (state.state) {
                    ServiceState.STATE_IN_SERVICE -> "in_service"
                    ServiceState.STATE_OUT_OF_SERVICE -> "out_of_service"
                    ServiceState.STATE_EMERGENCY_ONLY -> "emergency_only"
                    ServiceState.STATE_POWER_OFF -> "radio_off"
                    else -> "unknown"
                }
            }
        }
        listener = current
        observed = manager
        manager.listen(current, PhoneStateListener.LISTEN_SERVICE_STATE)
        observedId = id
    }

    private fun stopObserving() {
        listener?.let { runCatching { observed?.listen(it, PhoneStateListener.LISTEN_NONE) } }
        listener = null
        observed = null
        observedId = null
        registration = null
    }

    fun enable() {
        if (!supported) return
        access.enable()
    }

    private fun monitorsChanged() {
        context.mainExecutor.execute {
            if ((access.session?.monitors?.get() ?: 0) > 0) runCatching { observe(activeId) }
            else stopObserving()
        }
    }

    fun disable() {
        access.disable()
        stopObserving()
    }

    fun confirm(request: CellRequest): Boolean {
        if (!access.decide(request, true)) return false
        if (request.action != CellAction.SETTINGS) {
            val session = access.requireSession()
            thread(name = "cell-test", isDaemon = true) {
                val results = ConnectionTest(context).run(request.action) { session !== access.session }
                access.finish(request, results)
            }
        }
        return true
    }

    private fun capabilities() = JSONObject().put("supported", supported)
        .put("mobile_data", if (Build.VERSION.SDK_INT >= 33)
            features.hasSystemFeature(PackageManager.FEATURE_TELEPHONY_DATA) else null)
        .put("esim", features.hasSystemFeature(PackageManager.FEATURE_TELEPHONY_EUICC))
        .put("ims", features.hasSystemFeature(PackageManager.FEATURE_TELEPHONY_IMS))
        .put("supported_modems", if (Build.VERSION.SDK_INT >= 30 && supported) phone?.supportedModemCount else null)
        .put("raw_radio", false)

    private fun connection(tm: TelephonyManager): JSONObject {
        val result = JSONObject().put("carrier", tm.networkOperatorName?.takeIf { it.isNotBlank() })
            .put("roaming", tm.isNetworkRoaming)
            .put("data_state", when (tm.dataState) {
                TelephonyManager.DATA_CONNECTED -> "connected"
                TelephonyManager.DATA_CONNECTING -> "connecting"
                TelephonyManager.DATA_SUSPENDED -> "suspended"
                TelephonyManager.DATA_DISCONNECTED -> "disconnected"
                TelephonyManager.DATA_DISCONNECTING -> "disconnecting"
                else -> "unknown"
            })
        if (Build.VERSION.SDK_INT >= 33 || canReadSims) {
            result.put("data_technology", runCatching { technology(tm.dataNetworkType) }.getOrNull())
        }
        return result
    }

    fun summary(): String {
        val tm = manager(activeId)
        val strength = tm.signalStrength?.cellSignalStrengths.orEmpty()
        return strength.filter { it.dbm in -160..0 }.joinToString(" · ") {
            "${it.measurements().getString("technology")} ${it.dbm} dBm"
        }
            .ifEmpty { "No signal measurement" }
    }

    private fun status(): JSONObject {
        val session = access.session
        val result = JSONObject().put("supported", supported).put("access", session != null)
        if (session == null) return result
        val id = activeId
        val manager = manager(id)
        val state = registration
        if (session.monitors.get() > 0 && state?.first != id) monitorsChanged()
        result.put("timestamp_ms", System.currentTimeMillis()).put("network", connection(manager))
            .put("service", state?.takeIf { it.first == id }?.second)
            .put("signal", manager.signalStrength?.report()).put("details", canReadCells)
            .put("subscriptions", canReadSims).put("pending", access.pending()?.action?.command)
        if (session !== access.session) throw RadioError("Cellular access ended.")
        return result
    }

    private fun sims(): JSONObject {
        val token = access.sims
        if (!canReadSims) throw RadioError("Share subscriptions in Shellcase > Access > Cellular.")
        val active = activeId
        val rows = JSONArray()
        for (sim in subscriptions?.activeSubscriptionInfoList.orEmpty()) {
            val tm = manager(sim.subscriptionId)
            val row = JSONObject().put("slot", sim.simSlotIndex).put("embedded", sim.isEmbedded)
                .put("active_data", sim.subscriptionId == active)
                .put("carrier", sim.carrierName?.toString()?.takeIf { it.isNotBlank() })
            rows.put(row.put("network", connection(tm)).put("signal", tm.signalStrength?.report()))
        }
        if (access.sims !== token || !canReadSims) throw RadioError("Subscription sharing ended.")
        return JSONObject().put("sims", rows)
    }

    private fun update(tm: TelephonyManager, token: Any): List<CellInfo> {
        if (!refreshing.compareAndSet(false, true)) throw RadioError("A cell update is already pending.")
        try {
            val done = CountDownLatch(1)
            var reply: List<CellInfo>? = null
            tm.requestCellInfoUpdate(context.mainExecutor, object : TelephonyManager.CellInfoCallback() {
                override fun onCellInfo(info: List<CellInfo>) {
                    reply = info
                    done.countDown()
                }
                override fun onError(errorCode: Int, detail: Throwable?) = done.countDown()
            })
            val deadline = SystemClock.elapsedRealtime() + 12_000
            while (!done.await(250, TimeUnit.MILLISECONDS)) {
                if (token !== access.details) throw RadioError("Cell sharing ended.")
                if (SystemClock.elapsedRealtime() >= deadline) throw RadioError("Update timed out. Try cells --cached.")
            }
            return reply ?: throw RadioError("Android could not update cells. Try cells --cached.")
        } finally { refreshing.set(false) }
    }

    private fun cells(cached: Boolean, servingOnly: Boolean): JSONArray {
        val token = access.details ?: throw RadioError("Share cell details in Shellcase > Access > Cellular.")
        if (!canReadCells) throw RadioError("Enable precise location and turn on Android Location.")
        val records = if (cached) phone?.allCellInfo.orEmpty() else update(manager(activeId), token)
        val rows = JSONArray()
        records.filter { !servingOnly || it.isRegistered }.forEach { rows.put(it.observation()) }
        if (access.details !== token || !canReadCells) throw RadioError("Cell sharing ended.")
        return rows
    }

    private fun handle(op: String): JSONObject {
        if (op == "status") return status()
        if (op == "capabilities") return capabilities()
        val session = access.requireSession()
        val result = when (op) {
            "signal" -> JSONObject().put("timestamp_ms", System.currentTimeMillis())
                .put("signal", manager(activeId).signalStrength?.report() ?: JSONObject.NULL)
            "cells", "cells cached" -> JSONObject().put("source", if (op == "cells") "requested" else "cache")
                .put("cells", cells(op != "cells", false))
            "monitor" -> status().apply {
                if (canReadCells) {
                    try { put("serving", cells(cached = true, servingOnly = true)) }
                    catch (_: SecurityException) { put("details", false) }
                    catch (_: RadioError) { put("details", false) }
                }
            }
            "sims" -> sims()
            "test status" -> access.testStatus()?.json() ?: JSONObject().put("state", "idle")
            else -> {
                val action = CellAction.entries.single { it.command == op }
                access.request(action)
                JSONObject().put("pending", op)
                    .put("next", "Confirm in Shellcase > Access > Cellular within 60 seconds.")
            }
        }
        if (access.session !== session) throw RadioError("Cellular access ended.")
        return result
    }
}
