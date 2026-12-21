package com.vordhosbn.shellcase.cellular

import android.os.Build
import android.os.SystemClock
import android.telephony.*
import org.json.JSONArray
import org.json.JSONObject

/** The modem uses MAX_VALUE for measurements it cannot provide. Zero is often valid. */
internal fun JSONObject.reading(name: String, value: Int) = apply {
    if (value != CellInfo.UNAVAILABLE) put(name, value)
}

internal fun JSONObject.age(measured: Long, now: Long) = apply {
    if (measured in 1..now) put("age_ms", now - measured)
}

internal fun technology(type: Int) = when (type) {
    TelephonyManager.NETWORK_TYPE_LTE -> "LTE"
    TelephonyManager.NETWORK_TYPE_NR -> "NR"
    TelephonyManager.NETWORK_TYPE_IWLAN -> "IWLAN"
    TelephonyManager.NETWORK_TYPE_GSM -> "GSM"
    TelephonyManager.NETWORK_TYPE_GPRS -> "GPRS"
    TelephonyManager.NETWORK_TYPE_EDGE -> "EDGE"
    TelephonyManager.NETWORK_TYPE_UMTS -> "UMTS"
    TelephonyManager.NETWORK_TYPE_HSPA -> "HSPA"
    TelephonyManager.NETWORK_TYPE_HSPAP -> "HSPA+"
    TelephonyManager.NETWORK_TYPE_HSDPA -> "HSDPA"
    TelephonyManager.NETWORK_TYPE_HSUPA -> "HSUPA"
    TelephonyManager.NETWORK_TYPE_TD_SCDMA -> "TD-SCDMA"
    TelephonyManager.NETWORK_TYPE_UNKNOWN -> "unknown"
    else -> "other"
}

internal fun SignalStrength.report(): JSONObject {
    val result = JSONObject().put("level", level)
    if (Build.VERSION.SDK_INT >= 30) result.age(timestampMillis, SystemClock.elapsedRealtime())
    val rows = JSONArray()
    cellSignalStrengths.forEach { rows.put(it.measurements()) }
    return result.put("radios", rows)
}

internal fun CellSignalStrength.measurements(): JSONObject {
    val result = JSONObject().reading("dbm", dbm).put("level", level)
    return when (this) {
        is CellSignalStrengthLte -> result.put("technology", "LTE").reading("rsrp_dbm", rsrp)
            .reading("rsrq_db", rsrq).reading("rssi_dbm", rssi).reading("rssnr_db", rssnr)
        is CellSignalStrengthNr -> result.put("technology", "NR").reading("ss_rsrp_dbm", ssRsrp)
            .reading("ss_rsrq_db", ssRsrq).reading("ss_sinr_db", ssSinr)
            .reading("csi_rsrp_dbm", csiRsrp).reading("csi_rsrq_db", csiRsrq).reading("csi_sinr_db", csiSinr)
        is CellSignalStrengthGsm -> result.put("technology", "GSM").apply {
            if (Build.VERSION.SDK_INT >= 30) reading("rssi_dbm", rssi)
        }
        is CellSignalStrengthWcdma -> result.put("technology", "WCDMA")
        is CellSignalStrengthTdscdma -> result.put("technology", "TD-SCDMA")
        is CellSignalStrengthCdma -> result.put("technology", "CDMA")
        else -> result.put("technology", "other")
    }
}

// API 29 exposes identity and strength on each concrete type, API 30 adds them to CellInfo.
@Suppress("DEPRECATION")
internal fun CellInfo.observation(): JSONObject {
    val measured = if (Build.VERSION.SDK_INT >= 30) timestampMillis else timeStamp / 1_000_000L
    val result = JSONObject().put("registered", isRegistered).age(measured, SystemClock.elapsedRealtime())
    val (id, signal) = when (this) {
        is CellInfoLte -> cellIdentity to cellSignalStrength
        is CellInfoNr -> cellIdentity to cellSignalStrength
        is CellInfoGsm -> cellIdentity to cellSignalStrength
        is CellInfoWcdma -> cellIdentity to cellSignalStrength
        is CellInfoTdscdma -> cellIdentity to cellSignalStrength
        is CellInfoCdma -> cellIdentity to cellSignalStrength
        else -> return result
    }
    result.put("signal", signal.measurements())
    when (id) {
        is CellIdentityLte -> {
            result.reading("ci", id.ci).reading("pci", id.pci).reading("tac", id.tac)
                .reading("earfcn", id.earfcn).reading("bandwidth_khz", id.bandwidth)
                .put("mcc", id.mccString).put("mnc", id.mncString)
            if (Build.VERSION.SDK_INT >= 30) result.put("bands", JSONArray(id.bands))
        }
        is CellIdentityNr -> {
            if (id.nci != CellInfo.UNAVAILABLE_LONG) result.put("nci", id.nci)
            result.reading("pci", id.pci).reading("tac", id.tac).reading("nrarfcn", id.nrarfcn)
                .put("mcc", id.mccString).put("mnc", id.mncString)
            if (Build.VERSION.SDK_INT >= 30) result.put("bands", JSONArray(id.bands))
        }
        is CellIdentityGsm -> result.reading("cid", id.cid).reading("lac", id.lac).reading("arfcn", id.arfcn)
        is CellIdentityWcdma -> result.reading("cid", id.cid).reading("lac", id.lac)
            .reading("uarfcn", id.uarfcn).reading("psc", id.psc)
        is CellIdentityTdscdma -> result.reading("cid", id.cid).reading("lac", id.lac)
            .reading("uarfcn", id.uarfcn)
        is CellIdentityCdma -> result.reading("base_station", id.basestationId)
    }
    return result
}
