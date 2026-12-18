package dev.shellcase.host.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.Typeface
import android.text.util.Linkify
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.ScrollView
import dev.shellcase.host.HostSessions
import dev.shellcase.host.Job
import dev.shellcase.host.Session

class SessionDialog(activity: Activity, private val sessions: HostSessions) : Widgets(activity) {
    private var seen: Session? = null
    private var console: Dialog? = null
    private var refreshConsole: (() -> Unit)? = null

    fun refresh() {
        val session = sessions.task
        if (session != null && seen !== session) show(session)
        if (session == null) seen = null
        refreshConsole?.invoke()
    }

    fun dismiss() { console?.dismiss() }

    fun show(session: Session) {
        console?.dismiss()
        seen = session
        val dialog = Dialog(activity)
        console = dialog
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val content = column()
        content.background = shape(panel, 20)
        content.setPadding(dp(18), dp(18), dp(18), dp(16))
        content.add(label(session.job.title, 20, ink, true))
        val status = content.add(label("", 14, mint), 6)
        val log = content.add(ScrollView(activity), 10)
        log.layoutParams.height = minOf(dp(255), resources.displayMetrics.heightPixels / 3)
        val text = label("", 13).apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            isSaveEnabled = false
            if (session.job == Job.LOGIN || session.job == Job.LINK) autoLinkMask = Linkify.WEB_URLS
        }
        log.addView(text)
        val prompt = content.add(row())
        val input = prompt.add(EditText(activity).apply {
            hint = "Reply to prompt"
            isSingleLine = true
            isSaveEnabled = false
        }, weight = 1f)
        prompt.add(Button(activity).apply {
            this.text = "Send"
            setOnClickListener { session.send(input.text.toString()); input.text.clear() }
        })
        val stop = content.action("Stop") { session.stop() }
        val close = content.action("Hide") { if (session.done) sessions.clear(session); dialog.dismiss() }
        dialog.setContentView(content)
        dialog.window!!.apply {
            addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout(resources.displayMetrics.widthPixels - dp(28), -2)
        }
        val escapes = Regex("\u001B\\[[0-?]*[ -/]*[@-~]")
        var previous: String? = null
        refreshConsole = {
            if (sessions.task !== session) dialog.dismiss()
            else {
                if (status.text != session.status) status.text = session.status
                prompt.visibility = if (session.acceptsInput) View.VISIBLE else View.GONE
                stop.visibility = if (!session.canStop) View.GONE else View.VISIBLE
                val buttonText = if (session.done) "Close & clear" else "Hide"
                if (close.text != buttonText) close.text = buttonText
                if (previous != session.output) {
                    previous = session.output
                    text.text = session.output.replace(escapes, "").replace("\r", "")
                    log.post { log.fullScroll(View.FOCUS_DOWN) }
                }
            }
        }
        dialog.setOnDismissListener { if (console === dialog) { console = null; refreshConsole = null } }
        refreshConsole?.invoke()
        dialog.show()
    }
}
