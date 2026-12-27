package app.tapagent.net

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** DecisionClient geçici hata yeniden denemesi: ağ hatası ve HTTP 5xx/429'da 1 deneme, 4xx/ilk token sonrası asla. */
class DecisionClientRetryTest {
    private class StubServer(private val responses: List<(Socket) -> Unit>) : AutoCloseable {
        private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val requests = AtomicInteger(0)
        val port: Int get() = server.localPort

        init {
            thread(isDaemon = true, name = "decision-retry-stub") {
                try {
                    while (!server.isClosed) {
                        val sock = server.accept()
                        val index = requests.getAndIncrement()
                        try {
                            sock.use { s ->
                                readHeaders(s)
                                val respond = responses.getOrElse(index) { responses.last() }
                                respond(s)
                            }
                        } catch (_: Throwable) {
                        }
                    }
                } catch (_: Throwable) {
                }
            }
        }

        private fun readHeaders(sock: Socket) {
            val input = sock.getInputStream()
            val end = byteArrayOf(13, 10, 13, 10)
            var matched = 0
            while (matched < 4) {
                val b = input.read()
                if (b < 0) break
                val v = b.toByte()
                matched = if (v == end[matched]) matched + 1 else if (v == end[0]) 1 else 0
            }
        }

        override fun close() {
            try {
                server.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun respondSse(content: String): (Socket) -> Unit = { sock ->
        val out = sock.getOutputStream()
        out.write(
            ("HTTP/1.1 200 OK\r\n" +
                "Content-Type: text/event-stream\r\n" +
                "Connection: close\r\n\r\n").toByteArray()
        )
        out.write(("data: {\"choices\":[{\"delta\":{\"content\":\"$content\"}}]}\n\n").toByteArray())
        out.write("data: [DONE]\n\n".toByteArray())
        out.flush()
    }

    private fun respondHttp(status: Int, body: String): (Socket) -> Unit = { sock ->
        val out: OutputStream = sock.getOutputStream()
        val bytes = body.toByteArray()
        out.write(
            ("HTTP/1.1 $status ERROR\r\n" +
                "Content-Type: application/json\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                "Connection: close\r\n\r\n").toByteArray()
        )
        out.write(bytes)
        out.flush()
    }

    private fun dropBeforeResponse(): (Socket) -> Unit = { sock ->
        sock.setSoLinger(true, 0)
    }

    private fun resetAfterFirstDelta(): (Socket) -> Unit = { sock ->
        val out = sock.getOutputStream()
        out.write(
            ("HTTP/1.1 200 OK\r\n" +
                "Content-Type: text/event-stream\r\n" +
                "Transfer-Encoding: chunked\r\n" +
                "Connection: keep-alive\r\n\r\n").toByteArray()
        )
        val chunk = "data: {\"choices\":[{\"delta\":{\"content\":\"a\"}}]}\n\n".toByteArray()
        out.write("${Integer.toHexString(chunk.size)}\r\n".toByteArray())
        out.write(chunk)
        out.write("\r\n".toByteArray())
        out.flush()
        Thread.sleep(150)
        sock.setSoLinger(true, 0)
    }

    private fun client(port: Int, onFirstToken: () -> Unit = {}): DecisionClient = DecisionClient(
        baseUrl = "http://127.0.0.1:$port/v1",
        apiKey = "test-key",
        model = "test-model",
        http = OkHttpClient.Builder().connectTimeout(2, TimeUnit.SECONDS).build(),
        timeoutMs = 4_000,
        onFirstToken = onFirstToken,
        retryDelayMs = 10
    )

    private fun messages() = JSONArray().put(DecisionProtocol.userMessage("merhaba"))

    @Test fun retriesOnceAfterHttp503AndSucceeds() = runBlocking<Unit> {
        StubServer(listOf(respondHttp(503, """{"error":{"message":"meşgul"}}"""), respondSse("tamam"))).use { stub ->
            var tokens = 0
            val decision = client(stub.port) { tokens++ }.complete(messages(), JSONArray())
            assertEquals("tamam", decision.content)
            assertEquals(2, stub.requests.get())
            assertEquals(1, tokens)
        }
    }

    @Test fun retriesOnceAfterNetworkDropBeforeResponse() = runBlocking<Unit> {
        StubServer(listOf(dropBeforeResponse(), respondSse("ikinci"))).use { stub ->
            val decision = client(stub.port).complete(messages(), JSONArray())
            assertEquals("ikinci", decision.content)
            assertEquals(2, stub.requests.get())
        }
    }

    @Test fun doesNotRetryHttp400() = runBlocking<Unit> {
        StubServer(listOf(respondHttp(400, """{"error":{"message":"geçersiz istek"}}"""))).use { stub ->
            try {
                client(stub.port).complete(messages(), JSONArray())
                fail("HTTP 400 hata fırlatmalıydı")
            } catch (e: DecisionException) {
                assertTrue(e.message!!.startsWith("HTTP 400"))
            }
            assertEquals(1, stub.requests.get())
        }
    }

    @Test fun doesNotRetryAfterFirstTokenArrived() = runBlocking<Unit> {
        StubServer(listOf(resetAfterFirstDelta(), respondSse("olmamalı"))).use { stub ->
            var tokens = 0
            try {
                client(stub.port) { tokens++ }.complete(messages(), JSONArray())
                fail("ilk token sonrası kopan akış hata vermeliydi")
            } catch (e: DecisionException) {
                assertTrue("beklenen ağ hatası: ${e.message}", e.message!!.startsWith("Ağ hatası:"))
            }
            assertEquals(1, tokens)
            assertEquals(1, stub.requests.get())
        }
    }

    @Test fun retriesAtMostOnceForRepeated503() = runBlocking<Unit> {
        StubServer(
            listOf(
                respondHttp(503, """{"error":{"message":"meşgul"}}"""),
                respondHttp(503, """{"error":{"message":"meşgul"}}""")
            )
        ).use { stub ->
            try {
                client(stub.port).complete(messages(), JSONArray())
                fail("iki 503'den sonra hata fırlatmalıydı")
            } catch (e: DecisionException) {
                assertTrue(e.message!!.startsWith("HTTP 503"))
            }
            assertEquals(2, stub.requests.get())
        }
    }
}
