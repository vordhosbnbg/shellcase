package com.vordhosbn.shellcase.cellular

import com.vordhosbn.shellcase.runtime.RadioAccess
import com.vordhosbn.shellcase.runtime.RadioError
import com.vordhosbn.shellcase.runtime.RadioRequest
import org.json.JSONArray
import org.json.JSONObject

internal enum class CellAction(val command: String) {
    SETTINGS("settings"), BOTH("test both"), MOBILE("test cellular"), WIFI("test wifi")
}

internal typealias CellRequest = RadioRequest<CellAction>

internal data class TestResult(
    val network: String, val state: String, val dnsMs: Long? = null, val httpsMs: Long? = null
) {
    fun json() = JSONObject().put("network", network).put("status", state)
        .put("dns_ms", dnsMs).put("https_ms", httpsMs)
}

internal data class CellTest(
    val request: CellRequest, val state: String, val results: List<TestResult> = emptyList()
) {
    fun json() = JSONObject().put("target", request.action.command.removePrefix("test ")).put("state", state)
        .put("results", JSONArray(results.map { it.json() }))
}

internal class CellAccess(now: () -> Long) : RadioAccess<CellAction>("Cellular", now) {
    @Volatile var sims: Any? = null
        private set
    private var test: CellTest? = null

    @Synchronized fun shareSims(enabled: Boolean) {
        if (enabled) {
            requireSession()
            if (sims == null) sims = Any()
        } else sims = null
    }

    @Synchronized override fun disable() {
        sims = null
        test = null
        super.disable()
    }

    @Synchronized fun testStatus(): CellTest? {
        val current = test ?: return null
        if (current.state == "pending" && pending() !== current.request) test = current.copy(state = "expired")
        return test
    }

    @Synchronized fun request(action: CellAction): CellRequest {
        if (test?.state == "running") throw RadioError("A connection test is running.")
        val request = queue(action)
        if (action != CellAction.SETTINGS) test = CellTest(request, "pending")
        return request
    }

    @Synchronized fun decide(request: CellRequest, accepted: Boolean): Boolean {
        if (!consume(request)) return false
        if (request.action != CellAction.SETTINGS) {
            test = CellTest(request, if (accepted) "running" else "declined")
        }
        return true
    }

    @Synchronized fun finish(request: CellRequest, results: List<TestResult>) {
        if (test?.request === request && test?.state == "running") test = CellTest(request, "complete", results)
    }
}
