package com.vordhosbn.shellcase.camera

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ScrollView
import com.vordhosbn.shellcase.R
import com.vordhosbn.shellcase.cameraHost
import com.vordhosbn.shellcase.ui.Widgets
import kotlin.math.min

class CameraActivity : Activity() {
    private lateinit var panel: CameraPanel
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            panel.refresh()
            handler.postDelayed(this, 350)
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        panel = CameraPanel(this)
        setContentView(panel.root)
    }

    override fun onResume() {
        super.onResume()
        panel.resume()
        handler.postDelayed(tick, 350)
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        panel.pause()
        cameraHost.release(this)
        super.onPause()
    }
}

private class CameraPanel(activity: CameraActivity) : Widgets(activity), TextureView.SurfaceTextureListener {
    private val host = activity.cameraHost
    private val controls = column()
    private val scroller = ScrollView(activity)
    private val texture = TextureView(activity)
    private val veil = FrameLayout(activity)
    private val summary = label("Camera off", 14, muted)
    private var lenses = emptyList<Lens>()
    private var selected: PhotoSettings? = null
    private var attached: CameraEngine? = null
    private var surface: Surface? = null
    private var active = false
    private var confirming = false
    private var last: State? = null
    private data class State(val session: CameraEngine?, val starting: Boolean, val error: String?)

