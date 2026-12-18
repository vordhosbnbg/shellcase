package com.vordhosbn.shellcase.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.text.util.Linkify
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import com.vordhosbn.shellcase.HostSessions
import com.vordhosbn.shellcase.Job
import com.vordhosbn.shellcase.R
import com.vordhosbn.shellcase.Session
import com.vordhosbn.shellcase.harnesses.Harness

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
        val provider = Harness.entries.find { session.job == it.login || session.job == it.check || session.job == it.install }
        val glyph = provider?.logo ?: when (session.job) {
            Job.PAIR -> R.drawable.ic_key
            Job.LINK, Job.STATUS, Job.LOGOUT -> R.drawable.ic_cloud
            Job.SETUP, Job.T3 -> R.drawable.ic_download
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
            val signingIn = session.job.providerLogin
            val log = output(text, if (signingIn) WRAP_CONTENT else minOf(dp(264), resources.displayMetrics.heightPixels / 3))
            var signInUrl: String? = null
            var needsCode = false
            val browser = if (signingIn) button("Open browser", R.drawable.ic_external) {
                signInUrl?.let { url ->
                    runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                        .onFailure { message("Could not open a browser.") }
                }
            } else null
            val prompt = add(row(), 12)
            val input = prompt.add(editor("Reply to prompt", false), weight = 1f)
            if (signingIn) {
                input.hint = "Sign-in code"
                input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            prompt.add(iconButton(R.drawable.ic_send, "Send", primary = true) {
                if (signingIn && input.text.isBlank()) return@iconButton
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
                    val output = session.output
                    stop.visibility = if (session.canStop) View.VISIBLE else View.GONE
                    hide.visibility = if (session.done) View.GONE else View.VISIBLE
                    clear.visibility = if (session.done) View.VISIBLE else View.GONE
                    if (previous != output) {
                        previous = output
                        val plain = output.replace(escapes, "").replace("\r", "")
                        if (signingIn) {
                            // Wait for a complete line, even when the PTY splits a long OAuth URL.
                            val line = plain.substringBeforeLast('\n', "").substringAfterLast('\n')
                            needsCode = line.startsWith("CODE ")
                            signInUrl = if (needsCode || line.startsWith("BROWSER ")) line.substringAfter(' ') else null
                            text.text = when {
                                needsCode -> "Paste the code from your browser below."
                                signInUrl != null -> "Finish in the browser, then return to Shellcase."
                                line == "VERIFY" -> "Verifying…"
                                else -> line
                            }
                        } else text.text = plain
                        log.visibility = if (text.text.isBlank()) View.GONE else View.VISIBLE
                        log.post { log.fullScroll(View.FOCUS_DOWN) }
                    }
                    prompt.visibility = if (session.acceptsInput && (!signingIn || needsCode)) View.VISIBLE else View.GONE
                    browser?.visibility = if (session.active && signInUrl != null) View.VISIBLE else View.GONE
                }
            }
            refreshConsole?.invoke()
        }
    }
}
