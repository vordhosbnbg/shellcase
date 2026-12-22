package com.vordhosbn.shellcase.microphone

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal class MicError(message: String) : IllegalStateException(message)

internal enum class MicMode { PREVIEW, VISIBLE, BACKGROUND }
internal enum class MicAccess(val title: String) { LEVELS("Levels only"), AUDIO("Audio and levels") }
internal enum class MicProfile(val title: String) {
    GENERAL("General"), SPEECH("Speech recognition"), UNPROCESSED("Unprocessed")
}

internal data class MicOptions(
    val input: Int,
    val rate: Int = 48000,
    val channels: Int = 1,
    val profile: MicProfile = MicProfile.GENERAL,
    val access: MicAccess = MicAccess.LEVELS,
    val minutes: Int = 15
) {
    companion object {
        val rates = listOf(48000, 44100, 32000, 24000, 16000, 8000)
        val timeouts = listOf(1, 5, 15, 30, 60, 0)
    }
    init {
        require(rate in rates && channels in 1..2 && minutes in timeouts)
    }
    val blockBytes get() = rate / 10 * channels * 2
    val format get() = "$rate Hz · " + if (channels == 1) "Mono" else "Stereo"
    val timeout get() = if (minutes == 0) "Until stopped" else "$minutes min"

    fun wavHeader(seconds: Int): ByteArray {
        require(seconds in 1..3600)
        val bytes = rate * channels * 2 * seconds
        return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + bytes)
            put("WAVEfmt ".toByteArray())
            putInt(16)
            putShort(1)
            putShort(channels.toShort())
            putInt(rate)
            putInt(rate * channels * 2)
            putShort((channels * 2).toShort())
            putShort(16)
            put("data".toByteArray())
            putInt(bytes)
        }.array()
    }
}

internal class MicCommand private constructor(
    val op: String, val seconds: Int = 0, val rate: Int = 0, val channels: Int = 0,
    val interval: Int = 100, val json: Boolean = false
) {
    companion object {
        fun parse(fields: List<String>): MicCommand {
            val op = fields.first()
            if (op in listOf("status", "list", "info")) {
                require(fields.size == 1)
                return MicCommand(op)
            }
            require(fields.size == 4)
            val seconds = fields[1].toInt()
            require(seconds in 0..3600)
            if (op == "levels") {
                val interval = fields[2].toInt()
                require(interval in 100..5000 && interval % 100 == 0)
                require(fields[3] == "json" || fields[3] == "text")
                return MicCommand(op, seconds, interval = interval, json = fields[3] == "json")
            }
            require(op == "stream" || op == "record" && seconds > 0)
            val rate = fields[2].toInt()
            val channels = fields[3].toInt()
            require((rate == 0 || rate in MicOptions.rates) && channels in 0..2)
            return MicCommand(op, seconds, rate, channels)
        }
    }

    fun authorize(mode: MicMode, options: MicOptions) {
        if (mode == MicMode.PREVIEW) throw MicError("Preview is local. Start sharing on the phone.")
        if (op == "levels") return
        if (op != "record" && op != "stream") throw MicError("Unknown microphone operation.")
        if (options.access != MicAccess.AUDIO) throw MicError("Only levels are shared. Enable audio on the phone.")
        if ((rate != 0 && rate != options.rate) || (channels != 0 && channels != options.channels))
            throw MicError("Format mismatch. Phone is sharing ${options.format}.")
    }
}

// One common 100 ms window for every client. Never supply individual samples to a levels request.
internal data class Levels(val peak: Int, val squares: Long, val samples: Int) {
    companion object {
        fun measure(pcm: ByteArray): Levels {
            require(pcm.isNotEmpty() && pcm.size % 2 == 0)
            var peak = 0
            var squares = 0L
            for (i in pcm.indices step 2) {
                val sample = (pcm[i].toInt() and 255) or (pcm[i + 1].toInt() shl 8)
                peak = maxOf(peak, abs(sample))
                squares += sample * sample
            }
            return Levels(peak, squares, pcm.size / 2)
        }

        private fun db(value: Double) = if (value <= 0) -96.0
            else (200 * log10(value / 32768.0)).roundToInt().coerceAtLeast(-960) / 10.0
    }

    operator fun plus(other: Levels) = Levels(maxOf(peak, other.peak), squares + other.squares, samples + other.samples)
    val peakDb get() = db(peak.toDouble())
    val rmsDb get() = db(sqrt(squares.toDouble() / samples))
    fun line(ms: Int, json: Boolean) = if (json)
        """{"elapsed_ms":$ms,"peak_dbfs":$peakDb,"rms_dbfs":$rmsDb}""" + "\n"
    else String.format(Locale.ROOT, "%d ms  Peak %.1f dBFS  RMS %.1f dBFS\n", ms, peakDb, rmsDb)
}
