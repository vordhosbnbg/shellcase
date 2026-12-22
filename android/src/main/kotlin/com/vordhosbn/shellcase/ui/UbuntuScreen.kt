package com.vordhosbn.shellcase.ui

import android.app.Activity
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.vordhosbn.shellcase.BuildConfig
import com.vordhosbn.shellcase.R
import com.vordhosbn.shellcase.tools.AndroidAccess
import com.vordhosbn.shellcase.tools.UbuntuInfo
import com.vordhosbn.shellcase.tools.UbuntuMonitor
import com.vordhosbn.shellcase.tools.UbuntuStorage

/** Ubuntu details and the diagnostics sheet shared with Tools. */
internal class UbuntuScreen(
    activity: Activity, back: () -> Unit, private val update: () -> Unit
) : Sheets(activity) {
    val monitor = UbuntuMonitor(activity)
    private var results: LinearLayout? = null
    private val refresh = iconButton(R.drawable.ic_refresh, "Refresh Ubuntu status") {
        monitor.refresh(forceStorage = true)
        update()
    }
    val header = row().apply {
        setPadding(dp(6), dp(10), dp(6), dp(12))
        add(iconButton(R.drawable.ic_arrow, "Back to Host", click = back).apply { rotation = 180f })
        add(label("Ubuntu", 24, ink, true), weight = 1f, start = 4).isAccessibilityHeading = true
        add(refresh)
    }

    fun stop() {
        dismiss()
        monitor.stop()
    }

    fun render(body: LinearLayout, state: UbuntuMonitor.State, filesAllowed: Boolean) {
        refresh.isEnabled = !state.checking && !state.measuring
        refresh.alpha = if (refresh.isEnabled) 1f else 0.45f
        val info = state.info
        body.hero(state)
        body.storage(state.storage, state.measuring)
        body.section("ENVIRONMENT")
        body.value(R.drawable.ic_layers, "Architecture", info?.architecture ?: "—")
        body.value(R.drawable.ic_server, "Linux kernel", System.getProperty("os.version")?.substringBefore('-') ?: "—")
        body.value(R.drawable.ic_terminal, "Shell", info?.let { "Bash ${it.bash}" } ?: "—")

        body.section("ANDROID")
        body.item(R.drawable.ic_folder, "Shared files", when {
            !AndroidAccess.supportsSharedFiles -> "Requires Android 11 or later"
            filesAllowed -> "All files access allowed"
            else -> "All files access off"
        })
        val network = state.networks?.firstOrNull { it.active }?.name
        body.item(R.drawable.ic_wifi, "Networking", network?.let { "$it · Interfaces and DNS" } ?: "Interfaces and DNS",
            R.drawable.ic_arrow, !state.checking) { networking(state) }
        body.item(R.drawable.ic_phone, "Android paths", "Directory access from Ubuntu",
            R.drawable.ic_arrow, info != null && !state.checking) { info?.let { paths(it) } }
    }

    private fun LinearLayout.hero(state: UbuntuMonitor.State) {
        val info = state.info
        val ready = info != null && state.error == null
        val compact = resources.configuration.let { it.screenWidthDp < 360 || it.fontScale > 1.1f }
        add(FrameLayout(activity)).apply {
            background = shape(panel, 16, stroke)
            clipToOutline = true
            addView(ImageView(activity).apply {
                setImageResource(R.drawable.art_ubuntu)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                if (compact) alpha = 0.2f
            }, FrameLayout.LayoutParams(dp(166), dp(178), Gravity.END or Gravity.CENTER_VERTICAL))
            addView(column().apply {
                setPadding(dp(18), dp(18), dp(12), dp(18))
                add(row()).apply {
                    when {
                        state.checking -> add(label("Checking…", 14, muted))
                        ready -> {
                            add(icon(R.drawable.ic_online, 22).apply { clearColorFilter() })
                            add(label("Ready", 14, ink, true), start = 3)
                        }
                        else -> {
                            add(icon(R.drawable.ic_alert, 17, accent))
                            add(label("Check failed", 14, accent, true), start = 7)
                        }
                    }
                }
                add(label(info?.release?.removePrefix("Ubuntu ") ?: "Ubuntu", 26, ink, true), 8)
                add(label("Cortex ${BuildConfig.CORTEX_VERSION}", 14, muted), 5)
                button("Run diagnostics", R.drawable.ic_pulse, !state.checking, compact = true) { diagnostics() }
            })
        }
        state.error?.let { note(it) }
    }

    private fun size(bytes: Long) = Formatter.formatShortFileSize(activity, bytes)

    private fun LinearLayout.storage(usage: UbuntuStorage?, measuring: Boolean) {
        section("STORAGE")
        if (usage == null) {
            note(if (measuring) "Calculating storage…" else "Could not measure storage. Refresh to try again.")
            return
        }
        val sections = listOf(
            Triple("Ubuntu system", usage.system, accent),
            Triple("Installed tools", usage.tools, 0xffff9991.toInt()),
            Triple("Workspace", usage.projects, 0xffe1e0e5.toInt()),
            Triple("Home and data", usage.home, 0xff817f8b.toInt())
        )
        add(row(), 14).apply {
            add(label("${size(usage.total)} used", 18, ink, true), weight = 1f)
            add(label(if (measuring) "Updating…" else "${size(usage.available)} free on device", 14, muted), start = 6)
        }
        val bar = add(row(), 12).apply {
            background = shape(stroke, 5)
            clipToOutline = true
            layoutParams.height = dp(9)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        for ((title, bytes, color) in sections) {
            if (bytes > 0) bar.addView(View(activity).apply { setBackgroundColor(color) },
                LinearLayout.LayoutParams(0, MATCH_PARENT, bytes.toFloat() / usage.total))
            add(row(), 12).apply {
                addView(View(activity).apply { background = shape(color, 5) }, dp(9), dp(9))
                add(label(title, 15), weight = 1f, start = 10)
                add(label(size(bytes), 14, muted), start = 8)
            }
        }
        if (usage.partial) note("Some files could not be measured. Totals are partial.")
    }

    private fun networking(state: UbuntuMonitor.State) =
        sheet("Networking", R.drawable.ic_wifi, secure = true) {
            section("ANDROID INTERFACES")
            when {
                state.networks == null -> note("Network details unavailable.")
                state.networks.isEmpty() -> note("No active interfaces.")
                else -> state.networks.forEach { link ->
                    add(label(link.name + if (link.active) " · Default" else "", 16, ink, true), 12)
                    link.addresses.forEach { note(it, 5) }
                }
            }
            section("UBUNTU DNS")
            val addresses = state.info?.dns
            if (addresses.isNullOrEmpty()) note("No DNS servers reported.")
            else addresses.forEach { note(it, 8) }
            note("Ubuntu reads /etc/resolv.conf. Refresh after changing networks.", 18)
        }

    private fun paths(info: UbuntuInfo) = sheet("Android paths", R.drawable.ic_phone) {
        note("Directory access from Ubuntu. Android can still restrict individual files.")
        for (path in UbuntuInfo.androidPaths) {
            value(R.drawable.ic_folder, path, if (path in info.accessible) "Readable" else "Unavailable")
        }
    }

    private var lastCheck: UbuntuMonitor.State? = null

    fun refreshDiagnostics() {
        val container = results ?: return
        val current = monitor.state
        if (lastCheck != current) {
            lastCheck = current
            container.showDiagnostics(current)
        }
    }

    fun diagnostics() {
        sheet("Diagnostics", R.drawable.ic_pulse, onDismiss = { results = null; lastCheck = null }) {
            results = add(column())
            runChecks()
        }
    }

    private fun runChecks() {
        monitor.checkGuest(true)
        lastCheck = null
        // Show the pending state now, even when two identical results arrive between UI ticks.
        update()
    }

    private fun LinearLayout.showDiagnostics(state: UbuntuMonitor.State) {
        removeAllViews()
        if (state.checking) {
            note("Checking Bash, package tools, workspace access and DNS…")
            return
        }
        val checks = state.info?.diagnostics
        fun result(title: String, ok: Boolean, detail: String) {
            add(row()).apply {
                setPadding(0, dp(14), 0, dp(14))
                add(icon(if (ok) R.drawable.ic_check else R.drawable.ic_alert, 22,
                    if (ok) 0xff64e4a0.toInt() else accent))
                add(column(), weight = 1f, start = 12).apply {
                    add(label(title, 16, ink, true))
                    add(label(detail, 14, muted), 4)
                }
            }
            divider()
        }
        if (checks == null || state.error != null) note(state.error ?: "No results. Try again.")
        else {
            result("Shell", true, "Bash ${state.info.bash} started.")
            result("APT and dpkg", checks.packages, if (checks.packages) "Package tools responded."
                else "APT or the package database is unavailable.")
            result("Workspace permissions", checks.workspace, if (checks.workspace) "Read and write access available."
                else "Check read and write access to the workspace.")
            result("DNS resolution", checks.lookup, if (checks.lookup) "Resolved ports.ubuntu.com."
                else "Could not resolve ports.ubuntu.com. Check Networking.")
        }
        button("Run again", R.drawable.ic_refresh, primary = false, click = ::runChecks)
    }
}
