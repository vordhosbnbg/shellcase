package com.vordhosbn.shellcase.ui

import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.vordhosbn.shellcase.HostSessions
import com.vordhosbn.shellcase.Job
import com.vordhosbn.shellcase.R
import com.vordhosbn.shellcase.harnesses.Harness
import com.vordhosbn.shellcase.harnesses.codex.Codex
import com.vordhosbn.shellcase.server.T3Server
import com.vordhosbn.shellcase.workspace.Workspace

val Harness.logo get() = when (this) {
    Harness.CODEX -> R.drawable.ic_codex
    Harness.CLAUDE -> R.drawable.ic_claude
    Harness.ANTIGRAVITY -> R.drawable.ic_antigravity
}

class HarnessViews(
    activity: android.app.Activity,
    private val sessions: HostSessions,
    private val workspace: Workspace,
    private val launch: (Job, String) -> Unit
) : Sheets(activity) {
    fun addTo(body: LinearLayout, ready: Boolean) {
        body.section("HARNESSES")
        val config = resources.configuration
        val stacked = config.screenWidthDp / config.fontScale < 330
        val choices = body.add(if (stacked) column() else row(), 12)
        for ((index, harness) in Harness.entries.withIndex()) {
            val installed = harness.packages(workspace).isEmpty()
            val title = harness.title
            val state = if (installed) "Installed" else "Not installed"
            val tile = if (stacked) choices.add(row(), if (index == 0) 0 else 8)
                else choices.add(column(), weight = 1f, start = if (index == 0) 0 else 8)
            tile.apply {
                gravity = Gravity.CENTER
                background = shape(panel, 14, stroke)
                setPadding(dp(6), dp(14), dp(6), dp(12))
                val glyph = if (installed) R.drawable.ic_check else R.drawable.ic_download
                val color = if (installed) ink else muted
                if (stacked) {
                    add(icon(harness.logo, 28), start = 10)
                    add(label(title), weight = 1f, start = 14)
                    add(icon(glyph, 18, color), start = 6)
                } else {
                    add(FrameLayout(activity)).apply {
                        addView(icon(harness.logo, 30), FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
                        addView(icon(glyph, 14, color), FrameLayout.LayoutParams(dp(14), dp(14), Gravity.END))
                    }
                    add(label(title, 14), 10).gravity = Gravity.CENTER
                }
                control("$title, $state", radius = 14) { manage(harness, ready) }
            }
        }
    }

    private fun manage(harness: Harness, ready: Boolean) = with(harness) {
        sheet(title, logo) { dialog ->
            fun action(job: Job, label: String, icon: Int, primary: Boolean = true) {
                button(label, icon, ready && sessions.canStart(job), primary) {
                    dialog.dismiss()
                    launch(job, "")
                }
            }
            val installed = distribution.installed(workspace)
            val node = needsNode(workspace)
            if (!installed || node) {
                val size = (if (installed) 0 else sizeMB) + (if (node) 57 else 0)
                note("Version $version · ARM64 · $size MB")
                if (node) note("Includes Node.js, shared by Claude Code and Antigravity.")
                if (harness == Harness.CODEX) note("Also installs Python, Git and venv if needed.")
                when {
                    !ready -> note("Set up Ubuntu on Host first.")
                    sessions.running -> note(if (installed) "Stop T3 on Host to install Node.js or uninstall $title."
                        else "Stop the server on Host before installing.")
                    sessions.busy -> note("Wait for the current task to finish.")
                }
                action(install, if (installed) "Install Node.js" else "Install $title", R.drawable.ic_download)
            } else {
                note("Installed · $version")
                when {
                    sessions.busy -> note("Wait for the current task to finish.")
                    login.requiresOnline && !T3Server.distribution.installed(workspace) -> note("Install T3 on Host first.")
                    login.requiresOnline && sessions.server?.online != true -> note("Start the server on Host to manage this account.")
                    harness == Harness.CODEX && !Codex.hasCatalog(workspace) ->
                        note("After sign-in, refresh providers in T3 and restart the server to enable direct tools and web search.")
                    harness == Harness.ANTIGRAVITY ->
                        note("Sign-in enables the default Antigravity provider in T3. It uses a separate Google login from the terminal.")
                    harness == Harness.CLAUDE -> note("Use your Claude subscription. For other sign-in methods, open Providers in T3.")
                }
                val signIn = when (harness) {
                    Harness.CODEX -> "Sign in with device code"
                    Harness.CLAUDE -> "Sign in with Claude"
                    Harness.ANTIGRAVITY -> "Sign in with Google"
                }
                action(login, signIn, R.drawable.ic_key)
                action(check, "Check sign-in", R.drawable.ic_refresh, primary = false)
            }
            if (installed) {
                val stacked = resources.configuration.let { it.screenWidthDp / it.fontScale < 360 }
                val actions = add(if (stacked) column() else row())
                fun option(job: Job, label: String, icon: Int) {
                    val slot = if (stacked) actions else actions.add(column(), weight = 1f, start = if (actions.childCount == 0) 0 else 10)
                    val available = job == uninstall || (ready && !node)
                    slot.button(label, icon, available && sessions.canStart(job), primary = false) {
                        confirm(harness, job, label, icon)
                    }
                }
                option(signOut, "Sign out", R.drawable.ic_sign_out)
                option(uninstall, "Uninstall", R.drawable.ic_trash)
                if (!node && sessions.running && !sessions.busy) {
                    note(if (signOut.requiresStoppedServer) "Stop T3 on Host to sign out or uninstall."
                        else "Stop T3 on Host to uninstall.")
                }
            }
        }
    }

    private fun confirm(harness: Harness, job: Job, label: String, icon: Int) {
        sheet("${job.title}?", harness.logo) { dialog ->
            when {
                job == harness.uninstall -> {
                    note("Remove the ${harness.title} CLI from Shellcase. Keep projects, settings, shared tools and saved sign-ins.")
                    note("To remove the saved sign-in too, cancel and sign out first.")
                }
                harness == Harness.CODEX -> note("Remove the Codex CLI sign-in from Shellcase. Your projects and the CLI stay on this phone.")
                else -> {
                    note("T3 will stop sessions using this sign-in and sign out the default ${harness.title} provider. Projects and history are kept.")
                    if (harness == Harness.ANTIGRAVITY) note("The separate agy terminal login is unchanged.")
                }
            }
            button(label, icon, sessions.canStart(job)) {
                dialog.dismiss()
                launch(job, "")
            }
            button("Cancel", primary = false) { dialog.dismiss() }
        }
    }
}
