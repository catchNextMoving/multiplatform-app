package com.wcwdfu.cannect.core

import io.ktor.client.request.*
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import kotlinx.coroutines.runBlocking
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Uses the real Android OkHttp engine, since MockEngine cannot exercise HTTP follow-up logic. */
class AndroidMutationTransportTest {
    @Test
    fun jsonPostIsNotReplayedWhenServerReturns503WithImmediateRetryAfter() = runBlocking {
        RetryAfterServer().use { server ->
            val client = platformHttpClient()
            try {
                val response = client.post(server.url) {
                    contentType(ContentType.Application.Json)
                    setBody("""{"title":"must only be sent once"}""")
                }
                assertEquals(HttpStatusCode.ServiceUnavailable, response.status)
                response.bodyAsText()
                assertEquals(1, server.requests.get())
            } finally { client.close() }
        }
    }

    @Test
    fun deletionProofBodyIsNotReplayedWhenServerReturns503WithImmediateRetryAfter() = runBlocking {
        RetryAfterServer().use { server ->
            val client = platformHttpClient()
            try {
                val response = client.delete(server.url) {
                    contentType(ContentType.Application.Json)
                    setBody("""{"confirmation":"DELETE_MY_ACCOUNT","code":"one-use-proof"}""")
                }
                assertEquals(HttpStatusCode.ServiceUnavailable, response.status)
                response.bodyAsText()
                assertEquals(1, server.requests.get())
            } finally { client.close() }
        }
    }

    @Test
    fun readRequestStillExercisesOkHttp503FollowUpSoTheFixtureDetectsRetries() = runBlocking {
        RetryAfterServer().use { server ->
            val client = platformHttpClient()
            try {
                val response = client.get(server.url)
                assertEquals(HttpStatusCode.ServiceUnavailable, response.status)
                response.bodyAsText()
                assertEquals(2, server.requests.get())
            } finally { client.close() }
        }
    }

    @Test
    fun getRecoversWhenAReusedSocketDropsTheResponse() = runBlocking {
        DroppedResponseServer().use { server ->
            val client = platformHttpClient()
            try {
                assertEquals("{}", client.get(server.url).bodyAsText())
                assertEquals("{}", client.get(server.url).bodyAsText())
                assertEquals(3, server.requests.get(), "Warm-up, interrupted GET, and recovered GET must reach the server")
            } finally { client.close() }
        }
    }

    @Test
    fun transmittedPostIsNotReplayedAfterServerReadsBodyAndDropsResponse() = runBlocking {
        DroppedResponseServer().use { server ->
            val client = platformHttpClient()
            try {
                client.get(server.url).bodyAsText()
                assertFailsWith<Exception> {
                    client.post(server.url) {
                        contentType(ContentType.Application.Json)
                        setBody("""{"title":"server already received this post"}""")
                    }.bodyAsText()
                }
                assertEquals(2, server.requests.get(), "Only warm-up and one fully received POST are allowed")
            } finally { client.close() }
        }
    }

    @Test
    fun transmittedDeleteIsNotReplayedAfterServerReadsProofAndDropsResponse() = runBlocking {
        DroppedResponseServer().use { server ->
            val client = platformHttpClient()
            try {
                client.get(server.url).bodyAsText()
                assertFailsWith<Exception> {
                    client.delete(server.url) {
                        contentType(ContentType.Application.Json)
                        setBody("""{"confirmation":"DELETE_MY_ACCOUNT","code":"single-use-proof"}""")
                    }.bodyAsText()
                }
                assertEquals(2, server.requests.get(), "Only warm-up and one fully received DELETE are allowed")
            } finally { client.close() }
        }
    }
}

/** Warms the pool, consumes the next entire request, then closes without a response. */
private class DroppedResponseServer : Closeable {
    private val socket = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
    val requests = AtomicInteger()
    val url: String = "http://127.0.0.1:${socket.localPort}/api/v1/mutation"
    private val worker = thread(name = "cannect-dropped-response", isDaemon = true) {
        while (!socket.isClosed) {
            try {
                socket.accept().use { connection ->
                    connection.soTimeout = 5_000
                    val input = connection.getInputStream().bufferedReader(Charsets.US_ASCII)
                    while (true) {
                        val requestLine = input.readLine() ?: break
                        if (requestLine.isEmpty()) break
                        var contentLength = 0
                        while (true) {
                            val line = input.readLine() ?: break
                            if (line.isEmpty()) break
                            if (line.startsWith("Content-Length:", true)) contentLength = line.substringAfter(':').trim().toInt()
                        }
                        repeat(contentLength) { check(input.read() >= 0) }
                        val number = requests.incrementAndGet()
                        if (number == 2) break
                        connection.getOutputStream().apply {
                            write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 2\r\nConnection: keep-alive\r\n\r\n{}".toByteArray(Charsets.US_ASCII))
                            flush()
                        }
                    }
                }
            } catch (error: SocketException) { if (!socket.isClosed) throw error }
        }
    }
    override fun close() { socket.close(); worker.join(2_000) }
}

private class RetryAfterServer : Closeable {
    private val socket = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
    val requests = AtomicInteger()
    val url: String = "http://127.0.0.1:${socket.localPort}/api/v1/mutation"
    private val worker = thread(name = "cannect-retry-regression", isDaemon = true) {
        while (!socket.isClosed) {
            try {
                socket.accept().use { connection ->
                    connection.soTimeout = 5_000
                    val input = connection.getInputStream().bufferedReader(Charsets.US_ASCII)
                    val requestLine = input.readLine() ?: return@use
                    if (requestLine.isEmpty()) return@use
                    var contentLength = 0
                    while (true) {
                        val line = input.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Content-Length:", true)) contentLength = line.substringAfter(':').trim().toInt()
                    }
                    repeat(contentLength) { input.read() }
                    requests.incrementAndGet()
                    connection.getOutputStream().apply {
                        write("HTTP/1.1 503 Service Unavailable\r\nRetry-After: 0\r\nContent-Type: application/json\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}".toByteArray(Charsets.US_ASCII))
                        flush()
                    }
                }
            } catch (error: SocketException) { if (!socket.isClosed) throw error }
        }
    }
    override fun close() { socket.close(); worker.join(2_000) }
}
