package dev.shellcase.host.ui

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.*
import dev.shellcase.host.BuildConfig
import dev.shellcase.host.HostSessions
import dev.shellcase.host.Job
import dev.shellcase.host.R
import dev.shellcase.host.Session
import dev.shellcase.host.harnesses.codex.Codex
import dev.shellcase.host.server.T3Server
import dev.shellcase.host.tools.AndroidAccess
import dev.shellcase.host.workspace.Workspace

class HostScreen(
    activity: Activity,
    private val sessions: HostSessions,
    private val workspace: Workspace,
    private val ubuntuReady: () -> Boolean,
    private val launch: (Job, String) -> Unit,
    initialPage: Int
) : Widgets(activity) {
    private val body = column()
    private val tabs = row()
    private val scroll = ScrollView(activity)
    private val status = label("", 14)
    private val dot = View(activity)
    private val compact = resources.configuration.let { it.screenWidthDp < 360 || it.fontScale > 1.15f }
    private val largeText = resources.configuration.fontScale >= 1.6f
    private val dialogs = HostDialogs(activity, workspace, launch)
    private val console = SessionDialog(activity, sessions)
    private var lastState: State? = null
    var page = initialPage
        private set

    private data class State(
        val page: Int, val status: String?, val running: Boolean, val online: Boolean,
        val task: Session?, val busy: Boolean, val filesAllowed: Boolean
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
        root.add(row()).apply {
            setPadding(dp(20), dp(18), dp(20), dp(22))
            addView(icon(R.drawable.ic_mark, 34, accent), dp(34), dp(25))
            add(label("Shellcase", 24, ink, true), weight = 1f, start = 9)
            val diameter = dp(if (largeText) 13 else 8)
            addView(dot, diameter, diameter)
            if (!largeText) add(status, start = 8)
        }
        root.add(scroll, weight = 1f)
        scroll.isVerticalScrollBarEnabled = false
        body.setPadding(dp(16), dp(2), dp(16), dp(24))
        scroll.addView(body)
        root.divider()
        root.add(tabs)
    }

    fun refresh(force: Boolean = false) {
        val state = State(page, sessions.server?.status, sessions.running, sessions.server?.online == true,
            sessions.task, sessions.busy, AndroidAccess.sharedFilesAllowed)
        if (force || state != lastState) {
            if (state.page != lastState?.page) renderNavigation()
            lastState = state
            render(state)
        }
        console.refresh()
    }

    fun dismiss() {
        dialogs.dismiss()
        console.dismiss()
    }

    private fun start(job: Job) = launch(job, "")

    private fun renderNavigation() {
        tabs.removeAllViews()
        listOf("Host" to R.drawable.ic_server, "Connect" to R.drawable.ic_link,
            "Tools" to R.drawable.ic_terminal).forEachIndexed { index, (text, glyph) ->
            val color = if (index == page) accent else muted
            tabs.add(column(), weight = 1f).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(12), 0, dp(10))
                addView(icon(glyph, 24, color), dp(24), dp(24))
                add(label(text, 12, color), 5).gravity = Gravity.CENTER
                isSelected = index == page
                control(text) {
                    page = index
                    refresh()
                    scroll.scrollTo(0, 0)
                }
            }
        }
    }

    private fun render(state: State) {
        status.text = if (state.running) state.status else "Offline"
        status.setTextColor(if (state.online) ink else muted)
        if (largeText) dot.contentDescription = status.text
        dot.background = if (state.online) shape(accent, 8) else shape(Color.BLACK, 8, muted)
        body.removeAllViews()
        state.task?.let { task ->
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
                        iconButton(R.drawable.ic_stop, "Stop server", true, server?.canStop == true) { server?.stop() }
                    } else {
                        iconButton(R.drawable.ic_start, "Start server", true, sessions.canStart(Job.SERVE)) { start(Job.SERVE) }
                    }
                    add(action, top = 17, width = dp(48))
                }
            }
        }
        if (installed) feature.address()
        if (!state.running && server != null && server.status != "Stopped") body.note(server.status)
        body.section("ENVIRONMENT")
        if (ready) {
            body.item(R.drawable.ic_ubuntu, "Ubuntu", "Cortex 1.30.6 · ARM64", R.drawable.ic_check,
                description = "Ubuntu ready, Cortex 1.30.6, ARM64")
            val path = workspace.projects.canonicalPath
            body.item(R.drawable.ic_folder, "Workspace", "~/.shellcase/workspace", R.drawable.ic_copy,
                description = "Copy full workspace path, $path") { copy("workspace path", path) }
        } else {
            body.item(R.drawable.ic_ubuntu, "Ubuntu", "Bundled with Shellcase", R.drawable.ic_download,
                sessions.canStart(Job.SETUP), "Set up bundled Ubuntu") { start(Job.SETUP) }
            body.item(R.drawable.ic_server, "T3 server", "183 MB · Set up Ubuntu first", R.drawable.ic_download,
                enabled = false) { start(Job.T3) }
        }

        body.section("HARNESS")
        if (!Codex.distribution.installed(workspace)) {
            val info = if (state.running) "Stop T3 to install" else "162 MB + Python, Git and venv"
            body.item(R.drawable.ic_codex, "Install Codex", info, R.drawable.ic_download,
                ready && sessions.canStart(Job.CODEX)) { start(Job.CODEX) }
        } else {
            body.item(R.drawable.ic_codex, "Codex", Codex.VERSION, R.drawable.ic_check,
                description = "Codex ${Codex.VERSION} installed")
            body.item(R.drawable.ic_key, "Sign in with device code", end = R.drawable.ic_arrow,
                enabled = sessions.canStart(Job.LOGIN)) { start(Job.LOGIN) }
            body.item(R.drawable.ic_refresh, "Check sign-in", end = R.drawable.ic_arrow,
                enabled = sessions.canStart(Job.CHECK)) { start(Job.CHECK) }
            if (!Codex.hasCatalog(workspace)) body.note("After sign-in, refresh providers in T3 and restart the server to enable direct tools and web search.")
        }
    }

    private fun connectPage(state: State) {
        val installed = T3Server.distribution.installed(workspace)
        feature(R.drawable.art_network) {
            featureTitle("Direct pairing", "This phone · 5 min")
            button("Create token", R.drawable.ic_key, sessions.canStart(Job.PAIR),
                compact = true, description = "Create 5-minute token") { start(Job.PAIR) }
        }.address()
        body.note(if (state.online) "Use the token once in T3 Code. Anyone who has it can pair."
            else "Start the server on Host to create a pairing token.")
        body.section("T3 CONNECT")
        body.item(R.drawable.ic_cloud, "Link account", "Remote access · Experimental", R.drawable.ic_arrow,
            installed && sessions.canStart(Job.LINK)) { start(Job.LINK) }
        body.item(R.drawable.ic_check, "Check connection", end = R.drawable.ic_arrow,
            enabled = installed && sessions.canStart(Job.STATUS)) { start(Job.STATUS) }
        body.item(R.drawable.ic_unlink, "Disconnect account", end = R.drawable.ic_arrow,
            enabled = installed && sessions.canStart(Job.LOGOUT)) { dialogs.disconnect() }
        body.note(when {
            !installed -> "Install T3 on Host to connect from other devices."
            state.running -> "Stop the server to link or disconnect an account."
            else -> "Link your T3 account, then start the server. T3 may ask to download the tunnel software."
        })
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
        body.item(R.drawable.ic_document, "Agent notes", "AGENTS.md", R.drawable.ic_arrow,
            ready && !state.busy) { dialogs.guide() }

        body.section("ABOUT")
        body.value(R.drawable.ic_info, "Shellcase", BuildConfig.VERSION_NAME)
        body.value(R.drawable.ic_layers, "Cortex", "1.30.6")
        if (T3Server.distribution.installed(workspace)) body.value(R.drawable.ic_server, "T3 server", T3Server.VERSION)
    }
}
