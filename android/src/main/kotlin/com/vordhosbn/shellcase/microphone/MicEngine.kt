package com.vordhosbn.shellcase.microphone

import android.annotation.SuppressLint
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import kotlin.concurrent.thread

internal fun AudioManager.micInputs() = getDevices(AudioManager.GET_DEVICES_INPUTS)
    .filter { it.micName() != null }
    .sortedBy { it.type != AudioDeviceInfo.TYPE_BUILTIN_MIC }

private fun AudioDeviceInfo.micName() = when (type) {
    AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Built-in mic"
    AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB mic"
    AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Headset mic"
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth mic"
    else -> null
}

internal val AudioDeviceInfo.title get() = "${micName()} · $id"

internal class MicEngine(
    val feed: MicFeed, val device: AudioDeviceInfo, private val audio: AudioManager,
    private val finished: (String?) -> Unit
) {
    val options = feed.options
    val mode = feed.mode
    val started = SystemClock.elapsedRealtime()
    @Volatile var recording = false
        private set
    @Volatile var meter: Meter? = null
        private set
    data class Meter(val levels: Levels, val wave: FloatArray)

    fun start() = thread(name = "Shellcase-mic", isDaemon = true) {
        var problem: String? = null
        try {
            while (true) {
                val epoch = feed.awaitDemand(SystemClock::elapsedRealtime) ?: break
                capture(epoch)
            }
        } catch (e: RuntimeException) {
            problem = (e as? MicError)?.message ?: "Microphone unavailable. Check access, input and format."
        } finally {
            feed.close()
            finished(problem)
        }
    }

    // Only the capture thread owns AudioRecord. Nonblocking reads keep stop and expiry responsive
    // even if an input stalls or is unplugged.
    @SuppressLint("MissingPermission") // MicHost checks RECORD_AUDIO before starting the session.
    private fun capture(epoch: Long) {
        val mask = if (options.channels == 1) AudioFormat.CHANNEL_IN_MONO else AudioFormat.CHANNEL_IN_STEREO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val min = AudioRecord.getMinBufferSize(options.rate, mask, encoding)
        if (min <= 0) throw MicError("Unsupported recording format.")
        val source = when (options.profile) {
            MicProfile.GENERAL -> MediaRecorder.AudioSource.MIC
            MicProfile.SPEECH -> MediaRecorder.AudioSource.VOICE_RECOGNITION
            MicProfile.UNPROCESSED -> MediaRecorder.AudioSource.UNPROCESSED
        }
        val recorder = AudioRecord.Builder().apply {
            setAudioSource(source)
            setAudioFormat(AudioFormat.Builder().setEncoding(encoding)
                .setSampleRate(options.rate).setChannelMask(mask).build())
            setBufferSizeInBytes(maxOf(min, 4 * options.blockBytes))
            if (Build.VERSION.SDK_INT >= 30) setPrivacySensitive(true)
        }.build()
        try {
            if (!recorder.setPreferredDevice(device)) throw MicError("Cannot select this microphone.")
            if (!feed.demanded(epoch, SystemClock.elapsedRealtime())) return
            recorder.startRecording()
            if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING ||
                recorder.sampleRate != options.rate || recorder.channelCount != options.channels)
                throw MicError("Unable to start recording at this format.")
            recording = true
            var last = SystemClock.elapsedRealtime()
            while (feed.demanded(epoch, SystemClock.elapsedRealtime())) {
                val pcm = ByteArray(options.blockBytes)
                var offset = 0
                while (offset < pcm.size) {
                    if (!feed.demanded(epoch, SystemClock.elapsedRealtime())) return
                    val count = recorder.read(pcm, offset, pcm.size - offset, AudioRecord.READ_NON_BLOCKING)
                    if (count < 0 || SystemClock.elapsedRealtime() - last > 3000)
                        throw MicError("Audio input interrupted.")
                    offset += count
                    if (offset < pcm.size) SystemClock.sleep(20)
                }
                last = SystemClock.elapsedRealtime()
                if (!feed.demanded(epoch, last)) return
                if (recorder.routedDevice?.id != device.id)
                    throw MicError("Android routed audio to a different input. Select another microphone.")
                if (audio.isMicrophoneMute || recorder.activeRecordingConfiguration?.isClientSilenced == true)
                    throw MicError("Android muted this microphone. Check microphone access and other apps.")
                val levels = Levels.measure(pcm)
                meter = Meter(levels, waveform(pcm))
                feed.publish(pcm, levels, epoch)
            }
        } finally {
            recorder.release()
            recording = false
            meter = null
        }
    }

    // Min/max envelope for the last 100 ms. This stays in the activity process.
    private fun waveform(pcm: ByteArray): FloatArray {
        val wave = FloatArray(240)
        for (i in pcm.indices step 2) {
            val value = ((pcm[i].toInt() and 255) or (pcm[i + 1].toInt() shl 8)) / 32768f
            val index = i * 120 / pcm.size * 2
            wave[index] = minOf(wave[index], value)
            wave[index + 1] = maxOf(wave[index + 1], value)
        }
        return wave
    }
}
