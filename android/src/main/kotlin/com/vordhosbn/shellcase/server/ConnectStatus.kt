package com.vordhosbn.shellcase.server

import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.net.URI

/** Only the fields needed by the host. The full response contains private account and relay data. */
internal data class ConnectStatus(
    val desired: Boolean,
    val authenticated: Boolean,
    val linked: Boolean,
    val revoked: Boolean,
    val reachable: Boolean?,
    val cause: String?,
    val connections: Int?,
    val protocol: String?,
    val limit: TunnelLimit?,
    val details: String
) {
    companion object {
        fun parse(output: String, trace: ConnectTrace? = null): ConnectStatus? = runCatching {
            val root = JSONObject(ConnectCli.plain(output).trim())
            val desired = root.getBoolean("desired")
            val authenticated = root.getBoolean("authenticated")
            val linked = root.getBoolean("linked")
            val revoked = root.getBoolean("revoked")
            val reach = root.optJSONObject("reachability")
            val reachable = when (reach?.optString("status")) {
                "reachable" -> true
                "unreachable" -> false
                else -> null
            }
            // Pending is not evidence of a quota error. Never attribute old errors to a working host.
            val limit = if (desired && authenticated && !revoked && reachable != true) {
                TunnelLimit.find(output) ?: trace?.limit()
            } else null
            val details = JSONObject()
            for (key in listOf("desired", "authenticated", "linked", "revoked", "linkMode", "publishAgentActivity")) {
                if (root.has(key)) details.put(key, root.get(key))
            }
            root.optJSONObject("relayClient")?.let { details.put("relayClient", it.optString("status")) }
            if (reach != null) {
                val safe = JSONObject()
                for (key in listOf("status", "checkedAt", "cause", "readyConnections", "protocol")) {
                    if (reach.has(key)) safe.put(key, reach.get(key))
                }
                details.put("reachability", safe)
            }
            if (limit != null) {
                details.put("error", "environment_link_limit_exceeded")
                limit.maximum?.let { details.put("maxTunnels", it) }
            }
            ConnectStatus(desired, authenticated, linked, revoked, reachable,
                reach?.optString("cause"), reach?.optInt("readyConnections", -1)?.takeIf { it >= 0 },
                reach?.optString("protocol")?.uppercase()?.takeIf { it == "QUIC" || it == "HTTP2" },
                limit, details.toString(2))
        }.getOrNull()
    }
}

internal data class TunnelLimit(val maximum: Int?) {
    companion object {
        private val marker = Regex(
            "environment_link_limit_exceeded|RelayEnvironmentLinkLimitExceededError|managed tunnel limit reached",
            RegexOption.IGNORE_CASE
        )
        private val count = Regex("""(?:maxTunnels["']?\s*[:=]\s*["']?|allows at most\s+)(\d+)\b""",
            RegexOption.IGNORE_CASE)

        fun find(text: String): TunnelLimit? {
            if (!marker.containsMatchIn(text)) return null
            val maximum = count.find(text.replace("\\\"", "\""))?.groupValues?.get(1)?.toIntOrNull()
            return TunnelLimit(maximum)
        }
    }
}

/** T3 can reject provisioning after the CLI has already saved the authorization. */
internal class ConnectTrace(private val file: File) {
    // Capture the offset immediately before starting T3. Never scan a previous server's failures.
    private val start = file.length()

    fun limit(): TunnelLimit? = runCatching {
        RandomAccessFile(file, "r").use { input ->
            val end = input.length()
            if (end <= start) return null
            val offset = maxOf(start, end - 512 * 1024)
            val bytes = ByteArray((end - offset).toInt())
            input.seek(offset)
            input.readFully(bytes)
            // Do not export trace lines. They can contain account and project data.
            var result: TunnelLimit? = null
            for (line in bytes.toString(Charsets.UTF_8).lineSequence()) {
                if (line.contains("T3 Connect desired link reconciled on startup")) result = null
                if (line.contains("T3 Connect", true) || line.contains("relay", true) ||
                    line.contains("environment_link_limit_exceeded")) {
                    TunnelLimit.find(line)?.let { result = it }
                }
            }
            result
        }
    }.getOrNull()
}

internal object ConnectCli {
    private val escapes = Regex("""\u001B\[[0-?]*[ -/]*[@-~]""")
    fun plain(output: String) = output.replace(escapes, "").replace("\r", "")

    data class Prompt(val url: String? = null, val code: String? = null, val install: Boolean = false)

    fun prompt(output: String): Prompt? {
        val text = plain(output)
        // The PTY may split either a URL or the device code across reads.
        val lines = text.substringBeforeLast('\n', "").lines().map { it.trim() }
        val url = lines.lastOrNull { it.startsWith("https://") }
        val code = lines.lastOrNull { it.startsWith("Code: ") }?.substringAfter("Code: ")?.trim()
        if (url != null && !code.isNullOrBlank() &&
            runCatching { URI(url).host != null }.getOrDefault(false)) return Prompt(url, code)
        if (text.substringAfterLast('\n').contains("Download and install version") &&
            !text.contains("Relay client ready") && !text.contains("setup cancelled")) return Prompt(install = true)
        return null
    }
}
