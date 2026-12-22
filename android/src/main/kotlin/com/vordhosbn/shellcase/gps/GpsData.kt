package com.vordhosbn.shellcase.gps

import android.location.GnssMeasurement
import android.location.GnssMeasurementsEvent
import android.location.GnssNavigationMessage
import android.location.GnssStatus
import android.location.Location
import android.os.Build
import android.os.SystemClock
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

private fun constellation(type: Int) = when (type) {
    GnssStatus.CONSTELLATION_GPS -> "GPS"
    GnssStatus.CONSTELLATION_SBAS -> "SBAS"
    GnssStatus.CONSTELLATION_GLONASS -> "GLONASS"
    GnssStatus.CONSTELLATION_QZSS -> "QZSS"
    GnssStatus.CONSTELLATION_BEIDOU -> "BeiDou"
    GnssStatus.CONSTELLATION_GALILEO -> "Galileo"
    GnssStatus.CONSTELLATION_IRNSS -> "IRNSS"
    else -> "unknown"
}

private fun JSONObject.number(key: String, value: Number) {
    if (value.toDouble().isFinite()) put(key, value)
}

@Suppress("DEPRECATION")
internal fun Location.report() = JSONObject().apply {
    put("provider", provider)
    put("time_ms", time)
    put("age_ms", (SystemClock.elapsedRealtime() - elapsedRealtimeNanos / 1_000_000L).coerceAtLeast(0))
    put("mock", if (Build.VERSION.SDK_INT >= 31) isMock else isFromMockProvider)
    put("latitude", latitude)
    put("longitude", longitude)
    if (hasAccuracy()) number("accuracy_m", accuracy)
    if (hasAltitude()) number("altitude_wgs84_m", altitude)
    if (hasVerticalAccuracy()) number("vertical_accuracy_m", verticalAccuracyMeters)
    if (Build.VERSION.SDK_INT >= 34 && hasMslAltitude()) number("altitude_msl_m", mslAltitudeMeters)
    if (hasSpeed()) number("speed_mps", speed)
    if (hasSpeedAccuracy()) number("speed_accuracy_mps", speedAccuracyMetersPerSecond)
    if (hasBearing()) number("bearing_deg", bearing)
    if (hasBearingAccuracy()) number("bearing_accuracy_deg", bearingAccuracyDegrees)
}

internal fun GnssStatus.report() = JSONObject().put("satellites", JSONArray().apply {
    for (i in 0 until satelliteCount) put(JSONObject().apply {
        put("constellation", constellation(getConstellationType(i)))
        put("svid", getSvid(i))
        put("used_in_fix", usedInFix(i))
        number("cn0_dbhz", getCn0DbHz(i))
        number("azimuth_deg", getAzimuthDegrees(i))
        number("elevation_deg", getElevationDegrees(i))
        if (hasCarrierFrequencyHz(i)) number("carrier_hz", getCarrierFrequencyHz(i))
    })
})

internal fun GnssMeasurementsEvent.report() = JSONObject().apply {
    put("clock", JSONObject().apply {
        put("time_ns", clock.timeNanos)
        put("discontinuities", clock.hardwareClockDiscontinuityCount)
        if (clock.hasFullBiasNanos()) put("full_bias_ns", clock.fullBiasNanos)
        if (clock.hasBiasNanos()) number("bias_ns", clock.biasNanos)
        if (clock.hasBiasUncertaintyNanos()) number("bias_uncertainty_ns", clock.biasUncertaintyNanos)
        if (clock.hasDriftNanosPerSecond()) number("drift_ns_per_s", clock.driftNanosPerSecond)
        if (clock.hasLeapSecond()) put("leap_second", clock.leapSecond)
    })
    put("measurements", JSONArray().apply {
        for (m in measurements) put(JSONObject().apply {
            put("constellation", constellation(m.constellationType))
            put("svid", m.svid)
            put("state", m.state)
            number("cn0_dbhz", m.cn0DbHz)
            if (m.hasCarrierFrequencyHz()) number("carrier_hz", m.carrierFrequencyHz)
            if (m.hasCodeType()) put("code_type", m.codeType)
            number("time_offset_ns", m.timeOffsetNanos)
            put("received_sv_time_ns", m.receivedSvTimeNanos)
            put("received_sv_time_uncertainty_ns", m.receivedSvTimeUncertaintyNanos)
            number("pseudorange_rate_mps", m.pseudorangeRateMetersPerSecond)
            number("pseudorange_rate_uncertainty_mps", m.pseudorangeRateUncertaintyMetersPerSecond)
            put("adr_state", m.accumulatedDeltaRangeState)
            if (m.accumulatedDeltaRangeState and GnssMeasurement.ADR_STATE_VALID != 0) {
                number("adr_m", m.accumulatedDeltaRangeMeters)
                number("adr_uncertainty_m", m.accumulatedDeltaRangeUncertaintyMeters)
            }
        })
    })
}

internal fun GnssNavigationMessage.report() = JSONObject()
    .put("svid", svid).put("type", type).put("status", status)
    .put("message_id", messageId).put("submessage_id", submessageId)
    .put("data_base64", Base64.encodeToString(data, Base64.NO_WRAP))
