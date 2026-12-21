package com.vordhosbn.shellcase.tools

import android.content.Context
import android.net.ConnectivityManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.vordhosbn.shellcase.Job
import com.vordhosbn.shellcase.Session
import com.vordhosbn.shellcase.runtime.CortexRuntime
import kotlin.concurrent.thread

/** Activity-scoped work, separate from T3, the command history and account sign-in sessions. */
internal class UbuntuMonitor(context: Context) {
    data class Interface(val name: String, val addresses: List<String>, val active: Boolean)
    data class State(
        val info: UbuntuInfo? = null,
        val checking: Boolean = false,
        val error: String? = null,
        val networks: List<Interface>? = null,
        val storage: UbuntuStorage? = null,
        val measuring: Boolean = false
    )

    private val runtime = CortexRuntime(context.applicationContext)
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var probe: Session? = null
    private var scan: Thread? = null
    private var measuredAt = 0L
    var state = State()
        private set

    fun refresh(forceStorage: Boolean = false) {
        checkGuest(false)
        if (scan != null || (!forceStorage && state.storage != null &&
                SystemClock.elapsedRealtime() - measuredAt < 300_000)) return
        state = state.copy(measuring = true)
        scan = thread(name = "Ubuntu storage") {
            val worker = Thread.currentThread()
            val usage = try {
                UbuntuStorage.measure(runtime.workspace)
            } catch (_: Exception) {
                null
            }
            main.post {
                if (scan !== worker) return@post
                scan = null
                measuredAt = SystemClock.elapsedRealtime()
                state = state.copy(storage = usage, measuring = false)
            }
        }
    }

    // A snapshot on page entry and manual refresh avoids persistent network callbacks.
    @Suppress("DEPRECATION")
    private fun interfaces(): List<Interface> {
        val active = connectivity.activeNetwork
        return connectivity.allNetworks.mapNotNull { network ->
            val link = connectivity.getLinkProperties(network) ?: return@mapNotNull null
            val name = link.interfaceName ?: return@mapNotNull null
            Interface(name, link.linkAddresses.mapNotNull { it.address.hostAddress }, active == network)
        }.sortedByDescending { it.active }
    }

    fun checkGuest(diagnostics: Boolean) {
        if (probe != null) return
        // Use Session's cancellation and bounded output without replacing the user's current task.
        val session = Session(Job.RUN)
        probe = session
        state = state.copy(checking = true, error = null)
        val timeout = Runnable {
            if (probe === session) {
                session.stop()
                probe = null
                state = state.copy(checking = false, error = "Check timed out. Refresh to try again.")
            }
        }
        main.postDelayed(timeout, 15_000)
        thread(name = "Ubuntu status") {
            val networks = runCatching { interfaces() }.getOrNull()
            val info = try {
                val code = session.run({ runtime.inspectUbuntu(diagnostics) }) {}
                if (code == 0) UbuntuInfo.parse(session.output) else null
            } catch (_: Exception) {
                null
            }
            main.removeCallbacks(timeout)
            main.post {
                if (probe !== session) return@post
                probe = null
                val error = if (info == null) "Could not start Ubuntu Bash. Check setup on Host and retry." else null
                state = state.copy(info = info, checking = false, error = error, networks = networks)
            }
        }
    }

    fun stop() {
        probe?.stop()
        probe = null
        scan?.interrupt()
        scan = null
        state = state.copy(checking = false, measuring = false)
    }
}
