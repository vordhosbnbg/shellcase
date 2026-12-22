package com.vordhosbn.shellcase

import com.vordhosbn.shellcase.harnesses.codex.Codex
import com.vordhosbn.shellcase.runtime.CortexRuntime
import com.vordhosbn.shellcase.runtime.GuestCommand
import com.vordhosbn.shellcase.runtime.PackageInstaller
import com.vordhosbn.shellcase.runtime.ToolPackage
import com.vordhosbn.shellcase.server.BackgroundActivity
import com.vordhosbn.shellcase.server.ConnectStatus
import com.vordhosbn.shellcase.server.ConnectTrace
import com.vordhosbn.shellcase.server.T3Server

/** Runs on the service worker thread. This is where the runtime and installed tools meet. */
class HostRunner(private val runtime: CortexRuntime) {
    private val installer = PackageInstaller(runtime.workspace)
    @Volatile private var trace: ConnectTrace? = null

    internal fun connectStatus(session: Session): ConnectStatus? =
        if (session.exitCode == 0) ConnectStatus.parse(session.output, trace) else null

    fun run(session: Session, input: String, started: () -> Unit): String {
        val job = session.job
        val report: (String) -> Unit = { if (!session.cancelled) session.status = it }
        if (!session.uninstalling) runtime.prepare(job == Job.SETUP, Codex.scripts + "provider.mjs", report)
        if (session.cancelled) return "Stopped"

        fun execute(command: GuestCommand, checkingPackage: Boolean = false): Int {
            if (session.cancelled) return -1
            if (job == Job.SERVE) report("Starting")
            else if (!checkingPackage) report("Running")
            return session.run({ runtime.open(command) }, started)
        }

        fun install(tool: ToolPackage) =
            installer.install(tool, report, { session.cancelled }) { execute(it, checkingPackage = true) }

        val code = when (job) {
            Job.SETUP -> return "Ubuntu is ready"
            Job.T3 -> install(T3Server.distribution).also { result ->
                if (result == 0 && !session.cancelled) BackgroundActivity.initialize(runtime.workspace)
            }
            Job.CODEX, Job.CLAUDE, Job.ANTIGRAVITY -> {
                val harness = checkNotNull(session.harness)
                for (tool in harness.packages(runtime.workspace)) {
                    if (session.cancelled) break
                    val result = install(tool)
                    if (result != 0) return exitStatus(job, result)
                }
                0
            }
            Job.CODEX_UNINSTALL, Job.CLAUDE_UNINSTALL, Job.ANTIGRAVITY_UNINSTALL -> {
                val harness = checkNotNull(session.harness)
                report("Uninstalling ${harness.title}…")
                installer.uninstall(harness.distribution)
                return "${harness.title} uninstalled"
            }
            Job.CLAUDE_LOGIN, Job.ANTIGRAVITY_LOGIN, Job.CLAUDE_CHECK, Job.ANTIGRAVITY_CHECK,
            Job.CLAUDE_SIGN_OUT, Job.ANTIGRAVITY_SIGN_OUT -> {
                val harness = checkNotNull(session.harness)
                val operation = when (job) {
                    harness.login -> "provider-login"
                    harness.signOut -> "provider-logout"
                    else -> "provider-check"
                }
                execute(GuestCommand(operation, harness.distribution.name, T3Server.PORT.toString()))
            }
            Job.SERVE -> {
                T3Server.checkPort()
                trace = ConnectTrace(runtime.workspace.toolHome("t3").resolve("userdata/logs/server.trace.ndjson"))
                try {
                    execute(T3Server.serve)
                } finally {
                    trace = null
                }
            }
            Job.PAIR -> execute(T3Server.pair(input))
            Job.LINK -> execute(T3Server.link)
            Job.STATUS -> execute(T3Server.status)
            Job.LOGOUT -> execute(T3Server.logout)
            Job.LOGIN -> execute(Codex.login)
            Job.CHECK -> execute(Codex.checkLogin)
            Job.CODEX_SIGN_OUT -> execute(Codex.signOut)
            Job.RUN -> execute(GuestCommand("run", input))
        }
        return exitStatus(job, code)
    }

    private fun exitStatus(job: Job, code: Int): String {
        return when {
            code == -6 || code == 134 -> "Process aborted (SIGABRT)"
            code == -11 || code == 139 -> "Process crashed (SIGSEGV)"
            code < 0 -> "Stopped by signal ${-code}"
            code != 0 -> "Exited with code $code"
            job == Job.SERVE -> "Stopped"
            else -> "Completed"
        }
    }
}
