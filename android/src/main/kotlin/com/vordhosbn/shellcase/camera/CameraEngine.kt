package com.vordhosbn.shellcase.camera

import android.annotation.SuppressLint
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics as C
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest as R
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ExifInterface
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import java.io.ByteArrayOutputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** One grant, one camera. Serialize configuration changes, keeping Camera2 callbacks on a separate looper. */
internal class CameraEngine(
    private val manager: CameraManager, val lens: Lens, val defaults: PhotoSettings, val mode: CameraMode,
    private val failed: (CameraEngine, String) -> Unit
) : AutoCloseable {
    private val worker = Executors.newSingleThreadExecutor()
    private val callbacks = HandlerThread("camera-events").apply { start() }
    private val handler = Handler(callbacks.looper)
    private val executor = Executor { handler.post(it) }
    private var preview: Surface? = null
    private var stream: CameraCaptureSession? = null
    @Volatile private var device: CameraDevice? = null
    @Volatile private var closed = false
    @Volatile var rotation = 0
    @Volatile var state = if (mode == CameraMode.BACKGROUND) "Ready" else "Starting"
        private set
    @Volatile var photos = 0
        private set

    private fun checkActive() {
        if (closed) throw CameraError("Camera sharing ended.")
    }

    @SuppressLint("MissingPermission") // The activity checks CAMERA before creating this grant.
    private fun camera(): CameraDevice {
        checkActive()
        device?.let { return it }
        val opened = CompletableFuture<CameraDevice>()
        manager.openCamera(lens.device, object : CameraDevice.StateCallback() {
            override fun onOpened(camera: CameraDevice) {
                if (closed || !opened.complete(camera)) camera.close()
            }
            override fun onDisconnected(camera: CameraDevice) = lost(camera)
            override fun onError(camera: CameraDevice, error: Int) = lost(camera)
            private fun lost(camera: CameraDevice) {
                camera.close()
                opened.completeExceptionally(CameraError("Camera unavailable."))
                if (device === camera && !closed) failed(this@CameraEngine, "Camera disconnected or in use.")
            }
        }, handler)
        try {
            return opened.get(6, TimeUnit.SECONDS).also { device = it }
        } finally {
            opened.cancel(false)
        }
    }

    private fun configure(camera: CameraDevice, vararg targets: Surface): CameraCaptureSession {
        checkActive()
        stream?.close()
        stream = null
        val ready = CompletableFuture<CameraCaptureSession>()
        val outputs = targets.map { surface ->
            OutputConfiguration(surface).apply { lens.physical?.let { setPhysicalCameraId(it) } }
        }
        camera.createCaptureSession(SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outputs, executor,
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    if (closed || !ready.complete(session)) session.close()
                }
                override fun onConfigureFailed(session: CameraCaptureSession) {
                    session.close()
                    ready.completeExceptionally(CameraError("Unsupported camera output combination."))
                }
            }))
        try {
            return ready.get(6, TimeUnit.SECONDS).also { stream = it }
        } finally {
            ready.cancel(false)
        }
    }

    private fun request(camera: CameraDevice, target: Surface, still: Boolean, cmd: CameraCommand? = null): R {
        val template = if (still) CameraDevice.TEMPLATE_STILL_CAPTURE else CameraDevice.TEMPLATE_PREVIEW
        return camera.createCaptureRequest(template).apply {
            addTarget(target)
            set(R.FLASH_MODE, R.FLASH_MODE_OFF)
            if (cmd?.iso != null) {
                set(R.CONTROL_AE_MODE, R.CONTROL_AE_MODE_OFF)
                set(R.SENSOR_SENSITIVITY, cmd.iso)
                set(R.SENSOR_EXPOSURE_TIME, cmd.exposureNs)
            } else set(R.CONTROL_AE_MODE, R.CONTROL_AE_MODE_ON)
            if (cmd?.focus != null) {
                set(R.CONTROL_AF_MODE, R.CONTROL_AF_MODE_OFF)
                set(R.LENS_FOCUS_DISTANCE, cmd.focus)
            } else if (lens.characteristics[C.CONTROL_AF_AVAILABLE_MODES]?.contains(R.CONTROL_AF_MODE_CONTINUOUS_PICTURE) == true)
                set(R.CONTROL_AF_MODE, R.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            if (Build.VERSION.SDK_INT >= 30 && cmd?.zoom != null && lens.physical == null)
                set(R.CONTROL_ZOOM_RATIO, cmd.zoom)
            if (cmd != null) set(R.CONTROL_AWB_MODE, whiteBalance.getValue(cmd.wb))
            if (still) {
                set(R.JPEG_ORIENTATION, degrees())
                set(R.JPEG_QUALITY, 95.toByte())
            }
        }.build()
    }

    private fun degrees() = (lens.orientation + (if (lens.front) rotation else -rotation) + 360) % 360

    fun attach(surface: Surface?) {
        if (closed) return
        worker.execute {
            preview = surface
            restorePreview()
        }
    }

    private fun restorePreview() {
        if (closed) return
        val target = preview
        if (target == null || !target.isValid) {
            releaseCamera()
            state = "Ready"
            return
        }
        try {
            val camera = camera()
            configure(camera, target).setRepeatingRequest(request(camera, target, false), null, handler)
            state = "Previewing"
        } catch (_: Exception) {
            if (!closed && target.isValid) failed(this, "Preview failed. Check camera access or choose another lens.")
        }
    }

    fun capture(command: CameraCommand): ByteArrayOutputStream {
        checkActive()
        if (mode == CameraMode.PREVIEW) throw CameraError("Preview only. Start sharing on the phone.")
        val settings = lens.limits.resolve(command, defaults)
        val result = CompletableFuture<ByteArrayOutputStream>()
        worker.execute {
            state = "Capturing"
            try {
                checkActive()
                val photo = photograph(command, settings)
                checkActive()
                photos++
                result.complete(photo)
            } catch (e: Exception) {
                result.completeExceptionally(e)
            } finally {
                restorePreview()
            }
        }
        return try {
            result.get(35, TimeUnit.SECONDS)
        } catch (_: Exception) {
            throw CameraError("Capture failed. Check camera access, lens, format and size.")
        }
    }

    private fun photograph(command: CameraCommand, settings: PhotoSettings): ByteArrayOutputStream {
        val raw = settings.format == PhotoFormat.DNG
        val size = Size.parseSize(settings.size)
        // Leave headroom for preview and the Ubuntu host while encoding an in-memory still.
        if (raw && size.width.toLong() * size.height * 2 > Runtime.getRuntime().maxMemory() / 3)
            throw CameraError("RAW image too large for this phone. Choose a smaller size.")
        val camera = camera()
        val format = if (raw) ImageFormat.RAW_SENSOR else ImageFormat.JPEG
        // Without a visible preview, meter only during this capture. Discard these YUV frames immediately.
        val visible = preview?.takeIf { it.isValid }
        val meter = if (visible == null) ImageReader.newInstance(640, 480, ImageFormat.YUV_420_888, 2).apply {
            setOnImageAvailableListener({ runCatching { it.acquireLatestImage()?.close() } }, handler)
        } else null
        try {
            val target = visible ?: requireNotNull(meter).surface
            ImageReader.newInstance(size.width, size.height, format, 2).use { reader ->
                val image = CompletableFuture<Image>()
                reader.setOnImageAvailableListener({
                    val next = runCatching { it.acquireNextImage() }.getOrNull()
                    if (next != null && !image.complete(next)) next.close()
                }, handler)
                try {
                    val session = configure(camera, target, reader.surface)
                    val settled = CountDownLatch(1)
                    session.setRepeatingRequest(request(camera, target, false, command),
                        object : CameraCaptureSession.CaptureCallback() {
                            override fun onCaptureCompleted(s: CameraCaptureSession, r: R, result: TotalCaptureResult) {
                                val ae = result[CaptureResult.CONTROL_AE_STATE]
                                val af = result[CaptureResult.CONTROL_AF_STATE]
                                if (ae != CaptureResult.CONTROL_AE_STATE_SEARCHING &&
                                    af != CaptureResult.CONTROL_AF_STATE_PASSIVE_SCAN) settled.countDown()
                            }
                        }, handler)
                    settled.await(1800, TimeUnit.MILLISECONDS)
                    checkActive()
                    val metadata = CompletableFuture<TotalCaptureResult>()
                    session.capture(request(camera, reader.surface, true, command),
                        object : CameraCaptureSession.CaptureCallback() {
                            override fun onCaptureCompleted(s: CameraCaptureSession, r: R, result: TotalCaptureResult) {
                                metadata.complete(result)
                            }
                            override fun onCaptureFailed(s: CameraCaptureSession, r: R, failure: CaptureFailure) {
                                metadata.completeExceptionally(CameraError("Capture failed."))
                            }
                        }, handler)
                    val result = metadata.get(8, TimeUnit.SECONDS)
                    return image.get(8, TimeUnit.SECONDS).use { frame ->
                        checkActive()
                        encode(frame, result, raw)
                    }
                } finally {
                    image.cancel(false)
                    stream?.close()
                    stream = null
                }
            }
        } finally {
            meter?.close()
        }
    }

    @Suppress("DEPRECATION")
    private fun encode(image: Image, result: TotalCaptureResult, raw: Boolean): ByteArrayOutputStream {
        if (!raw) {
            val bytes = image.planes[0].buffer
            val out = ByteArrayOutputStream(bytes.remaining())
            val chunk = ByteArray(32768)
            while (bytes.hasRemaining()) {
                val n = minOf(chunk.size, bytes.remaining())
                bytes.get(chunk, 0, n)
                out.write(chunk, 0, n)
            }
            return out
        }
        val metadata = lens.physical?.let {
            result.physicalCameraResults[it] ?: throw CameraError("No matching physical camera metadata.")
        } ?: result
        val orientation = when (degrees()) {
            90 -> ExifInterface.ORIENTATION_ROTATE_90
            180 -> ExifInterface.ORIENTATION_ROTATE_180
            270 -> ExifInterface.ORIENTATION_ROTATE_270
            else -> ExifInterface.ORIENTATION_NORMAL
        }
        val out = ByteArrayOutputStream(image.width * image.height * 2 + 65536)
        DngCreator(lens.characteristics, metadata).use { it.setOrientation(orientation).writeImage(out, image) }
        return out
    }

    private fun releaseCamera() {
        stream?.close()
        stream = null
        device?.close()
        device = null
    }

    override fun close() {
        closed = true
        device?.close()
        worker.execute {
            releaseCamera()
            preview = null
            callbacks.quitSafely()
        }
        worker.shutdown()
    }
}
