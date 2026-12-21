package com.vordhosbn.shellcase.wifi

import org.json.JSONArray
import org.json.JSONObject

/** Primary channel only. Channel numbers repeat across bands. */
internal fun channel(mhz: Int): Int? = when {
    mhz == 2484 -> 14
    mhz in 2412..2472 && (mhz - 2407) % 5 == 0 -> (mhz - 2407) / 5
    mhz in 4910..4980 && mhz % 5 == 0 -> (mhz - 4000) / 5
    mhz in 5005..5895 && mhz % 5 == 0 -> (mhz - 5000) / 5
    mhz == 5935 -> 2
    mhz in 5955..7115 && mhz % 5 == 0 -> (mhz - 5950) / 5
    mhz in 58320..69120 && (mhz - 56160) % 2160 == 0 -> (mhz - 56160) / 2160
    else -> null
}

internal fun JSONObject.frequency(mhz: Int) = put("frequency_mhz", mhz.takeIf { it > 0 })
    .put("channel", channel(mhz))

// Keep untrusted network names in JSON fields. Never reuse them as commands or UI prompts.
internal fun JSONObject.identity(ssid: String?, bssid: String?, share: Boolean): JSONObject = apply {
    if (share) {
        put("ssid", ssid?.takeUnless { it.isBlank() || it == "<unknown ssid>" })
        put("bssid", bssid?.takeUnless { it.isBlank() || it == "02:00:00:00:00:00" || it == "00:00:00:00:00:00" })
    }
}

internal data class AccessPoint(
    val ssid: String?, val bssid: String?, val mhz: Int, val width: String?,
    val rssi: Int, val capabilities: String?, val seenMicros: Long
) {
    fun json(nowMicros: Long) = JSONObject().frequency(mhz).identity(ssid, bssid, true)
        .put("width_mhz", width).put("rssi_dbm", rssi).put("capabilities", capabilities)
        .put("age_ms", if (seenMicros > 0) (nowMicros - seenMicros).coerceAtLeast(0) / 1000 else null)
}

internal fun scanReport(points: List<AccessPoint>, cached: Boolean, channels: Boolean, nowMicros: Long): JSONObject {
    val result = JSONObject().put("cached", cached)
    val rows = JSONArray()
    if (channels) {
        for ((mhz, group) in points.groupBy { it.mhz }.toSortedMap()) {
            rows.put(JSONObject().frequency(mhz).put("access_points", group.size)
                .put("strongest_dbm", group.maxOf { it.rssi }))
        }
        return result.put("channels", rows)
    }
    for (point in points.sortedByDescending { it.rssi }) rows.put(point.json(nowMicros))
    return result.put("networks", rows)
}
