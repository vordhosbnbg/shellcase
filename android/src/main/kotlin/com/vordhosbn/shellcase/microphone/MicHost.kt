package com.vordhosbn.shellcase.microphone

import com.vordhosbn.shellcase.access.Usage
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.LocalSocket
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.vordhosbn.shellcase.runtime.bridgeRequest
import com.vordhosbn.shellcase.runtime.listenLocal
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataOutputStream
import java.io.IOException

internal class MicHost(private val context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    val usage = Usage()
    private var sequence = 0
    private var pending: Pair<Int, MicOptions>? = null
    private var owner: Any? = null
    var error: String? = null
        private set
    @Volatile var session: MicEngine? = null
        private set
    val starting get() = pending != null
    val granted get() = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    val socket by lazy {
        try { listenLocal("mic", ::serve) } catch (_: IOException) { null }
    }

    val profiles get() = MicProfile.entries.filter {
        it != MicProfile.UNPROCESSED ||
            audio.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED).toBoolean()
    }
    fun inputs() = runCatching { audio.micInputs() }.getOrDefault(emptyList())

    val summary: String get() {
        val active = session ?: return if (starting) "Starting…" else "Sharing off"
        return when (active.mode) {
            MicMode.PREVIEW -> "Preview only"
            MicMode.VISIBLE -> "${active.options.access.title} · While open"
            MicMode.BACKGROUND -> "${active.options.access.title} · On demand"
        }
    }

    fun startBackground(options: MicOptions) {
        if (session != null || starting || !granted) return
        val id = ++sequence
        pending = id to options
        error = null
        try {
            context.startForegroundService(Intent(context, MicService::class.java).putExtra("request", id))
        } catch (_: RuntimeException) {
            stop("Could not start background microphone sharing.")
        }
    }

    fun pendingOptions(id: Int) = pending?.takeIf { it.first == id }?.second

    fun start(owner: Any, options: MicOptions, mode: MicMode) {
        if (session != null) return
        pending = null
        if (!granted) return stop("Allow microphone access first.")
        val device = inputs().find { it.id == options.input } ?: return stop("Selected input disconnected.")
        if (options.profile !in profiles) return stop("Recording profile unavailable.")
        val feed = MicFeed(options, mode, SystemClock.elapsedRealtime())
        error = null
        this.owner = owner
        val engine = MicEngine(feed, device, audio) { reason ->
            main.post {
                if (session?.feed === feed) stop(reason ?: "Microphone timer ended.")
            }
        }
        session = engine
        engine.start()
    }

    fun release(owner: Any) {
        if (this.owner === owner) stop()
    }

    fun stop(reason: String? = null) {
        pending = null
        error = reason
        val service = owner as? MicService
        owner = null
        val old = session
        session = null
        usage.reset()
        old?.feed?.close()
        service?.finishSharing()
    }

    private fun available(engine: MicEngine) = session === engine && usage.valid &&
        engine.feed.active(SystemClock.elapsedRealtime()) && granted

    private fun status() = JSONObject().apply {
        val engine = session
        val shared = engine != null && engine.mode != MicMode.PREVIEW && available(engine)
        put("permission", granted)
        put("mode", engine?.mode?.name?.lowercase() ?: "off")
        put("access", if (shared) engine?.options?.access?.name?.lowercase() else "off")
        if (engine != null) {
            put("input", engine.options.input)
            put("rate", engine.options.rate)
            put("channels", engine.options.channels)
            put("profile", engine.options.profile.name.lowercase())
            put("readers", engine.feed.readerCount)
            put("recording", engine.recording)
            if (engine.options.minutes > 0) put("remaining_ms",
                maxOf(0L, engine.feed.deadline - SystemClock.elapsedRealtime()))
        }
    }

    private fun serve(client: LocalSocket) {
        client.soTimeout = 5000
        val out = DataOutputStream(client.outputStream)
        try {
            val command = MicCommand.parse(client.inputStream.bridgeRequest())
            val metadata = when (command.op) {
                "status" -> status()
                "list" -> JSONArray(inputs().map { input ->
                    JSONObject().put("id", input.id).put("name", input.title)
                        .put("rates", JSONArray(input.sampleRates.toList()))
                        .put("channels", JSONArray(input.channelCounts.toList()))
                })
                "info" -> status().put("profiles", JSONArray(profiles.map { it.name.lowercase() }))
                    .put("rates", JSONArray(MicOptions.rates)).put("encoding", "s16le")
                else -> null
            }
            if (metadata != null) {
                out.write("OK\n$metadata\n".toByteArray())
                return
            }
            val engine = session ?: throw MicError("Start sharing in Shellcase > Access > Microphone.")
            if (!available(engine)) throw MicError("Microphone not ready. Check Shellcase > Access > Microphone.")
            command.authorize(engine.mode, engine.options)
            val use = usage.acquire { session === engine } ?: throw MicError("Microphone approval ended or in use.")
            use.use { engine.feed.send(command, out) { available(engine) } }
        } catch (e: MicError) {
            out.write("ERR ${e.message}\n".toByteArray())
        } catch (_: IllegalArgumentException) {
            out.writeBytes("ERR Invalid microphone command. Check shellcase-mic --help.\n")
        }
    }
}
