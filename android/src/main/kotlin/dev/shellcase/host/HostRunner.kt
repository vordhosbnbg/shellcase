package dev.shellcase.host

import dev.shellcase.host.harnesses.codex.Codex
import dev.shellcase.host.runtime.CortexRuntime
import dev.shellcase.host.runtime.GuestCommand
import dev.shellcase.host.runtime.PackageInstaller
import dev.shellcase.host.runtime.ToolPackage
import dev.shellcase.host.server.T3Server

/** Runs on the service worker thread. This is where the runtime and installed tools meet. */
class HostRunner(private val runtime: CortexRuntime) {
    private val installer = PackageInstaller(runtime.workspace)

    fun run(session: Session, input: String, started: () -> Unit): String {
        val job = session.job
        val report: (String) -> Unit = { if (!session.cancelled) session.status = it }
        runtime.prepare(job == Job.SETUP, Codex.scripts, report)
        if (session.cancelled) return "Stopped"

        fun execute(command: GuestCommand): Int {
            if (session.cancelled) return -1
            if (job == Job.SERVE) report("Starting")
            else if (job != Job.T3 && job != Job.CODEX) report("Running")
            return session.run({ runtime.open(command) }, started)
        }

        fun install(tool: ToolPackage) =
            installer.install(tool, report, { session.cancelled }, ::execute)

        val code = when (job) {
            Job.SETUP -> return "Ubuntu is ready"
            Job.T3 -> install(T3Server.distribution)
            Job.CODEX -> install(Codex.distribution)
            Job.SERVE -> {
                T3Server.checkPort()
                execute(T3Server.serve)
            }
            Job.PAIR -> execute(T3Server.pair)
            Job.LINK -> execute(T3Server.link)
            Job.STATUS -> execute(T3Server.status)
            Job.LOGOUT -> execute(T3Server.logout)
            Job.LOGIN -> execute(Codex.login)
            Job.CHECK -> execute(Codex.checkLogin)
            Job.RUN -> execute(GuestCommand("run", input))
        }
        return when {
            code == -6 || code == 134 -> "Process aborted (SIGABRT)"
            code == -11 || code == 139 -> "Process crashed (SIGSEGV)"
            code < 0 -> "Stopped by signal ${-code}"
            code != 0 -> "Exited with code $code"
            job == Job.SERVE -> "Stopped"
            job == Job.LINK -> "Linked · Start T3 to connect"
            else -> "Completed"
        }
    }
}
