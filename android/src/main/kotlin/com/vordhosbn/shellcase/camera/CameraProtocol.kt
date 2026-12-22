package com.vordhosbn.shellcase.camera

internal class CameraError(message: String) : IllegalStateException(message)

internal enum class PhotoFormat { JPEG, DNG }
internal enum class CameraMode { PREVIEW, VISIBLE, BACKGROUND }

internal data class CameraCommand(
    val op: String, val lens: String = "", val format: PhotoFormat? = null, val size: String? = null,
    val zoom: Float? = null, val iso: Int? = null, val exposureNs: Long? = null,
    val focus: Float? = null, val wb: String = "auto"
) {
    companion object {
        private val name = Regex("[a-z0-9][a-z0-9-]{0,31}")
        private val decimal = Regex("[0-9]+(\\.[0-9]+)?")
        private val resolution = Regex("[1-9][0-9]{0,4}x[1-9][0-9]{0,4}")

        fun parse(fields: List<String>): CameraCommand {
            val op = fields.first()
            if (fields.size == 1 && (op == "status" || op == "list")) return CameraCommand(op)
            require(fields.size >= 2 && fields[1].matches(name))
            if (op == "info" && fields.size == 2) return CameraCommand(op, fields[1])
            require(op == "capture" && fields.size == 9)
            fun arg(i: Int) = fields[i].takeUnless { it == "-" }
            fun number(i: Int) = arg(i)?.also { require(it.length <= 20 && it.matches(decimal)) }
            val format = when (arg(2)) {
                null -> null
                "jpeg" -> PhotoFormat.JPEG
                "dng" -> PhotoFormat.DNG
                else -> throw IllegalArgumentException()
            }
            val size = arg(3)?.also { require(it.matches(resolution)) }
            val zoom = number(4)?.toFloat()?.also { require(it > 0 && it.isFinite()) }
            val iso = number(5)?.toInt()?.also { require(it > 0) }
            val exposure = number(6)?.let {
                val ns = it.toBigDecimal().movePointRight(6)
                require(ns.signum() > 0 && ns.scale() <= 0 && ns <= Long.MAX_VALUE.toBigDecimal())
                ns.toLong()
            }
            require((iso == null) == (exposure == null))
            val focus = number(7)?.toFloat()?.also { require(it.isFinite()) }
            val wb = arg(8) ?: "auto"
            require(wb in setOf("auto", "daylight", "cloudy", "shade", "incandescent", "fluorescent"))
            return CameraCommand(op, fields[1], format, size, zoom, iso, exposure, focus, wb)
        }
    }
}

internal data class PhotoSettings(val lens: String, val format: PhotoFormat, val size: String)

internal data class CameraLimits(
    val sizes: Map<PhotoFormat, List<String>>, val zoom: ClosedFloatingPointRange<Float>,
    val iso: IntRange?, val exposure: LongRange?, val focus: Float?, val balances: Set<String>
) {
    fun resolve(command: CameraCommand, defaults: PhotoSettings): PhotoSettings {
        if (command.lens != defaults.lens) throw CameraError("Select this camera on the phone first.")
        val format = command.format ?: defaults.format
        val available = sizes[format]?.takeIf { it.isNotEmpty() } ?: throw CameraError("Format unavailable.")
        val size = command.size ?: if (format == defaults.format) defaults.size else available.first()
        if (size !in available) throw CameraError("Unsupported size for this format. Check camera info.")
        if (command.zoom != null && command.zoom !in zoom) throw CameraError("Zoom outside camera range.")
        if (command.iso != null && iso?.contains(command.iso) != true) throw CameraError("ISO unavailable or outside camera range.")
        if (command.exposureNs != null && exposure?.contains(command.exposureNs) != true)
            throw CameraError("Exposure unavailable or outside camera range.")
        if (command.focus != null && (focus == null || command.focus !in 0f..focus))
            throw CameraError("Focus unavailable or outside camera range.")
        if (command.wb !in balances) throw CameraError("White balance mode unavailable.")
        return PhotoSettings(command.lens, format, size)
    }
}
