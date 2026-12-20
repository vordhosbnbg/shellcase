package com.vordhosbn.shellcase.server

import com.vordhosbn.shellcase.runtime.GuestCommand
import com.vordhosbn.shellcase.runtime.ToolPackage
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URL

object T3Server {
    const val VERSION = "0.1.16"
    const val PORT = 39853
    const val ADDRESS = "http://127.0.0.1:$PORT"
    private const val DIRECTORY = "t3-$VERSION-linux-arm64"
    val distribution = ToolPackage(
        name = "t3",
        url = "https://github.com/pingdotgg/t3code/releases/download/v$VERSION/$DIRECTORY.tar.gz",
        sha256 = "44663d582c950774ef9fb1507349d96102dd3e71f5b728a88e20acf67b447c04",
        archiveRoot = DIRECTORY,
        executable = "t3"
    )
    val serve = GuestCommand("serve", PORT.toString())
    fun pair(baseUrl: String) = GuestCommand("pair", baseUrl)
    val link = GuestCommand("link")
    val status = GuestCommand("status")
    val logout = GuestCommand("logout")

    fun checkPort() {
        ServerSocket().use { it.bind(InetSocketAddress("127.0.0.1", PORT)) }
    }

    enum class Health(val label: String) {
        STARTING("Starting"), INITIALIZING("Initializing"), ONLINE("Online"), UNREACHABLE("No response")
    }

    /** The local descriptor only indicates server readiness. Connect has a separate status command. */
    fun monitor(active: () -> Boolean, changed: (Health) -> Unit) {
        var attempts = 0
        var previous: Health? = null
        while (active()) {
            val health = probe(++attempts)
            if (health != previous) changed(health)
            previous = health
            Thread.sleep(if (health == Health.ONLINE) 5000 else 1500)
        }
    }

    private fun probe(attempt: Int): Health {
        val connection = URL("$ADDRESS/.well-known/t3/environment").openConnection() as HttpURLConnection
        val unavailable = if (attempt < 10) Health.STARTING else Health.UNREACHABLE
        return try {
            connection.connectTimeout = 1500
            connection.readTimeout = 1500
            connection.instanceFollowRedirects = false
            when (connection.responseCode) {
                503 -> Health.INITIALIZING
                200 -> connection.inputStream.bufferedReader().use {
                    if (JSONObject(it.readText()).optString("environmentId").isNotBlank()) Health.ONLINE
                    else unavailable
                }
                else -> unavailable
            }
        } catch (_: Exception) {
            unavailable
        } finally {
            connection.disconnect()
        }
    }
}
