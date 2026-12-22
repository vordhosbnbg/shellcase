package com.vordhosbn.shellcase.microphone

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.format.DateUtils
import android.util.TypedValue
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ScrollView
import com.vordhosbn.shellcase.R
import com.vordhosbn.shellcase.micHost
import com.vordhosbn.shellcase.ui.Widgets
import kotlin.math.sign
import kotlin.math.sqrt

class MicActivity : Activity() {
    private lateinit var panel: MicPanel
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            panel.refresh()
            handler.postDelayed(this, 100)
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        panel = MicPanel(this)
        setContentView(panel.root)
    }

    override fun onResume() {
        super.onResume()
        panel.resume()
        handler.postDelayed(tick, 100)
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        micHost.release(this)
        super.onPause()
    }
}

private class MeterView(context: Context) : View(context) {
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val caption = Paint(Paint.ANTI_ALIAS_FLAG)
    private val size = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13f, resources.displayMetrics)
    private var reading: MicEngine.Meter? = null
    private var seconds = -1L
    private var peakText = ""
    private var rmsText = ""
    private var time = ""

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES }

    fun update(data: MicEngine.Meter?, elapsed: Long) {
        if (reading === data && seconds == elapsed) return
        if (seconds != elapsed) time = DateUtils.formatElapsedTime(elapsed)
        seconds = elapsed
        reading = data
        rmsText = resources.getString(R.string.mic_rms, data?.levels?.rmsDb ?: "—")
        peakText = resources.getString(R.string.mic_peak, data?.levels?.peakDb ?: "—")
        invalidate()
    }

    // Expose the current values together on demand. A stream of text-change events at
    // 10 Hz prevents accessibility clients from reaching the stop control reliably.
    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.contentDescription = "$rmsText, $peakText, $time"
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height * 0.76f
        val center = h * 0.41f
        val data = reading
        caption.textSize = minOf(size, w / 23f)
        val baseline = height - caption.descent()
        caption.color = 0xffaaa9ae.toInt()
        caption.textAlign = Paint.Align.LEFT
        canvas.drawText(rmsText, 0f, baseline, caption)
        caption.textAlign = Paint.Align.CENTER
        canvas.drawText(time, w / 2, baseline, caption)
        caption.color = 0xffff4249.toInt()
        caption.textAlign = Paint.Align.RIGHT
        canvas.drawText(peakText, w, baseline, caption)
        line.color = 0xff38383c.toInt()
        line.strokeWidth = resources.displayMetrics.density
        canvas.drawLine(0f, center, w, center, line)
        line.strokeWidth *= 4f
        canvas.drawLine(0f, h * 0.93f, w, h * 0.93f, line)
        if (data == null) return
        fun level(db: Double) = ((db + 72) / 72).coerceIn(0.0, 1.0).toFloat() * w
        line.color = 0xfff6f5f6.toInt()
        canvas.drawLine(0f, h * 0.93f, level(data.levels.rmsDb), h * 0.93f, line)
        line.color = 0xffff4249.toInt()
        val peak = level(data.levels.peakDb)
        canvas.drawLine(peak, h * 0.89f, peak, h * 0.97f, line)
        line.strokeWidth = w / 200f
        fun y(sample: Float) = center * (1f - sign(sample) * sqrt(kotlin.math.abs(sample)))
        val wave = data.wave
        for (i in wave.indices step 2) {
            val x = w * (i + 1) / wave.size
            canvas.drawLine(x, y(wave[i]), x, y(wave[i + 1]), line)
        }
    }
}

private class MicPanel(activity: MicActivity) : Widgets(activity) {
    private val host = activity.micHost
    private val controls = column()
    private val scroll = ScrollView(activity)
    private val meter = MeterView(activity)
    private val summary = label("", 14, ink, true)
    private var choice = MicOptions(-1)
    private var last: State? = null
    private data class State(val engine: MicEngine?, val starting: Boolean, val error: String?)

    val root = column().apply {
        setBackgroundColor(Color.BLACK)
        setOnApplyWindowInsetsListener { view, insets ->
            val gutter = dp(maxOf(0, (resources.configuration.screenWidthDp - 580) / 2))
            @Suppress("DEPRECATION")
            view.setPadding(insets.systemWindowInsetLeft + gutter, insets.systemWindowInsetTop,
                insets.systemWindowInsetRight + gutter, insets.systemWindowInsetBottom)
            insets
        }
        add(row()).apply {
            setPadding(dp(16), dp(8), dp(12), dp(8))
            add(icon(R.drawable.ic_mic, 25, accent))
            add(label("Microphone", 22, ink, true), weight = 1f, start = 10)
            add(iconButton(R.drawable.ic_close, "Close microphone screen") { activity.finish() })
        }
        add(scroll, weight = 1f).layoutParams.height = 0
        scroll.addView(column().apply {
            setPadding(dp(18), 0, dp(18), dp(24))
            add(column()).apply {
                background = shape(panel, 16, stroke)
                setPadding(dp(15), dp(14), dp(15), dp(14))
                add(summary)
                add(meter, 6).layoutParams.height = dp(116)
            }
            add(controls, 6)
        })
    }

    fun resume() {
        choice = host.session?.options ?: choice
        last = null
        refresh()
    }

