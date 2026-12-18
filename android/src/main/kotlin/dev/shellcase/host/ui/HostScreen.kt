package dev.shellcase.host.ui

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.view.Gravity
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
    private val badge = label("", 13, mint, true)
    private val console = SessionDialog(activity, sessions)
    private var lastState: State? = null
    var page = initialPage
        private set

    private data class State(
        val page: Int, val status: String?, val running: Boolean,
        val task: Session?, val busy: Boolean, val filesAllowed: Boolean
    )

    fun refresh(force: Boolean = false) {
        val state = State(page, sessions.server?.status, sessions.running, sessions.task,
            sessions.busy, AndroidAccess.sharedFilesAllowed)
        if (force || state != lastState) {
            lastState = state
            render(state)
        }
        console.refresh()
    }

    fun dismiss() = console.dismiss()

    private fun start(job: Job, input: String = "") = launch(job, input)

    val root = column()

    init {
        root.setBackgroundColor(night)
        root.setOnApplyWindowInsetsListener { v, insets ->
            @Suppress("DEPRECATION")
            v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            insets
        }
        val header = root.add(row())
        header.setPadding(dp(20), dp(22), dp(20), dp(20))
        header.addView(ImageView(activity).apply { setImageResource(R.drawable.ic_shellcase) }, dp(36), dp(36))
        header.add(label("Shellcase", 24, ink, true), weight = 1f).setPadding(dp(10), 0, 0, 0)
        header.add(badge)
        badge.setPadding(dp(12), dp(6), dp(12), dp(6))
        root.add(tabs)
        tabs.setPadding(dp(20), 0, dp(20), dp(4))
        root.add(scroll, weight = 1f)
        body.setPadding(dp(18), 0, dp(18), dp(28))
        scroll.addView(body)
    }

    private fun render(state: State) {
        val server = sessions.server
        badge.text = if (state.running) state.status else "Offline"
        badge.background = shape(if (server?.online == true) accent else panel, 24)
        badge.setTextColor(if (server?.online == true) mint else muted)
        tabs.removeAllViews()
        listOf("Host", "Connect", "Tools").forEachIndexed { index, text ->
            val selected = page == index
            tabs.add(label(text, 15, if (selected) mint else muted, selected), weight = 1f).apply {
                gravity = Gravity.CENTER
                minHeight = dp(48)
                if (selected) background = shape(accent, 13)
                isSelected = selected
                setOnClickListener { page = index; refresh(); scroll.scrollTo(0, 0) }
            }
        }
        body.removeAllViews()
        sessions.task?.let {
            body.action(if (it.done) "Last result  ·  ${it.job.title}" else "In progress  ·  ${it.job.title}") {
                console.show(it)
            }
        }
        when (page) {
            0 -> hostPage(ubuntuReady())
            1 -> connectPage(server)
            2 -> toolsPage(ubuntuReady(), state.filesAllowed)
        }
    }

    private fun hostPage(ready: Boolean) {
        val server = sessions.server
        body.card("Phone environment", if (ready) "Ready" else "ARM64") {
            if (!ready) {
                note("Unpack Cortex’s Ubuntu runtime in private storage. Your existing Cortex installation stays separate.")
                action("Set up Ubuntu", sessions.canStart(Job.SETUP), true) { start(Job.SETUP) }
            } else {
                note("Ubuntu runs locally with Cortex 1.30.6. Your workspace stays on this phone.")
                add(label(workspace.projects.canonicalPath, 13, mint), 10).apply {
                    typeface = Typeface.MONOSPACE
                    setTextIsSelectable(true)
                }
            }
        }
        body.card("T3 server", T3Server.VERSION) {
            if (!T3Server.distribution.installed(workspace)) {
                note("Download the Linux ARM64 server from GitHub. Shellcase checks the archive before installation.")
                action("Install T3  ·  183 MB", ready && sessions.canStart(Job.T3), ready) { start(Job.T3) }
            } else {
                note("Once started, T3 keeps running when you leave this screen. Android can still stop the app.")
                add(label(T3Server.ADDRESS, 14, mint), 10).setTextIsSelectable(true)
                if (!sessions.running && server != null && server.status != "Stopped") note(server.status)
                if (!sessions.running) action("Start server", sessions.canStart(Job.SERVE), true) { start(Job.SERVE) }
                else action("Stop server", server?.cancelled != true) { server?.stop() }
            }
        }
        body.card("Codex", Codex.VERSION) {
            if (!Codex.distribution.installed(workspace)) {
                note("Install the CLI from npm plus Python, venv and Git from Ubuntu. Stop T3 before installing.")
                action("Install Codex  ·  162 MB + packages", ready && sessions.canStart(Job.CODEX)) { start(Job.CODEX) }
            } else {
                note(if (Codex.hasCatalog(workspace)) "Direct tools and hosted search load on server start."
                    else "Sign in, refresh providers in T3, then restart the server to load direct tools and hosted search.")
                action("Sign in with device code", sessions.canStart(Job.LOGIN)) { start(Job.LOGIN) }
                action("Check sign-in", sessions.canStart(Job.CHECK)) { start(Job.CHECK) }
            }
        }
    }

    private fun connectPage(server: Session?) {
        body.card("Direct pairing", "This phone") {
            note("Add this environment in T3 Code using the local address and a single-use token. Anyone with the token can pair while it’s valid.")
            add(label(T3Server.ADDRESS, 15, mint), 12).setTextIsSelectable(true)
            if (server?.online != true) note("Start the server on the Host tab first.")
            action("Create 5-minute token", sessions.canStart(Job.PAIR), true) { start(Job.PAIR) }
        }
        body.card("T3 Connect", "Experimental") {
            val installed = T3Server.distribution.installed(workspace)
            note("Link this phone to your T3 account for remote access. The CLI may request a tunnel download. Stop T3 before linking and start it again afterward.")
            action("Link with T3 Connect", installed && sessions.canStart(Job.LINK)) { start(Job.LINK) }
            if (installed) {
                action("Check connection", sessions.canStart(Job.STATUS)) { start(Job.STATUS) }
                action("Disconnect account", sessions.canStart(Job.LOGOUT)) {
                    AlertDialog.Builder(activity).setTitle("Disconnect T3 Connect?")
                        .setMessage("Disable remote access through Connect and clear the T3 account authorization for this environment.")
                        .setPositiveButton("Disconnect") { _, _ -> start(Job.LOGOUT) }
                        .setNegativeButton("Cancel", null).show()
                }
            }
        }
    }

    private fun toolsPage(ready: Boolean, filesAllowed: Boolean) {
        body.card("Command lab", "Bash") {
            note("Run a command in the private workspace. It has the same Android access as Shellcase.")
            action("Run a command", ready && sessions.canStart(Job.RUN), true) { commandDialog() }
        }
        body.card("Shared files", if (filesAllowed) "Allowed" else "Optional") {
            note("All files access lets every process here read and change shared files, including Downloads. Codex approvals are separate.")
            if (AndroidAccess.supportsSharedFiles) action("Manage Android access") {
                runCatching { AndroidAccess.manageSharedFiles(activity) }.onFailure { message("Open All files access in Android Settings.") }
            } else note("Requires Android 11 or later.")
        }
        body.card("Agent guidance", "Optional") {
            note("Review the Android notes before adding them to the user-level AGENTS.md in this Codex home.")
            action("Review agent notes", ready && !sessions.busy) { guideDialog() }
        }
        body.note("Shellcase ${BuildConfig.VERSION_NAME}  /  Cortex 1.30.6  /  ARM64")
    }

    private fun commandDialog() {
        val input = EditText(activity).apply {
            typeface = Typeface.MONOSPACE
            minLines = 3
            setText("uname -m && pwd && nproc")
            selectAll()
            isSaveEnabled = false
        }
        AlertDialog.Builder(activity).setTitle("Run in Ubuntu").setView(input)
            .setPositiveButton("Run") { _, _ ->
                if (input.text.isNotBlank()) start(Job.RUN, input.text.toString())
            }.setNegativeButton("Cancel", null).show()
    }

    private fun message(text: String) = Toast.makeText(activity, text, Toast.LENGTH_LONG).show()

    private fun guideDialog() {
        runCatching {
            val notes = activity.assets.open("agent-notes.md").bufferedReader().use { it.readText() }
            val guide = Codex.guide(workspace, notes)
            val action = if (guide.installed) "Remove section" else "Add section"
            AlertDialog.Builder(activity).setTitle("Codex · AGENTS.md").setMessage(guide.section)
                .setPositiveButton(action) { _, _ ->
                    runCatching { guide.apply() }.onSuccess { message("AGENTS.md updated for new sessions.") }
                        .onFailure { message(it.message.orEmpty()) }
                }.setNegativeButton("Cancel", null).show()
        }.onFailure { message(it.message.orEmpty()) }
    }
}