    val root = column().apply {
        setBackgroundColor(Color.BLACK)
        setOnApplyWindowInsetsListener { view, insets ->
            @Suppress("DEPRECATION")
            view.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            insets
        }
        add(row()).apply {
            setPadding(dp(16), dp(8), dp(12), dp(8))
            add(icon(R.drawable.ic_camera, 25, accent))
            add(label("Camera", 22, ink, true), weight = 1f, start = 10)
            add(iconButton(R.drawable.ic_close, "Close camera screen") { activity.finish() })
        }
        add(FrameLayout(activity)).apply {
            layoutParams.height = 0
            (layoutParams as android.widget.LinearLayout.LayoutParams).weight = 0.46f
            addView(texture)
            texture.surfaceTextureListener = this@CameraPanel
            addView(veil)
            veil.setBackgroundColor(panel)
            veil.addView(icon(R.drawable.ic_camera, 48, muted),
                FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER))
        }
        add(summary).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        divider()
        add(scroller, weight = 0.54f).layoutParams.height = 0
        scroller.addView(controls)
        controls.setPadding(dp(18), 0, dp(18), dp(24))
    }

    fun resume() {
        active = true
        lenses = host.lenses()
        if (selected == null || lenses.none { it.key == selected?.lens }) {
            selected = (lenses.find { it.key == "rear" } ?: lenses.firstOrNull())?.let(::defaults)
        }
        last = null
        refresh()
    }

    fun pause() {
        active = false
        confirming = false
        detach()
    }

    private fun detach() {
        veil.visibility = View.VISIBLE
        attached?.attach(null)
        attached = null
        surface?.release()
        surface = null
    }

    private fun attach(engine: CameraEngine) {
        val buffer = texture.surfaceTexture ?: return
        val size = engine.lens.previewSize
        buffer.setDefaultBufferSize(size.width, size.height)
        val angle = (texture.display?.rotation ?: Surface.ROTATION_0) * 90
        engine.rotation = angle
        val w = texture.width.toFloat()
        val h = texture.height.toFloat()
        if (w == 0f || h == 0f) return
        val swap = (engine.lens.orientation - angle) % 180 != 0
        val srcWidth = (if (swap) size.height else size.width).toFloat()
        val srcHeight = (if (swap) size.width else size.height).toFloat()
        val scale = min(w / srcWidth, h / srcHeight)
        texture.setTransform(Matrix().apply {
            setRotate(-angle.toFloat(), w / 2, h / 2)
            postScale(srcWidth * scale / (if (angle % 180 == 0) w else h),
                srcHeight * scale / (if (angle % 180 == 0) h else w), w / 2, h / 2)
        })
        attached = engine
        surface = Surface(buffer)
        engine.attach(surface)
    }

    override fun onSurfaceTextureAvailable(buffer: SurfaceTexture, width: Int, height: Int) = refresh()
    override fun onSurfaceTextureSizeChanged(buffer: SurfaceTexture, width: Int, height: Int) {
        detach()
        refresh()
    }
    override fun onSurfaceTextureDestroyed(buffer: SurfaceTexture): Boolean {
        detach()
        return true
    }
    override fun onSurfaceTextureUpdated(buffer: SurfaceTexture) {
        if (attached != null && attached === host.session) veil.visibility = View.GONE
    }

    fun refresh() {
        if (!active) return
        val engine = host.session
        if (attached !== engine && engine?.mode != CameraMode.BACKGROUND) {
            detach()
            if (engine != null) attach(engine)
        }
        val state = State(engine, host.starting, host.error)
        if (last != state) {
            last = state
            render(state)
        }
        val detail = when {
            engine == null -> host.summary
            else -> "${host.summary} · ${engine.state} · ${engine.photos} captured"
        }
        if (summary.text != detail) summary.text = detail
    }

    private fun defaults(lens: Lens, format: PhotoFormat = PhotoFormat.JPEG) =
        PhotoSettings(lens.key, format, lens.limits.sizes.getValue(format).first())

    private fun choose(title: String, names: List<String>, apply: (Int) -> Unit) {
        AlertDialog.Builder(activity).setTitle(title).setItems(names.toTypedArray()) { _, index ->
            apply(index)
            last = null
            refresh()
        }.setNegativeButton("Cancel", null).show()
    }

    private fun background() {
        if (Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) {
            activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 501)
        } else if (!CameraService.canNotify(activity)) {
            message("Enable camera sharing notifications first.")
            activity.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName))
        } else {
            confirming = true
            last = null
            refresh()
        }
    }

    private fun render(state: State) = with(controls) {
        removeAllViews()
        scroller.scrollTo(0, 0)
        val engine = state.session
        if (engine != null || state.starting) {
            button("Stop camera", R.drawable.ic_stop) {
                host.stop()
                refresh()
            }
            if (engine == null) return@with
            note("${engine.lens.title} · ${engine.defaults.format} · ${engine.defaults.size}")
            if (engine.mode == CameraMode.PREVIEW) {
                note("Only you can see this preview. Stop the camera to choose a sharing mode.")
            } else {
                note(if (engine.mode == CameraMode.BACKGROUND)
                    "The camera opens for each photo, even when locked. Stop here or from the notification."
                else "Leaving this screen stops camera sharing.")
                val extension = if (engine.defaults.format == PhotoFormat.JPEG) "jpg" else "dng"
                val command = "shellcase-camera capture ${engine.lens.key} > photo.$extension"
                item(R.drawable.ic_terminal, "Copy capture command", command, R.drawable.ic_copy) {
                    copy("Camera command", command)
                }
            }
            return@with
        }
        state.error?.let { note(it) }
        if (!host.granted) {
            note("Allow camera access to preview a lens. You choose separately when agents can take photos.")
            button("Allow camera", R.drawable.ic_camera) {
                activity.requestPermissions(arrayOf(Manifest.permission.CAMERA), 500)
            }
            item(R.drawable.ic_external, "App permissions") {
                activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${activity.packageName}")))
            }
            return@with
        }
        val choice = selected
        val lens = lenses.find { it.key == choice?.lens }
        if (lens == null || choice == null || host.socket == null) {
            note("Camera unavailable. Check Android camera access.")
            return@with
        }
        if (confirming) {
            note("Share ${lens.title} until stopped? All Ubuntu commands and connected agents can take photos even when the phone is locked. Stop here or from the notification.")
            button("Allow on demand", R.drawable.ic_camera) {
                confirming = false
                host.startBackground(choice)
                refresh()
            }
            button("Cancel", R.drawable.ic_close, primary = false) {
                confirming = false
                last = null
                refresh()
            }
            return@with
        }
        item(R.drawable.ic_camera, "Lens", lens.title, R.drawable.ic_arrow) {
            choose("Select camera", lenses.map { "${it.title}  (${it.key})" }) { selected = defaults(lenses[it]) }
        }
        val formats = PhotoFormat.entries.filter { lens.limits.sizes.getValue(it).isNotEmpty() }
        item(R.drawable.ic_layers, "Default format", choice.format.name, R.drawable.ic_arrow, formats.size > 1) {
            choose("Photo format", formats.map { it.name }) { selected = defaults(lens, formats[it]) }
        }
        val sizes = lens.limits.sizes.getValue(choice.format)
        item(R.drawable.ic_info, "Default size", choice.size, R.drawable.ic_arrow, sizes.size > 1) {
            choose("Photo size", sizes) { selected = choice.copy(size = sizes[it]) }
        }
        item(R.drawable.ic_play, "Preview only", "No agent access") {
            host.start(activity, choice, CameraMode.PREVIEW)
            refresh()
        }
        note("Sharing lets all Ubuntu commands and agents take photos with the selected camera. They can change the format, size and capture settings.")
        item(R.drawable.ic_camera, "While open", "Stop when you leave this screen") {
            host.start(activity, choice, CameraMode.VISIBLE)
            refresh()
        }
        item(R.drawable.ic_camera, "On demand", "Available even when locked", R.drawable.ic_arrow) { background() }
    }
}
