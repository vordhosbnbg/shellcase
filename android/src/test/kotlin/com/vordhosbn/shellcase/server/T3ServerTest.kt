package com.vordhosbn.shellcase.server

import com.vordhosbn.shellcase.server.T3Server.Health.*
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class T3ServerTest {
    private fun probe(code: Int, body: String) = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
        server.soTimeout = 3_000
        val request = CompletableFuture.supplyAsync {
            server.accept().use { socket ->
                socket.soTimeout = 3_000
                val input = socket.getInputStream().bufferedReader()
                val line = input.readLine()
                while (!input.readLine().isNullOrEmpty()) Unit
                val headers = "HTTP/1.1 $code Test\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n"
                socket.getOutputStream().write((headers + body).toByteArray())
                line
            }
        }
        val health = T3Server.probe("http://127.0.0.1:${server.localPort}")
        assertEquals("GET /.well-known/t3/environment HTTP/1.1", request.get(3, TimeUnit.SECONDS))
        health
    }

    @Test fun onlyAReadyLocalDescriptorIsOnline() {
        assertEquals(INITIALIZING, probe(503, ""))
        assertEquals(UNREACHABLE, probe(200, "{"))
        assertEquals(UNREACHABLE, probe(200, "{}"))
        assertEquals(ONLINE, probe(200, """{"environmentId":"test"}"""))
    }
}
