package com.vordhosbn.shellcase.ui

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.SystemClock
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ProgressBar
import com.vordhosbn.shellcase.HostService
import com.vordhosbn.shellcase.HostSessions
import com.vordhosbn.shellcase.Job
import com.vordhosbn.shellcase.R
import com.vordhosbn.shellcase.Session
import com.vordhosbn.shellcase.server.Connect
import com.vordhosbn.shellcase.server.Connect.Phase
import com.vordhosbn.shellcase.server.ConnectCli
import com.vordhosbn.shellcase.server.T3Server

/** The card only shows public status. Sign-in links, codes and diagnostics stay in secure sheets. */
internal class ConnectCard(
    activity: Activity,
    private val sessions: HostSessions,
    private val launch: (Job, String) -> Unit,
    private val console: SessionDialog
) : Sheets(activity) {
    private val connect get() = sessions.connect
    private var lastPrompt: ConnectCli.Prompt? = null
    private var requestedAt = -5_000L

    data class Model(val state: Connect.State, val checking: Boolean)

    fun refresh(visible: Boolean, entered: Boolean, installed: Boolean): Model? {
        val task = sessions.task
        val link = task?.takeIf { it.job == Job.LINK && !it.done }
        if (link == null && lastPrompt != null) {
            lastPrompt = null
            dismiss()
        }
        if (!visible || !installed) return null
        val now = SystemClock.elapsedRealtime()
        if (entered) connect.requestCheck()
        if (connect.due(now) && sessions.canStart(Job.STATUS) && now - requestedAt >= 1_000) {
            requestedAt = now
            launch(Job.STATUS, "")
        }
        val state = when {
            link != null -> {
                val prompt = ConnectCli.prompt(link.output)
                if (prompt != null && prompt != lastPrompt) {
                    lastPrompt = prompt
                    authorize(link, prompt)
                }
                when {
                    prompt?.install == true -> Connect.State(Phase.INSTALL, "Install the T3 relay to continue.")
                    prompt != null -> Connect.State(Phase.APPROVAL, "Approve this phone in your browser.")
                    else -> Connect.State(Phase.AUTHORIZING, "Preparing T3 Connect…")
                }
            }
            task?.job == Job.LOGOUT && !task.done -> Connect.State(Phase.DISCONNECTING, "Removing remote access…")
            sessions.restarting -> Connect.State(Phase.CONNECTING, "Restarting the local server…")
            else -> {
                val current = connect.state(sessions.running, sessions.server?.online == true, now)
                if (current.phase == Phase.CONNECTING && sessions.server?.status == T3Server.Health.UNREACHABLE.label)
                    current.copy(phase = Phase.FAILED, message = "The local server is not responding.", needsRestart = true)
                else current
            }
        }
        return Model(state, sessions.check != null)
    }

    fun addTo(body: LinearLayout, model: Model?) {
        val state = model?.state
        val phase = state?.phase
        val link = sessions.task?.takeIf { it.job == Job.LINK && !it.done }
        val error = phase in listOf(Phase.FAILED, Phase.LINK_FAILED, Phase.INCOMPLETE, Phase.LIMIT, Phase.REVOKED)
        val waiting = phase in listOf(Phase.UNKNOWN, Phase.CONNECTING, Phase.AUTHORIZING, Phase.DISCONNECTING)
        val amber = 0xfff3b35a.toInt()
        val card = body.add(column(), 22).apply {
            background = shape(panel, 16, stroke)
            setPadding(dp(16), dp(12), dp(12), dp(14))
        }
        val header = card.add(row())
        header.add(icon(R.drawable.ic_cloud, 23))
        header.add(label("T3 Connect", 19, ink, true), weight = 1f, start = 10)
        if (state == null) {
            card.note("Install T3 on Host to connect from other devices.")
            return
        }
        if (link != null || state.details != null) {
            header.add(iconButton(R.drawable.ic_info, "Connection details") {
                if (link != null) console.show(link) else details(state)
            })
        }
        if (link == null && phase != Phase.DISCONNECTING) {
            header.add(iconButton(R.drawable.ic_refresh, "Refresh connection",
                enabled = sessions.canStart(Job.STATUS)) { refreshNow() })
        }
        val line = card.add(row(), 6)
        when {
            waiting || model.checking -> line.addView(ProgressBar(activity).apply {
                indeterminateTintList = ColorStateList.valueOf(amber)
            }, dp(18), dp(18))
            phase == Phase.CONNECTED -> line.addView(android.widget.ImageView(activity).apply {
                setImageResource(R.drawable.ic_online)
            }, dp(24), dp(24))
            error -> line.add(icon(R.drawable.ic_alert, 18, accent))
            else -> line.add(icon(if (phase == Phase.APPROVAL) R.drawable.ic_key else R.drawable.ic_history, 18, when (phase) {
                Phase.RESTART, Phase.APPROVAL, Phase.INSTALL -> amber
                else -> muted
            }))
        }
        line.add(label(state.phase.title, 16, if (error) accent else ink, true), weight = 1f, start = 9)
        card.note(state.message, 8)
        val actions = card.add(row(), 12)
        fun action(text: String, onTap: () -> Unit) {
            actions.add(label(text, 15, accent, true), weight = 1f).apply {
                minimumHeight = dp(48)
                gravity = Gravity.CENTER_VERTICAL
                control(text, enabled = !sessions.restarting && (!sessions.busy || link != null), click = onTap)
            }
        }
        when {
            link != null -> {
                if (phase == Phase.APPROVAL || phase == Phase.INSTALL) {
                    action("Continue") { lastPrompt?.let { authorize(link, it) } }
                }
                action("Cancel") { link.stop() }
            }
            state.needsRestart && sessions.running ->
                action(if (phase == Phase.LIMIT) "Retry connection" else "Restart T3") { restart() }
            phase == Phase.OFF || phase == Phase.REVOKED || phase == Phase.LINK_FAILED ->
                action("Link account") { launch(Job.LINK, "") }
            phase == Phase.STOPPED || phase == Phase.LIMIT -> action("Start T3") { launch(Job.SERVE, "") }
            phase == Phase.INCOMPLETE && !state.canDisconnect -> action("Link account") { launch(Job.LINK, "") }
            phase == Phase.CONNECTING || phase == Phase.UNKNOWN -> {
                if (!sessions.restarting) action("Stop checking") {
                    connect.pause()
                    sessions.cancelCheck()
                }
            }
            (phase == Phase.FAILED || phase == Phase.PAUSED) && !model.checking ->
                action("Retry connection") { refreshNow() }
        }
        if (phase == Phase.LIMIT) action("Instructions") { instructions() }
        if (state.canDisconnect) {
            if (actions.childCount == 0) action("Disconnect account") { disconnect() }
            else actions.add(iconButton(R.drawable.ic_unlink, "Disconnect account",
                enabled = sessions.canStart(Job.LOGOUT)) { disconnect() })
        }
    }

    private fun refreshNow() {
        if (sessions.canStart(Job.STATUS)) {
            requestedAt = SystemClock.elapsedRealtime()
            connect.requestCheck()
            launch(Job.STATUS, "")
        }
    }

    private fun authorize(session: Session, prompt: ConnectCli.Prompt) =
        sheet("Link this phone", R.drawable.ic_cloud, secure = true) { dialog ->
            if (prompt.install) {
                note("T3 Connect needs the cloudflared relay. Download and install it in Shellcase?")
                button("Install relay", R.drawable.ic_download) {
                    dialog.dismiss()
                    session.send("y")
                }
            } else {
                note("Open T3 in your browser and approve this phone. Only approve a matching code.")
                add(label(prompt.code.orEmpty(), 24, ink, true), 16).gravity = Gravity.CENTER
                button("Open browser", R.drawable.ic_external) {
                    runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(prompt.url))) }
                        .onFailure { message("Open connection details to view the sign-in link.") }
                }
            }
            button("Cancel linking", primary = false) { dialog.dismiss(); session.stop() }
        }

    private fun restart() = sheet("Restart T3?", R.drawable.ic_refresh) { dialog ->
        note("Restarting interrupts active sessions and turns off direct sharing. The server will start again on this device only.")
        button("Restart T3", R.drawable.ic_refresh) {
            dialog.dismiss()
            launch(Job.SERVE, HostService.RESTART)
        }
        button("Cancel", primary = false) { dialog.dismiss() }
    }

    private fun disconnect() = sheet("Disconnect account?", R.drawable.ic_unlink) { dialog ->
        note("This removes T3 Connect access and signs this phone out of your T3 account. Local sessions and direct pairing stay available.")
        button("Disconnect", R.drawable.ic_unlink) { dialog.dismiss(); launch(Job.LOGOUT, "") }
        button("Cancel", primary = false) { dialog.dismiss() }
    }

    private fun instructions() = sheet("Free a host slot", R.drawable.ic_cloud) { dialog ->
        note("Open your account menu in T3 Code, then T3 Connect. Choose an unused host and select Deregister.")
        note("This disconnects that host’s remote route. Return here and tap Retry connection to restart T3.")
        button("Done", primary = false) { dialog.dismiss() }
    }

    private fun details(state: Connect.State) =
        sheet("Connection details", R.drawable.ic_info, secure = true) { dialog ->
            note(state.message)
            output(label(state.details.orEmpty(), 13), minOf(dp(310), resources.displayMetrics.heightPixels / 3))
            button("Close", primary = false) { dialog.dismiss() }
        }
}
