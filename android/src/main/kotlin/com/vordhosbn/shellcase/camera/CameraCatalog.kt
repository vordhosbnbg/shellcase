package com.vordhosbn.shellcase.camera

import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics as C
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest as R
import android.os.Build
import android.util.Size
import org.json.JSONArray
import org.json.JSONObject

internal val whiteBalance = mapOf("auto" to R.CONTROL_AWB_MODE_AUTO, "daylight" to R.CONTROL_AWB_MODE_DAYLIGHT,
    "cloudy" to R.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT, "shade" to R.CONTROL_AWB_MODE_SHADE,
    "incandescent" to R.CONTROL_AWB_MODE_INCANDESCENT, "fluorescent" to R.CONTROL_AWB_MODE_FLUORESCENT)

internal class Lens(
    val key: String, val device: String, val physical: String?, val characteristics: C
) {
    private val caps = characteristics[C.REQUEST_AVAILABLE_CAPABILITIES] ?: intArrayOf()
    private val map = requireNotNull(characteristics[C.SCALER_STREAM_CONFIGURATION_MAP])
    val front = characteristics[C.LENS_FACING] == C.LENS_FACING_FRONT
    val orientation = characteristics[C.SENSOR_ORIENTATION] ?: 0
    val focal = characteristics[C.LENS_INFO_AVAILABLE_FOCAL_LENGTHS]?.firstOrNull()
    val title = buildString {
        append(if (front) "Front" else if (characteristics[C.LENS_FACING] == C.LENS_FACING_EXTERNAL) "External" else "Rear")
        if (physical != null) append(" · lens $physical")
        else if (key.contains('-')) append(" · $device")
        focal?.let { append(" · $it mm") }
    }

    private fun sizes(format: Int): List<String> = map.getOutputSizes(format).orEmpty()
        .sortedByDescending { it.width.toLong() * it.height }.map(Size::toString)

    private val manual = C.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in caps
    private val zoom = if (Build.VERSION.SDK_INT >= 30 && physical == null)
        characteristics[C.CONTROL_ZOOM_RATIO_RANGE] else null
    val limits = CameraLimits(
        mapOf(PhotoFormat.JPEG to sizes(ImageFormat.JPEG), PhotoFormat.DNG to
            if (C.REQUEST_AVAILABLE_CAPABILITIES_RAW in caps) sizes(ImageFormat.RAW_SENSOR) else emptyList()),
        zoom?.let { it.lower..it.upper } ?: 1f..1f,
        characteristics[C.SENSOR_INFO_SENSITIVITY_RANGE]?.takeIf { manual }?.let { it.lower..it.upper },
        characteristics[C.SENSOR_INFO_EXPOSURE_TIME_RANGE]?.takeIf { manual }?.let { it.lower..it.upper },
        characteristics[C.LENS_INFO_MINIMUM_FOCUS_DISTANCE]?.takeIf {
            it > 0 && characteristics[C.CONTROL_AF_AVAILABLE_MODES]?.contains(R.CONTROL_AF_MODE_OFF) == true
        },
        whiteBalance.filterValues { it == R.CONTROL_AWB_MODE_AUTO ||
            characteristics[C.CONTROL_AWB_AVAILABLE_MODES]?.contains(it) == true }.keys
    )
    val previewSize: Size = map.getOutputSizes(SurfaceTexture::class.java).orEmpty()
        .filter { it.width <= 1920 && it.height <= 1080 }
        .minByOrNull { kotlin.math.abs(it.width - 1280) + kotlin.math.abs(it.height - 720) }
        ?: Size(640, 480)

    fun info() = JSONObject().apply {
        put("id", key)
        put("name", title)
        put("device_id", device)
        put("physical_id", physical)
        put("focal_length_mm", focal)
        put("orientation_deg", orientation)
        put("flash", characteristics[C.FLASH_INFO_AVAILABLE] == true)
        put("jpeg", JSONArray(limits.sizes[PhotoFormat.JPEG]))
        put("dng", JSONArray(limits.sizes[PhotoFormat.DNG]))
        put("zoom", JSONArray(listOf(limits.zoom.start, limits.zoom.endInclusive)))
        limits.iso?.let { put("iso", JSONArray(listOf(it.first, it.last))) }
        limits.exposure?.let { put("exposure_ms", JSONArray(listOf(it.first / 1e6, it.last / 1e6))) }
        put("max_focus_diopters", limits.focus)
        put("wb", JSONArray(limits.balances))
    }
}

internal fun cameraCatalog(manager: CameraManager): List<Lens> {
    val result = mutableListOf<Lens>()
    val ids = manager.cameraIdList
    fun add(device: String, physical: String?) {
        val c = manager.getCameraCharacteristics(physical ?: device)
        val facing = when (c[C.LENS_FACING]) {
            C.LENS_FACING_FRONT -> "front"
            C.LENS_FACING_BACK -> "rear"
            else -> "external"
        }
        val key = when {
            physical != null -> "physical-$physical"
            result.any { it.key == facing } -> "$facing-$device"
            else -> facing
        }
        val lens = Lens(key, device, physical, c)
        if (lens.limits.sizes.getValue(PhotoFormat.JPEG).isNotEmpty()) result.add(lens)
    }
    for (device in ids) runCatching { add(device, null) }
    for (lens in result.toList()) {
        for (physical in lens.characteristics.physicalCameraIds.sorted()) {
            if (physical !in ids && result.none { it.physical == physical }) runCatching { add(lens.device, physical) }
        }
    }
    return result
}
