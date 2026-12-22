package com.vordhosbn.shellcase

import com.vordhosbn.shellcase.harnesses.Harness
import com.vordhosbn.shellcase.runtime.GuestProcess
import com.vordhosbn.shellcase.server.Connect
import com.vordhosbn.shellcase.server.DirectSharing
import com.vordhosbn.shellcase.server.T3Server

/** Stable service intent names. Guest commands are selected only by HostRunner. */
enum class Job(
    val title: String,
    val requiresStoppedServer: Boolean = false,
    val requiresOnline: Boolean = false,
    val providerLogin: Boolean = false
) {
    SETUP("Set up Ubuntu", true),
    T3("Install T3", true),
    CODEX("Install Codex", true),
    CLAUDE("Install Claude Code", true),
    ANTIGRAVITY("Install Antigravity", true),
    SERVE("Start T3", true),
    PAIR("Direct pairing", requiresOnline = true),
    LINK("T3 Connect"),
    STATUS("T3 Connect status"),
    LOGOUT("Disconnect T3 Connect"),
    LOGIN("Sign in to Codex"),
    CHECK("Codex account"),
    CODEX_SIGN_OUT("Sign out of Codex", requiresStoppedServer = true),
    CODEX_UNINSTALL("Uninstall Codex", requiresStoppedServer = true),
    CLAUDE_LOGIN("Sign in to Claude Code", requiresOnline = true, providerLogin = true),
    CLAUDE_CHECK("Claude Code account", requiresOnline = true),
    CLAUDE_SIGN_OUT("Sign out of Claude Code", requiresOnline = true),
    CLAUDE_UNINSTALL("Uninstall Claude Code", requiresStoppedServer = true),
    ANTIGRAVITY_LOGIN("Sign in to Antigravity", requiresOnline = true, providerLogin = true),
    ANTIGRAVITY_CHECK("Antigravity account", requiresOnline = true),
    ANTIGRAVITY_SIGN_OUT("Sign out of Antigravity", requiresOnline = true),
    ANTIGRAVITY_UNINSTALL("Uninstall Antigravity", requiresStoppedServer = true),
    RUN("Run command")
}

/** Owned by the main thread. A cold process always starts stopped. */
class HostSessions(private val stopHealthChecks: () -> Unit = {}) {
    var server: Session? = null
        private set
    var task: Session? = null
        private set
    internal val connect = Connect()
    // A read-only probe never replaces a command result, pairing token or login prompt.
    internal var check: Session? = null
        private set
    var restarting = false
        private set
    internal var sharing: DirectSharing? = null
    internal val pairingUrl get() = if (server?.online == true) {
        val access = sharing
        if (access == null) T3Server.ADDRESS else access.state.pairingUrl
    } else null
    val busy get() = task?.done == false
    val running get() = server?.done == false
    // Keep T3 alive while its provider is finishing a sign-out.
    val canStopAll get() = !busy || task?.canStop == true

    fun canStart(job: Job): Boolean = !busy && !restarting && !(running && job.requiresStoppedServer) &&
        (job != Job.STATUS || check == null) &&
        (!job.requiresOnline || server?.online == true) && (job != Job.PAIR || pairingUrl != null)

    fun start(job: Job, input: String = ""): Session? {
        if (!canStart(job)) return null
        // The network may have changed between the tap and delivery of the service intent.
        if (job == Job.PAIR && input != pairingUrl) return null
        val session = Session(job)
        if (job == Job.STATUS) check = session
        else {
            cancelCheck()
            if (job == Job.SERVE) {
                server = session
                connect.serverChanged()
            } else task = session
        }
        return session
    }

    internal fun cancelCheck() {
        check?.stop()
        check = null
    }

    fun requestRestart(): Boolean {
        if (!running || busy || restarting || server?.canStop != true) return false
        restarting = true
        stopServer()
        return true
    }

    /** A restart can only follow the exit of the original server process. */
    fun serverExited(session: Session): Boolean {
        if (server !== session || !session.done) return false
        stopHealthChecks()
        cancelCheck()
        connect.serverChanged()
        val restart = restarting
        restarting = false
        return restart
    }

    fun clear(session: Session) {
        if (!session.done) return
        session.clearOutput()
        // An older result's expiry timer must never clear a newer task.
        if (task === session) task = null
    }

    internal fun discardPairing() {
        val pairing = task?.takeIf { it.job == Job.PAIR } ?: return
        if (pairing.done) clear(pairing) else pairing.stop()
    }

    fun stopServer() {
        stopHealthChecks()
        cancelCheck()
        sharing?.stop()
        server?.stop()
    }

    fun stopAll() {
        restarting = false
        task?.stop()
        stopServer()
    }
}

/** Process-local only. PTY output can include pairing links and device codes. */
class Session(val job: Job) {
    val harness = Harness.forJob(job)
    val uninstalling = job == harness?.uninstall
    @Volatile var status = "Starting…"
        internal set
    @Volatile var output = ""
        private set
    @Volatile var done = false
        private set
    @Volatile var cancelled = false
        private set
    @Volatile var online = false
        private set
    @Volatile var exitCode: Int? = null
        private set
    @Volatile private var process: GuestProcess? = null
    // Closing a client cannot roll back a provider logout or a package removal.
    @Volatile private var protectedTask = job == Job.SETUP || job == Job.LOGOUT || uninstalling || job == harness?.signOut

    val canStop get() = !done && !cancelled && !protectedTask
    val active get() = !cancelled && process != null
    val acceptsInput get() = active && (job == Job.RUN || job == Job.LINK || job.providerLogin)

    @Synchronized
    fun stop() {
        if (!canStop) return
        cancelled = true
        online = false
        status = "Stopping…"
        process?.stop()
    }

    fun send(text: String) {
        if (acceptsInput) process?.sendLine(text)
    }

    fun run(open: () -> GuestProcess, started: () -> Unit): Int {
        synchronized(this) {
            if (cancelled) return -1
            // The Codex check can start dpkg as soon as the PTY opens. Protect it before launch.
            if (job == Job.CODEX) protectedTask = true
        }
        val command = open()
        try {
            val stoppedDuringLaunch = synchronized(this) {
                process = command
                cancelled
            }
            if (stoppedDuringLaunch) command.stop() else started()
            return command.drain { text ->
                // The server banner can contain a private pairing link.
                if (job != Job.SERVE) output = (output + text).takeLast(12000)
            }.also { exitCode = it }
        } finally {
            process = null
        }
    }

    fun updateHealth(health: T3Server.Health) {
        if (job != Job.SERVE || !active) return
        online = health == T3Server.Health.ONLINE
        status = health.label
    }

    fun finish(result: String) {
        status = if (cancelled) "Stopped" else result
        online = false
        done = true
    }

    internal fun clearOutput() { output = "" }
}
