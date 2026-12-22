package com.vordhosbn.shellcase.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.Window
import android.view.WindowManager
import android.widget.*
import com.vordhosbn.shellcase.Job
import com.vordhosbn.shellcase.R
import com.vordhosbn.shellcase.harnesses.codex.Codex
import com.vordhosbn.shellcase.server.BackgroundActivity
import com.vordhosbn.shellcase.server.DirectRoute
import com.vordhosbn.shellcase.tools.AndroidAccess
import com.vordhosbn.shellcase.workspace.Workspace

/** A short action sheet on phones, with scrolling for small windows and large text. */
abstract class Sheets(activity: Activity) : Widgets(activity) {
    protected var current: Dialog? = null
        private set

    fun dismiss() { current?.dismiss() }

    protected fun sheet(
        title: String, glyph: Int, secure: Boolean = false, onDismiss: () -> Unit = {},
        content: LinearLayout.(Dialog) -> Unit
    ) {
        dismiss()
        val dialog = Dialog(activity)
        current = dialog
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val card = column().apply {
            background = shape(0xff141416.toInt(), 22, stroke)
            setPadding(dp(18), dp(12), dp(18), dp(20))
            add(row()).apply {
                add(icon(glyph, 26, accent))
                add(label(title, 21, ink, true), weight = 1f, start = 12).isAccessibilityHeading = true
                add(iconButton(R.drawable.ic_close, "Close") { dialog.dismiss() })
            }
            content(dialog)
        }
        val viewport = ScrollView(activity).apply {
            setPadding(dp(10), dp(12), dp(10), dp(12))
            isVerticalScrollBarEnabled = false
            addView(card)
        }
        dialog.setContentView(viewport)
        dialog.setOnDismissListener {
            if (current === dialog) {
                current = null
                onDismiss()
            }
        }
        dialog.window!!.apply {
            if (secure) addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            setBackgroundDrawableResource(android.R.color.transparent)
            setDimAmount(0.68f)
            setGravity(Gravity.BOTTOM)
            setLayout(minOf(dp(580), resources.displayMetrics.widthPixels), WRAP_CONTENT)
        }
        dialog.show()
    }

    protected fun editor(hintText: String, multiline: Boolean) = EditText(activity).apply {
        typeface = Typeface.MONOSPACE
        textSize = 14f
        setTextColor(ink)
        setHintTextColor(muted)
        hint = hintText
        isSaveEnabled = false
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        isSingleLine = !multiline
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
            (if (multiline) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
        if (multiline) {
            minLines = 3
            maxLines = 8
            gravity = Gravity.TOP or Gravity.START
        }
        setPadding(dp(14), dp(14), dp(14), dp(14))
        background = shape(Color.BLACK, 12, stroke)
    }

    protected fun LinearLayout.output(text: TextView, height: Int): ScrollView {
        val scroll = add(ScrollView(activity), 16)
        scroll.layoutParams.height = height
        scroll.background = shape(Color.BLACK, 12, stroke)
        scroll.setPadding(dp(14), dp(14), dp(14), dp(14))
        scroll.addView(text.apply {
            typeface = Typeface.MONOSPACE
            setLineSpacing(dp(4).toFloat(), 1f)
            setTextIsSelectable(true)
            isSaveEnabled = false
        }, MATCH_PARENT, WRAP_CONTENT)
        return scroll
    }
}

class HostDialogs(
    activity: Activity,
    private val workspace: Workspace,
    private val launch: (Job, String) -> Unit
) : Sheets(activity) {
    fun command() = sheet("Run command", R.drawable.ic_terminal) { dialog ->
        note("Bash runs in the private workspace with Shellcase’s Android permissions.")
        val input = add(editor("Enter a Bash command", true), 16)
        val example = "uname -m && pwd && nproc"
        input.setText(example)
        input.selectAll()
        button("Run", R.drawable.ic_play) {
            val command = input.text.toString()
            if (command.isBlank()) input.error = "Enter a command"
            else {
                dialog.dismiss()
                launch(Job.RUN, command)
            }
        }
    }

    fun backgroundActivity(stopped: () -> Boolean) {
        val profile = runCatching { BackgroundActivity(workspace) }.getOrElse {
            message("Couldn’t read T3 settings. Check them in T3 Code.")
            return
        }
        sheet("Background activity", R.drawable.ic_history) { dialog ->
            note("Current T3 profile · ${profile.label}")
            note("New installations use Phone. It checks providers every 15 minutes and turns off automatic Git fetches. Manual refresh and local branch checks still work.")
            when {
                profile.selected && !profile.canRestore -> note("Change this custom profile in T3 Code.")
                !stopped() -> note("Stop T3 on Host before changing the profile.")
                else -> {
                    if (!profile.selected) note("You can restore this profile here until you change it in T3 Code.")
                    val action = when {
                        !profile.selected -> "Use Phone profile"
                        profile.restoreLabel == "Balanced" -> "Use Balanced profile"
                        else -> "Restore previous profile"
                    }
                    button(action, if (profile.selected) R.drawable.ic_refresh else R.drawable.ic_check) {
                        dialog.dismiss()
                        if (!stopped()) message("Stop T3 before changing the profile.")
                        else runCatching { profile.apply() }
                            .onSuccess { message("Profile saved for the next T3 start.") }
                            .onFailure { message("Couldn’t save. Reopen Background activity and try again.") }
                    }
                }
            }
        }
    }

    fun guide() {
        runCatching {
            val notes = activity.assets.open("agent-notes.md").bufferedReader().use { it.readText() }
            val guide = Codex.guide(workspace, notes)
            sheet("Agent notes", R.drawable.ic_document) { dialog ->
                note("Codex · AGENTS.md · Applies to new sessions")
                output(label(guide.section, 14), minOf(dp(380), resources.displayMetrics.heightPixels / 2))
                val action = if (guide.installed) "Remove section" else "Add section"
                button(action, if (guide.installed) R.drawable.ic_close else R.drawable.ic_plus) {
                    dialog.dismiss()
                    runCatching { guide.apply() }.onSuccess { message("AGENTS.md updated for new sessions.") }
                        .onFailure { message(it.message.orEmpty()) }
                }
            }
        }.onFailure { message(it.message.orEmpty()) }
    }

    internal fun share(route: DirectRoute, previous: DirectRoute?, confirm: () -> Unit) =
        sheet("Share over ${route.transport.label}?", R.drawable.ic_alert) { dialog ->
            note(route.url)
            note(if (route.transport == DirectRoute.Transport.WIFI)
                "Direct access uses unencrypted HTTP. Others on this network could read tokens, commands and files. Only share on trusted Wi-Fi."
            else "Direct access uses HTTP and relies on your VPN for encryption. Only share on a trusted VPN that allows incoming connections.")
            if (previous != null) note("Switching will disconnect clients using ${previous.host}.")
            note("Paired clients can connect immediately. Sharing continues until you stop it, the network changes or T3 stops.")
            button("Start sharing", R.drawable.ic_link) {
                dialog.dismiss()
                confirm()
            }
            button("Cancel", primary = false) { dialog.dismiss() }
        }

    fun sharedFiles(allowed: Boolean) = sheet("Shared files", R.drawable.ic_lock) { dialog ->
        note(if (allowed) "All files access is on." else "All files access is off.")
        note("With this Android permission, every process in Shellcase can read and change shared files, including Downloads. Codex approvals are separate.")
        button("Manage Android access", R.drawable.ic_external) {
            dialog.dismiss()
            runCatching { AndroidAccess.manageSharedFiles(activity) }
                .onFailure { message("Open All files access in Android Settings.") }
        }
    }
}