    fun refresh() {
        val engine = host.session
        val state = State(engine, host.starting, host.error)
        if (state != last) {
            last = state
            render(state)
        }
        val reading = engine?.meter
        val title = when {
            engine == null || engine.mode == MicMode.PREVIEW -> host.summary
            reading != null -> "In use · " + engine.options.access.title
            engine.feed.readerCount > 0 -> "Starting…"
            else -> "Ready · " + engine.options.access.title
        }
        if (summary.text != title) summary.text = title
        val seconds = if (engine == null) 0 else (SystemClock.elapsedRealtime() - engine.started) / 1000
        meter.update(reading, seconds)
    }

    private fun choose(title: String, names: List<String>, apply: (Int) -> MicOptions) {
        AlertDialog.Builder(activity).setTitle(title).setItems(names.toTypedArray()) { _, i ->
            choice = apply(i)
            last = null
            refresh()
        }.setNegativeButton("Cancel", null).show()
    }

    private fun background() {
        if (Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) {
            activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 601)
        } else if (!MicService.canNotify(activity)) {
            message("Enable microphone sharing notifications first.")
            activity.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName))
        } else {
            val access = if (choice.access == MicAccess.AUDIO) "record and stream sound" else "read sound levels only"
            AlertDialog.Builder(activity).setTitle("Allow on-demand access?")
                .setMessage("All Ubuntu commands and connected agents can $access, even when the phone is locked. The mic runs only during a request.\n\n${choice.timeout} · Stop here or from the notification.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Allow on demand") { _, _ ->
                    host.startBackground(choice)
                    refresh()
                }.show()
        }
    }

    private fun render(state: State) = with(controls) {
        removeAllViews()
        val engine = state.engine
        if (engine != null || state.starting) {
            scroll.scrollTo(0, 0)
            button("Stop microphone", R.drawable.ic_stop) {
                host.stop()
                refresh()
            }
            if (engine == null) return@with
            val settings = engine.options
            note("${engine.device.title} · ${settings.profile.title}\n${settings.format} · ${settings.timeout}")
            if (engine.mode == MicMode.PREVIEW) {
                note("Only you can see this preview. Stop the microphone to choose a sharing mode.")
            } else {
                note(if (engine.mode == MicMode.BACKGROUND)
                    "The mic runs only during a request, even when locked. Stop here or from the notification."
                else "Leaving this screen stops sharing.")
                val command = if (settings.access == MicAccess.LEVELS) "shellcase-mic levels --json"
                    else "shellcase-mic record --duration 10 > clip.wav"
                item(R.drawable.ic_terminal, "Copy command", command, R.drawable.ic_copy) {
                    copy("Microphone command", command)
                }
            }
            return@with
        }
        state.error?.let { scroll.scrollTo(0, 0); note(it) }
        if (!host.granted) {
            note("Allow microphone access for a local preview. You choose separately what to share with agents.")
            button("Allow microphone", R.drawable.ic_mic) {
                activity.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 600)
            }
            item(R.drawable.ic_external, "App permissions") {
                activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${activity.packageName}")))
            }
            return@with
        }
        val inputs = host.inputs()
        if (inputs.isEmpty() || host.socket == null) {
            note("No microphone available. Check Android microphone access.")
            item(R.drawable.ic_refresh, "Refresh inputs") { resume() }
            return@with
        }
        if (choice.input == -1) choice = choice.copy(input = inputs.first().id)
        val selected = inputs.find { it.id == choice.input }
        item(R.drawable.ic_mic, "Input", selected?.title ?: "Disconnected", R.drawable.ic_arrow) {
            val devices = host.inputs()
            if (devices.isEmpty()) resume()
            else choose("Microphone input", devices.map { it.title }) { choice.copy(input = devices[it].id) }
        }
        if (selected == null) return@with
        val profiles = host.profiles
        item(R.drawable.ic_pulse, "Profile", choice.profile.title, R.drawable.ic_arrow) {
            choose("Recording profile", profiles.map { it.title }) { choice.copy(profile = profiles[it]) }
        }
        item(R.drawable.ic_layers, "Format", choice.format, R.drawable.ic_arrow) {
            val formats = MicOptions.rates.flatMap { hz -> (1..2).map { choice.copy(rate = hz, channels = it) } }
            choose("Sample rate and channels", formats.map { it.format }) { formats[it] }
        }
        item(R.drawable.ic_play, "Preview only", "No agent access") {
            host.start(activity, choice, MicMode.PREVIEW)
            refresh()
        }
        section("SHARING")
        item(R.drawable.ic_lock, "Agent access", choice.access.title, R.drawable.ic_arrow) {
            choose("Agent access", MicAccess.entries.map { it.title }) { choice.copy(access = MicAccess.entries[it]) }
        }
        item(R.drawable.ic_history, "Auto-stop", choice.timeout, R.drawable.ic_arrow) {
            val times = MicOptions.timeouts.map { choice.copy(minutes = it) }
            choose("Auto-stop", times.map { it.timeout }) { times[it] }
        }
        note(if (choice.access == MicAccess.LEVELS)
            "All Ubuntu commands and agents can read peak and RMS levels. Audio stays on the phone."
        else "All Ubuntu commands and agents can record and stream audio from this input.")
        item(R.drawable.ic_mic, "While open", "Stop when you leave this screen") {
            host.start(activity, choice, MicMode.VISIBLE)
            refresh()
        }
        item(R.drawable.ic_mic, "On demand", "Available even when locked", R.drawable.ic_arrow) { background() }
    }
}
