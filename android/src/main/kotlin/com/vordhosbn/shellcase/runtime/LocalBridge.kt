package com.vordhosbn.shellcase.runtime

import android.net.LocalServerSocket
import android.net.LocalSocket
import android.os.Process
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.Semaphore
import kotlin.concurrent.thread

/** Guest processes share our Android UID. Never accept connections from other apps. */
internal fun listenLocal(service: String, serve: (LocalSocket) -> Unit): String {
    val name = "shellcase-$service-${UUID.randomUUID()}"
    val server = LocalServerSocket(name)
    val slots = Semaphore(8)
    thread(name = "$service-accept", isDaemon = true) {
        server.use {
            while (true) {
                val client = try { server.accept() } catch (_: IOException) { break }
                if (runCatching { client.peerCredentials.uid }.getOrNull() != Process.myUid() || !slots.tryAcquire()) {
                    runCatching { client.close() }
                    continue
                }
                thread(name = "$service-client", isDaemon = true) {
                    try { client.use { serve(it) } } catch (_: IOException) {
                        // The guest exited or disconnected.
                    } finally { slots.release() }
                }
            }
        }
    }
    return name
}


internal fun InputStream.bridgeRequest(limit: Int = 128): List<String> {
    val request = StringBuilder()
    while (true) {
        val byte = read()
        if (byte == 10) return request.split(' ')
        require(byte in 32..126 && request.length < limit) { "Invalid request." }
        request.append(byte.toChar())
    }
}
