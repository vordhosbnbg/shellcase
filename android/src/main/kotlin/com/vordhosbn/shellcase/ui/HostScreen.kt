package com.vordhosbn.shellcase.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.InsetDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.*
import com.vordhosbn.shellcase.BuildConfig
import com.vordhosbn.shellcase.HostSessions
import com.vordhosbn.shellcase.Job
import com.vordhosbn.shellcase.R
import com.vordhosbn.shellcase.Session
import com.vordhosbn.shellcase.camera.CameraActivity
import com.vordhosbn.shellcase.cameraHost
import com.vordhosbn.shellcase.micHost
import com.vordhosbn.shellcase.microphone.MicActivity
import com.vordhosbn.shellcase.navigation.Destination
import com.vordhosbn.shellcase.server.DirectRoute
import com.vordhosbn.shellcase.server.DirectSharing
import com.vordhosbn.shellcase.server.T3Server
import com.vordhosbn.shellcase.tools.AndroidAccess
import com.vordhosbn.shellcase.tools.UbuntuMonitor
import com.vordhosbn.shellcase.workspace.Workspace

class HostScreen(
    activity: Activity,
    private val sessions: HostSessions,
    private val workspace: Workspace,
    private val ubuntuReady: () -> Boolean,
    private val launch: (Job, String) -> Unit,
    initialPage: Int
) : Widgets(activity) {
    private companion object { const val UBUNTU = 3 }

    private val body = column()
    private val tabs = row()
    private val scroll = ScrollView(activity)
    private val status = label("", 14)
    private val dot = View(activity)
    private val compact = resources.configuration.let { it.screenWidthDp < 360 || it.fontScale > 1.15f }
    private val largeText = resources.configuration.fontScale >= 1.6f
    private val dotDiameter = dp(if (largeText) 13 else 8)
    private val dialogs = HostDialogs(activity, workspace, launch)
    private val harnesses = HarnessViews(activity, sessions, workspace, launch)
    private val console = SessionDialog(activity, sessions)
    private val connect = ConnectCard(activity, sessions, launch, console)
    private val header = row()
    private val ubuntu = UbuntuScreen(activity, { back() }, { refresh() })
    private val usb = UsbSheet(activity)
    private val bluetooth = BluetoothSheet(activity)
    private val wifi = WifiSheet(activity)
    private val cellular = CellSheet(activity)
    private val nfc = NfcSheet(activity)
    private val gps = GpsSheet(activity)
    private val sensors = SensorSheet(activity)
    private var lastState: State? = null
    var page = initialPage
        private set
    val showingUbuntu get() = page == UBUNTU
    var onUbuntuChanged: (Boolean) -> Unit = {}

    private data class State(
        val page: Int, val status: String?, val running: Boolean, val online: Boolean,
        val task: Session?, val busy: Boolean, val filesAllowed: Boolean,
        val sharing: DirectSharing.State?, val connect: ConnectCard.Model?,
        val ubuntu: UbuntuMonitor.State?, val usb: String?, val bluetooth: String?, val wifi: String?,
        val cellular: String?, val nfc: String?, val gps: String?, val sensors: String?, val camera: String?,
        val mic: String?
    )

    val root = column()

    init {
        root.setBackgroundColor(Color.BLACK)
        root.setOnApplyWindowInsetsListener { v, insets ->
            val gutter = dp(maxOf(0, (resources.configuration.screenWidthDp - 580) / 2))
            @Suppress("DEPRECATION")
            v.setPadding(insets.systemWindowInsetLeft + gutter, insets.systemWindowInsetTop,
                insets.systemWindowInsetRight + gutter, insets.systemWindowInsetBottom)
            insets
        }
        root.add(ubuntu.header).visibility = View.GONE
        root.add(header).apply {
            setPadding(dp(20), dp(18), dp(20), dp(22))
            clipToPadding = false
            addView(icon(R.drawable.ic_mark, 34, accent), dp(34), dp(25))
            add(label("Shellcase", 24, ink, true), weight = 1f, start = 9)
            // The halo extends one dot diameter into the existing space on each side.
            val size = 3 * dotDiameter
            addView(dot, LinearLayout.LayoutParams(size, size).apply {
                marginStart = -dotDiameter
                marginEnd = -dotDiameter
            })
            if (!largeText) add(status, start = 8)
        }
        root.add(scroll, weight = 1f)
        scroll.isVerticalScrollBarEnabled = false
        body.setPadding(dp(16), dp(2), dp(16), dp(24))
        scroll.addView(body)
        root.divider()
        root.add(tabs)
    }

    private fun navigate(destination: Int) {
        if (showingUbuntu) ubuntu.stop()
        val changed = showingUbuntu != (destination == UBUNTU)
        page = destination
        if (changed) onUbuntuChanged(showingUbuntu)
        refresh()
        scroll.scrollTo(0, 0)
    }

    internal fun open(target: Destination) {
        dismiss()
        when (target) {
            Destination.HOST -> navigate(0)
            Destination.CONNECT -> navigate(1)
            Destination.UBUNTU -> navigate(UBUNTU)
            else -> navigate(2)
        }
        when (target) {
            Destination.FILES -> if (AndroidAccess.supportsSharedFiles) dialogs.sharedFiles(AndroidAccess.sharedFilesAllowed)
            Destination.USB -> usb.show()
            Destination.BLUETOOTH -> bluetooth.show()
            Destination.WIFI -> wifi.show()
            Destination.CELLULAR -> cellular.show()
            Destination.NFC -> nfc.show()
            Destination.GPS -> gps.show()
            Destination.SENSORS -> sensors.show()
            Destination.CAMERA -> camera()
            Destination.MICROPHONE -> microphone()
            else -> Unit
        }
    }

    private fun microphone() = activity.startActivity(Intent(activity, MicActivity::class.java))
    private fun camera() = activity.startActivity(Intent(activity, CameraActivity::class.java))

    fun back(): Boolean {
        if (!showingUbuntu) return false
        navigate(0)
        return true
    }

    fun pause() {
        nfc.pause()
        gps.pause()
        sensors.pause()
        if (showingUbuntu) ubuntu.stop()
    }

    fun refresh(force: Boolean = false) {
        if (showingUbuntu && (force || lastState?.page != page)) ubuntu.monitor.refresh()
        val card = connect.refresh(page == 1, force || lastState?.page != page,
            page == 1 && T3Server.distribution.installed(workspace))
        val state = State(page, sessions.server?.status, sessions.running, sessions.server?.online == true,
            sessions.task, sessions.busy, AndroidAccess.sharedFilesAllowed, sessions.sharing?.state, card,
            if (showingUbuntu) ubuntu.monitor.state else null,
            if (page == 2) usb.refresh(force || lastState?.page != page) else null,
            if (page == 2) bluetooth.refresh(force || lastState?.page != page) else null,
            if (page == 2) wifi.refresh(force || lastState?.page != page) else null,
            if (page == 2) cellular.refresh(force || lastState?.page != page) else null,
            if (page == 2) nfc.refresh(force || lastState?.page != page) else null,
            if (page == 2) gps.refresh(force || lastState?.page != page) else null,
            if (page == 2) sensors.refresh(force || lastState?.page != page) else null,
            if (page == 2) activity.cameraHost.summary else null,
            if (page == 2) activity.micHost.summary else null)
        if (force || state != lastState) {
            if (state.page != lastState?.page) renderNavigation()
            lastState = state
            render(state)
        }
        console.refresh()
    }

    fun permissionResult(requestCode: Int) {
        bluetooth.permissionResult(requestCode)
        wifi.permissionResult(requestCode)
        cellular.permissionResult(requestCode)
        gps.permissionResult(requestCode)
        sensors.permissionResult(requestCode)
    }

    fun dismiss() {
        ubuntu.stop()
        usb.dismiss()
        bluetooth.dismiss()
        wifi.dismiss()
        cellular.dismiss()
        nfc.dismiss()
        gps.dismiss()
        sensors.dismiss()
        dialogs.dismiss()
        harnesses.dismiss()
        console.dismiss()
        connect.dismiss()
    }

    private fun start(job: Job) = launch(job, "")

    private fun renderNavigation() {
        header.visibility = if (showingUbuntu) View.GONE else View.VISIBLE
        ubuntu.header.visibility = if (showingUbuntu) View.VISIBLE else View.GONE
        val selected = if (showingUbuntu) 0 else page
        tabs.removeAllViews()
        listOf("Host" to R.drawable.ic_server, "Connect" to R.drawable.ic_link,
            "Tools" to R.drawable.ic_terminal).forEachIndexed { index, (text, glyph) ->
            val color = if (index == selected) accent else muted
            tabs.add(column(), weight = 1f).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(12), 0, dp(10))
                addView(icon(glyph, 24, color), dp(24), dp(24))
                add(label(text, 12, color), 5).gravity = Gravity.CENTER
                isSelected = index == selected
                control(text) { navigate(index) }
            }
        }
    }

    private fun render(state: State) {
        status.text = if (state.running) state.status else "Offline"
        status.setTextColor(if (state.online) ink else muted)
        if (largeText) dot.contentDescription = status.text
        dot.background = if (state.online) activity.getDrawable(R.drawable.ic_online)
            else InsetDrawable(shape(Color.BLACK, 8, muted), dotDiameter)
        body.removeAllViews()
        state.ubuntu?.let { return ubuntu.render(body, it, state.filesAllowed) }
        state.task?.takeUnless { it.job == Job.LINK || it.job == Job.LOGOUT }?.let { task ->
            body.item(if (state.busy) R.drawable.ic_terminal else R.drawable.ic_history,
                task.job.title, if (state.busy) "In progress" else "Last result", R.drawable.ic_arrow) {
                console.show(task)
            }
            body.add(View(activity), 14)
        }
        when (page) {
            0 -> hostPage(state)
            1 -> connectPage(state)
            2 -> toolsPage(state)
        }
    }

    private fun feature(art: Int, content: LinearLayout.() -> Unit): LinearLayout {
        val box = body.add(column())
        box.background = shape(panel, 16, stroke)
        box.clipToOutline = true
        val frame = box.add(FrameLayout(activity))
        frame.setPadding(dp(1), dp(1), dp(1), 0)
        frame.addView(ImageView(activity).apply {
            setImageResource(art)
            scaleType = ImageView.ScaleType.FIT_XY
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            alpha = when {
                largeText -> 0.20f
                compact -> 0.48f
                else -> 1f
            }
        }, MATCH_PARENT, MATCH_PARENT)
        frame.addView(column().apply {
            minimumHeight = dp(166)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(18), dp(14), dp(18))
            content()
        })
        return box
    }

    private fun LinearLayout.featureTitle(title: String, subtitle: String) {
        add(label(title, 26, ink, true))
        add(label(subtitle, 15, muted), 6)
    }

    private fun LinearLayout.copyBar(display: String, name: String, value: String, singleLine: Boolean = false) {
        divider()
        add(row()).apply {
            minimumHeight = dp(50)
            setPadding(dp(18), dp(8), dp(16), dp(8))
            add(label(display, if (compact) 14 else 15), weight = 1f).apply {
                typeface = Typeface.MONOSPACE
                if (singleLine) {
                    maxLines = 1
                    setAutoSizeTextTypeUniformWithConfiguration(11, 15, 1, TypedValue.COMPLEX_UNIT_SP)
                }
            }
            add(icon(R.drawable.ic_copy, 21), start = 8)
            control("Copy $name, $value") { copy(name, value) }
            tooltipText = "Copy $name"
        }
    }

    private fun LinearLayout.address() = copyBar(T3Server.ADDRESS.removePrefix("http://"),
        "server address", T3Server.ADDRESS, singleLine = true)

    private fun hostPage(state: State) {
        val ready = ubuntuReady()
        val installed = T3Server.distribution.installed(workspace)
        val server = sessions.server
        val feature = feature(R.drawable.art_wave) {
            when {
                !ready -> {
                    featureTitle("Set up Ubuntu", "Private runtime · ARM64")
                    button("Set up", R.drawable.ic_download, sessions.canStart(Job.SETUP),
                        compact = true, description = "Set up Ubuntu") { start(Job.SETUP) }
                }
                !installed -> {
                    featureTitle("Install T3", "Linux ARM64 · 183 MB")
                    button("Install T3", R.drawable.ic_download, sessions.canStart(Job.T3),
                        compact = true) { start(Job.T3) }
                }
                else -> {
                    add(label("T3 SERVER", 12)).letterSpacing = 0.17f
                    val title = when {
                        state.online -> "Running"
                        !state.running -> "Stopped"
                        else -> state.status ?: "Starting"
                    }
                    add(label(title, 32, ink, true), 6)
                    val action = if (state.running) {
                        iconButton(R.drawable.ic_stop, "Stop server", true, server?.canStop == true && sessions.canStopAll) {
                            sessions.stopServer()
                        }
                    } else {
                        iconButton(R.drawable.ic_start, "Start server", true, sessions.canStart(Job.SERVE)) { start(Job.SERVE) }
                    }
                    add(action, top = 17, width = dp(48))
                }
            }
        }
        if (installed) feature.address()
        state.sharing?.active?.let { stopSharingRow(it) }
        if (!state.running && server != null && server.status != "Stopped") body.note(server.status)
        body.section("ENVIRONMENT")
        if (ready) {
            body.item(R.drawable.ic_ubuntu, "Ubuntu", "Cortex ${BuildConfig.CORTEX_VERSION} · ARM64", R.drawable.ic_arrow,
                description = "Ubuntu details, Cortex ${BuildConfig.CORTEX_VERSION}, ARM64") { navigate(UBUNTU) }
            val path = workspace.projects.canonicalPath
            body.item(R.drawable.ic_folder, "Workspace", "~/.shellcase/workspace", R.drawable.ic_copy,
                description = "Copy full workspace path, $path") { copy("workspace path", path) }
        } else {
            body.item(R.drawable.ic_ubuntu, "Ubuntu", "Bundled with Shellcase", R.drawable.ic_download,
                sessions.canStart(Job.SETUP), "Set up bundled Ubuntu") { start(Job.SETUP) }
            body.item(R.drawable.ic_server, "T3 server", "183 MB · Set up Ubuntu first", R.drawable.ic_download,
                enabled = false) { start(Job.T3) }
        }

        harnesses.addTo(body, ready)
    }

    private fun connectPage(state: State) {
        val sharing = state.sharing
        val url = sessions.pairingUrl
        feature(R.drawable.art_network) {
            featureTitle("Direct pairing", "Single use · 5 min")
            button("Create token", R.drawable.ic_key, sessions.canStart(Job.PAIR),
                compact = true, description = "Create 5-minute token") {
                if (url != null && url == sessions.pairingUrl) launch(Job.PAIR, url)
            }
        }.apply {
            directOption(null, sharing)
            sharing?.available?.forEach { directOption(it, sharing) }
        }
        sharing?.active?.let { stopSharingRow(it) }
        body.note(when {
            !state.online -> "Start the server on Host to choose a network and create a token."
            sharing?.notice != null -> sharing.notice
            sharing?.starting != null -> "Starting direct access…"
            sharing?.active?.transport == DirectRoute.Transport.WIFI &&
                sharing.available.any { it.transport == DirectRoute.Transport.VPN } ->
                "Sharing stays on after the token expires. If your VPN blocks Wi-Fi access, try the VPN address."
            sharing?.active != null -> "Tap the checked address to copy it. Sharing stays on after the token expires."
            sharing?.available.isNullOrEmpty() -> "Only this device is available. Join a private Wi-Fi network or VPN to share."
            else -> "Choose an address, then create a token. Anyone with the token can pair."
        })
        connect.addTo(body, state.connect)
    }

    private fun LinearLayout.directOption(route: DirectRoute?, access: DirectSharing.State?) {
        val selected = access?.starting == null && route == access?.active
        val pending = route != null && access?.starting == route
        val url = route?.url ?: T3Server.ADDRESS
        val title = route?.transport?.label ?: "This device"
        val glyph = when (route?.transport) {
            DirectRoute.Transport.WIFI -> R.drawable.ic_wifi
            DirectRoute.Transport.VPN -> R.drawable.ic_lock
            null -> R.drawable.ic_phone
        }
        divider()
        add(row()).apply {
            minimumHeight = dp(64)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            add(icon(glyph, 22, if (selected) accent else muted))
            add(column(), weight = 1f, start = 13).apply {
                add(label(title, 16, ink, selected))
                add(label(url.removePrefix("http://"), 13, muted), 3).apply {
                    typeface = Typeface.MONOSPACE
                    maxLines = 1
                    setAutoSizeTextTypeUniformWithConfiguration(10, 13, 1, TypedValue.COMPLEX_UNIT_SP)
                }
            }
            if (selected) add(icon(R.drawable.ic_check, 18, accent), start = 6)
            add(icon(if (selected) R.drawable.ic_copy else R.drawable.ic_arrow, 19), start = 12)
            isSelected = selected
            val name = when {
                selected -> "Copy server address, $url, $title"
                route == null -> "This device only, stop sharing"
                else -> "Share over $title, ${route.host}"
            }
            control(name, !pending) {
                val sharing = sessions.sharing
                when {
                    selected -> copy("server address", url)
                    route == null -> sharing?.stop()
                    sharing != null -> dialogs.share(route, sharing.state.active) {
                        if (sessions.server?.online == true && sessions.sharing === sharing &&
                            route in sharing.state.available) sharing.select(route)
                        else message("That network is no longer available.")
                    }
                }
            }
        }
    }

    private fun stopSharingRow(route: DirectRoute) {
        body.item(R.drawable.ic_unlink, "Stop sharing", "${route.transport.label} · ${route.host}",
            description = "Stop sharing, ${route.host}") { sessions.sharing?.stop() }
    }

    private fun toolsPage(state: State) {
        val ready = ubuntuReady()
        feature(R.drawable.art_terminal) {
            featureTitle("Command lab", if (ready) "Bash · Ubuntu" else "Set up Ubuntu first")
            button("Run command", R.drawable.ic_play, ready && sessions.canStart(Job.RUN),
                compact = true) { dialogs.command() }
        }.apply {
            if (ready) copyBar("~/.shellcase/workspace", "workspace path", workspace.projects.canonicalPath)
        }
        body.section("ACCESS")
        val supported = AndroidAccess.supportsSharedFiles
        val description = when {
            !supported -> "Requires Android 11 or later"
            state.filesAllowed -> "All files access allowed"
            else -> "All files access off"
        }
        body.item(R.drawable.ic_folder, "Shared files", description, R.drawable.ic_external, supported) {
            dialogs.sharedFiles(state.filesAllowed)
        }
        body.item(R.drawable.ic_usb, "USB devices", state.usb, R.drawable.ic_arrow) { usb.show() }
        body.item(R.drawable.ic_bluetooth, "Bluetooth", state.bluetooth, R.drawable.ic_arrow) { bluetooth.show() }
        body.item(R.drawable.ic_wifi, "Wi-Fi", state.wifi, R.drawable.ic_arrow) { wifi.show() }
        body.item(R.drawable.ic_cellular, "Cellular", state.cellular, R.drawable.ic_arrow) { cellular.show() }
        body.item(R.drawable.ic_nfc, "NFC", state.nfc, R.drawable.ic_arrow) { nfc.show() }
        body.item(R.drawable.ic_gps, "GPS", state.gps, R.drawable.ic_arrow) { gps.show() }
        body.item(R.drawable.ic_pulse, "Sensors", state.sensors, R.drawable.ic_arrow) { sensors.show() }
        body.item(R.drawable.ic_camera, "Camera", state.camera, R.drawable.ic_arrow) { camera() }
        body.item(R.drawable.ic_mic, "Microphone", state.mic, R.drawable.ic_arrow) { microphone() }
        body.item(R.drawable.ic_document, "Agent notes", "AGENTS.md", R.drawable.ic_arrow,
            ready && !state.busy) { dialogs.guide() }

        body.section("ABOUT")
        body.value(R.drawable.ic_info, "Shellcase", BuildConfig.VERSION_NAME)
        body.value(R.drawable.ic_layers, "Cortex", BuildConfig.CORTEX_VERSION)
        if (T3Server.distribution.installed(workspace)) body.value(R.drawable.ic_server, "T3 server", T3Server.VERSION)
    }
}
