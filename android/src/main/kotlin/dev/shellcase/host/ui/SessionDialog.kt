package dev.shellcase.host.ui

import android.app.Activity
import android.text.util.Linkify
import android.view.View
import dev.shellcase.host.HostSessions
import dev.shellcase.host.Job
import dev.shellcase.host.R
import dev.shellcase.host.Session

class SessionDialog(activity: Activity, private val sessions: HostSessions) : Sheets(activity) {
    private var seen: Session? = null
    private var refreshConsole: (() -> Unit)? = null
    private val escapes = Regex("\u001B\\[[0-?]*[ -/]*[@-~]")

    fun refresh() {
        val session = sessions.task
        if (session != null && seen !== session) show(session)
        if (session == null) seen = null
        refreshConsole?.invoke()
    }

    fun show(session: Session) {
        seen = session
        val glyph = when (session.job) {
            Job.LOGIN, Job.PAIR -> R.drawable.ic_key
            Job.LINK, Job.STATUS, Job.LOGOUT -> R.drawable.ic_cloud
            Job.SETUP, Job.T3, Job.CODEX -> R.drawable.ic_download
            Job.CHECK -> R.drawable.ic_codex
            else -> R.drawable.ic_terminal
        }
        sheet(session.job.title, glyph, secure = true, onDismiss = { refreshConsole = null }) { dialog ->
            val summary = add(row(), 10)
            val state = summary.add(icon(R.drawable.ic_history, 20))
            val status = summary.add(label("", 15), weight = 1f, start = 9)
            val text = label("", 13).apply {
                setLinkTextColor(accent)
                if (session.job == Job.LOGIN || session.job == Job.LINK) autoLinkMask = Linkify.WEB_URLS
            }
            val log = output(text, minOf(dp(264), resources.displayMetrics.heightPixels / 3))
            val prompt = add(row(), 12)
            val input = prompt.add(editor("Reply to prompt", false), weight = 1f)
            prompt.add(iconButton(R.drawable.ic_send, "Send", primary = true) {
                session.send(input.text.toString())
                input.text.clear()
            }, start = 10)
            val stop = button("Stop", R.drawable.ic_stop) { session.stop() }
            val hide = button("Hide", primary = false) { dialog.dismiss() }
            val clear = button("Close & clear", primary = false) {
                sessions.clear(session)
                dialog.dismiss()
            }
            var previous: String? = null
            refreshConsole = {
                if (sessions.task !== session) dialog.dismiss()
                else {
                    if (status.text != session.status) {
                        status.text = session.status
                        val glyphId = when {
                            !session.done -> R.drawable.ic_history
                            session.status.startsWith("Failed") || session.status.startsWith("Exited") ||
                                session.status.startsWith("Process") || session.status.startsWith("Stopped by") -> R.drawable.ic_alert
                            session.cancelled -> R.drawable.ic_stop
                            else -> R.drawable.ic_check
                        }
                        state.setImageResource(glyphId)
                        state.setColorFilter(if (glyphId == R.drawable.ic_alert) accent else ink)
                    }
                    prompt.visibility = if (session.acceptsInput) View.VISIBLE else View.GONE
                    stop.visibility = if (session.canStop) View.VISIBLE else View.GONE
                    hide.visibility = if (session.done) View.GONE else View.VISIBLE
                    clear.visibility = if (session.done) View.VISIBLE else View.GONE
                    val output = session.output
                    if (previous != output) {
                        previous = output
                        log.visibility = if (output.isBlank()) View.GONE else View.VISIBLE
                        text.text = output.replace(escapes, "").replace("\r", "")
                        log.post { log.fullScroll(View.FOCUS_DOWN) }
                    }
                }
            }
            refreshConsole?.invoke()
        }
    }
}
