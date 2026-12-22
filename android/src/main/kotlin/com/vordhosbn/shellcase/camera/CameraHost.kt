package com.vordhosbn.shellcase.camera

import com.vordhosbn.shellcase.access.Usage
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.net.LocalSocket
import android.os.Handler
import android.os.Looper
import com.vordhosbn.shellcase.runtime.bridgeRequest
import com.vordhosbn.shellcase.runtime.listenLocal
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean

internal class CameraHost(private val context: Context) {
    private val manager = context.getSystemService(CameraManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    val usage = Usage()
    private var sequence = 0
    private var pending: Pair<Int, PhotoSettings>? = null
    private var owner: Any? = null
    private val sending = AtomicBoolean()
    var error: String? = null
        private set
    @Volatile var session: CameraEngine? = null
        private set
    val starting get() = pending != null
    val granted get() = context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    val socket by lazy {
        try { listenLocal("camera", ::serve) } catch (_: IOException) { null }
    }

    val summary get() = when (session?.mode) {
        CameraMode.PREVIEW -> "Preview only"
        CameraMode.VISIBLE -> "Sharing while open"
        CameraMode.BACKGROUND -> "On demand"
        null -> if (starting) "Starting…" else "Sharing off"
    }

    fun lenses() = runCatching { cameraCatalog(manager) }.getOrDefault(emptyList())
    private fun lens(key: String) = lenses().find { it.key == key }
        ?: throw CameraError("Unknown camera. Use shellcase-camera list.")

    fun startBackground(settings: PhotoSettings) {
        if (session != null || starting || !granted) return
        val id = ++sequence
        pending = id to settings
        error = null
        try {
            context.startForegroundService(Intent(context, CameraService::class.java).putExtra("request", id))
        } catch (_: RuntimeException) {
            stop("Could not start background camera sharing.")
        }
    }

    fun pendingOptions(id: Int) = pending?.takeIf { it.first == id }?.second

    fun start(owner: Any, settings: PhotoSettings, mode: CameraMode) {
        if (session != null) return
        pending = null
        if (!granted) return stop("Allow camera access to continue.")
        val selected = lenses().find { it.key == settings.lens } ?: return stop("Camera unavailable.")
        error = null
        this.owner = owner
        session = CameraEngine(manager, selected, settings, mode) { source, message ->
            main.post { if (session === source) stop(message) }
        }
    }

    fun release(owner: Any) {
        if (this.owner === owner) stop()
    }

    fun stop(reason: String? = null) {
        pending = null
        error = reason
        val service = owner as? CameraService
        owner = null
        val old = session
        session = null
        usage.reset()
        old?.close()
        service?.finishSharing()
    }

    private fun status() = JSONObject().apply {
        val active = session
        put("permission", granted)
        put("access", granted && active != null && active.mode != CameraMode.PREVIEW)
        put("mode", active?.mode?.name?.lowercase() ?: "off")
        if (active != null) {
            put("camera", active.lens.key)
            put("format", active.defaults.format.name.lowercase())
            put("size", active.defaults.size)
            put("state", active.state.lowercase())
            put("photos", active.photos)
        }
    }

    private fun serve(client: LocalSocket) {
        client.soTimeout = 5000
        val out = DataOutputStream(client.outputStream)
        var started = false
        try {
            val command = CameraCommand.parse(client.inputStream.bridgeRequest(255))
            val metadata = when (command.op) {
                "status" -> status()
                "list" -> JSONArray(lenses().map { it.info() })
                "info" -> lens(command.lens).info()
                else -> null
            }
            if (metadata != null) {
                out.write("OK\n$metadata\n".toByteArray())
                return
            }
            val source = session ?: throw CameraError("Start sharing in Shellcase > Access > Camera.")
            if (!granted) throw CameraError("Camera permission required.")
            source.lens.limits.resolve(command, source.defaults)
            if (!sending.compareAndSet(false, true)) throw CameraError("Another capture is in progress.")
            val lease = usage.acquire { session === source }
            try {
                if (lease == null) throw CameraError("Camera approval ended or in use.")
                val photo = source.capture(command)
                if (session !== source || !usage.valid || !granted) throw CameraError("Camera sharing ended.")
                started = true
                out.writeBytes("OK\n")
                out.writeInt(photo.size())
                photo.writeTo(object : OutputStream() {
                    override fun write(b: Int) = out.write(b)
                    override fun write(data: ByteArray, off: Int, len: Int) {
                        var offset = off
                        while (offset < off + len) {
                            if (session !== source || !usage.valid) throw IOException("Camera sharing ended.")
                            val count = minOf(32768, off + len - offset)
                            out.write(data, offset, count)
                            offset += count
                        }
                    }
                })
            } finally {
                lease?.close()
                sending.set(false)
            }
        } catch (e: RuntimeException) {
            val reason = when (e) {
                is CameraError -> e.message
                is IllegalArgumentException -> "Invalid camera command. Check shellcase-camera --help."
                else -> "Camera unavailable. Check Shellcase > Access > Camera."
            }
            if (!started) out.writeBytes("ERR $reason\n")
        }
    }
}
