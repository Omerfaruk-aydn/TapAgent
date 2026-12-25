package app.tapagent.net

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Red-team tur 3 (F12): DecisionClient'ın toplam süre bekçisi, iptal ve düz metin
 * hata zarfları gerçek soket üzerinden sınanır. Her stub tek bağlantı kabul eder
 * ve testin sonunda kapatılır; keyfi bekleme yoktur.
 */
private class OneShotHttpStub(
    name: String,
    private val handle: (out: OutputStream, requestHead: String) -> Unit
) : AutoCloseable {
    private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
    val port: Int = server.localPort

    init {
        thread(isDaemon = true, name = name) {
            try {
                server.accept().use { sock ->
                    val input = sock.getInputStream()
                    val head = StringBuilder()
                    val terminator = byteArrayOf(13, 10, 13, 10)
                    var matched = 0
                    while (matched < terminator.size) {
                        val b = input.read()
                        if (b < 0) break
                        head.append(b.toChar())
                        val v = b.toByte()
                        matched = when {
                            v == terminator[matched] -> matched + 1
                            v == terminator[0] -> 1
                            else -> 0
                        }
                    }
                    val out = sock.getOutputStream()
                    handle(out, head.toString())
                    out.flush()
                }
            } catch (_: Throwable) {
                // İstemci bağlantıyı kapatırsa ya da test stub'ı kapatırsa buraya düşer.
            }
        }
    }

    override fun close() {
        try {
            server.close()
        } catch (_: Throwable) {
        }
    }
}

private const val SSE_HEADERS_CLOSE =
    "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\n\r\n"

class DecisionClientRedTeam3Test {
    private fun sseBytes(vararg lines: String): ByteArray = lines.joinToString("").toByteArray()

    @Test fun plainStringErrorDeltaOverTheWireSurfacesAsDecisionException() = runBlocking<Unit> {
        val stub = OneShotHttpStub("sse-plain-error-rt3") { out, _ ->
            out.write(SSE_HEADERS_CLOSE.toByteArray())
            out.write(sseBytes("data: {\"choices\":[{\"delta\":{\"content\":\"a\"}}]}\n\n"))
            out.write(sseBytes("data: {\"error\":\"rate_limit_exceeded: slow down\"}\n\n"))
        }
        try {
            val http = OkHttpClient.Builder().connectTimeout(2, TimeUnit.SECONDS).build()
            val client = DecisionClient(
                baseUrl = "http://127.0.0.1:${stub.port}/v1",
                apiKey = "test-key",
                model = "test-model",
                http = http,
                timeoutMs = 4_000
            )
            val outcome = runCatching {
                client.complete(JSONArray().put(DecisionProtocol.userMessage("merhaba")), JSONArray())
            }
            val error = outcome.exceptionOrNull()
            assertTrue(
                "düz metin error zarfı DecisionException olarak yüzeye çıkmadı: sonuç=${outcome.getOrNull()}, hata=$error",
                error is DecisionException
            )
            assertTrue(
                "hata mesajı sunucunun nedenini içermiyordu: ${error?.message}",
                error?.message.orEmpty().contains("rate_limit_exceeded")
            )
        } finally {
            stub.close()
        }
    }

    @Test fun concurrentCompleteCallsKeepIndependentDeadlinesOnSharedWatchdog() = runBlocking<Unit> {
        val releaseSlow = CountDownLatch(1)
        val slow = OneShotHttpStub("hanging-sse-rt3") { out, _ ->
            out.write(
                ("HTTP/1.1 200 OK\r\n" +
                    "Content-Type: text/event-stream\r\n" +
                    "Transfer-Encoding: chunked\r\n" +
                    "Connection: keep-alive\r\n\r\n").toByteArray()
            )
            out.flush()
            releaseSlow.await(10, TimeUnit.SECONDS)
        }
        val fast = OneShotHttpStub("fast-sse-rt3") { out, _ ->
            out.write(SSE_HEADERS_CLOSE.toByteArray())
            out.write(sseBytes("data: {\"choices\":[{\"delta\":{\"content\":\"iyi\"}}]}\n\n"))
            out.write(sseBytes("data: [DONE]\n\n"))
        }
        try {
            val http = OkHttpClient.Builder().connectTimeout(2, TimeUnit.SECONDS).build()
            val slowClient = DecisionClient(
                baseUrl = "http://127.0.0.1:${slow.port}/v1",
                apiKey = "test-key",
                model = "test-model",
                http = http,
                timeoutMs = 600
            )
            val fastClient = DecisionClient(
                baseUrl = "http://127.0.0.1:${fast.port}/v1",
                apiKey = "test-key",
                model = "test-model",
                http = http,
                timeoutMs = 4_000
            )
            val scope = CoroutineScope(Dispatchers.Default)
            val slowJob = scope.async {
                runCatching { slowClient.complete(JSONArray().put(DecisionProtocol.userMessage("a")), JSONArray()) }
            }
            val fastJob = scope.async {
                runCatching { fastClient.complete(JSONArray().put(DecisionProtocol.userMessage("b")), JSONArray()) }
            }
            val fastResult = withTimeoutOrNull(3_000) { fastJob.await() }
            val slowResult = withTimeoutOrNull(3_000) { slowJob.await() }
            assertNotNull("hızlı çağrı 3 sn içinde tamamlanmadı; bekçi iş parçacığı kilitlenmiş olabilir", fastResult)
            assertEquals(
                "hızlı çağrı yavaş çağrının süre sınırından etkilendi: ${fastResult?.exceptionOrNull()}",
                "iyi",
                fastResult?.getOrNull()?.content
            )
            assertNotNull("yavaş çağrı 3 sn içinde bitmedi; timeoutMs=600 uygulanmadı", slowResult)
            assertTrue(
                "yavaş çağrı DecisionException vermeliydi: ${slowResult?.getOrNull()}",
                slowResult?.exceptionOrNull() is DecisionException
            )
        } finally {
            releaseSlow.countDown()
            slow.close()
            fast.close()
        }
    }

    @Test fun cancelledStreamDoesNotPoisonWatchdogForSubsequentCall() = runBlocking<Unit> {
        val release = CountDownLatch(1)
        val headersSent = CountDownLatch(1)
        val hanging = OneShotHttpStub("cancel-race-rt3") { out, _ ->
            out.write(
                ("HTTP/1.1 200 OK\r\n" +
                    "Content-Type: text/event-stream\r\n" +
                    "Transfer-Encoding: chunked\r\n" +
                    "Connection: keep-alive\r\n\r\n").toByteArray()
            )
            out.flush()
            headersSent.countDown()
            release.await(10, TimeUnit.SECONDS)
        }
        val fast = OneShotHttpStub("after-cancel-rt3") { out, _ ->
            out.write(SSE_HEADERS_CLOSE.toByteArray())
            out.write(sseBytes("data: {\"choices\":[{\"delta\":{\"content\":\"tamam\"}}]}\n\n"))
            out.write(sseBytes("data: [DONE]\n\n"))
        }
        try {
            val http = OkHttpClient.Builder().connectTimeout(2, TimeUnit.SECONDS).build()
            val hangingClient = DecisionClient(
                baseUrl = "http://127.0.0.1:${hanging.port}/v1",
                apiKey = "test-key",
                model = "test-model",
                http = http,
                timeoutMs = 5_000
            )
            val scope = CoroutineScope(Dispatchers.Default)
            val job = scope.launch {
                runCatching { hangingClient.complete(JSONArray().put(DecisionProtocol.userMessage("a")), JSONArray()) }
            }
            assertTrue("istek sunucuya ulaşmadı", headersSent.await(3, TimeUnit.SECONDS))
            val cancelAt = System.nanoTime()
            job.cancelAndJoin()
            val elapsedMs = (System.nanoTime() - cancelAt) / 1_000_000
            assertTrue("iptal ${elapsedMs}ms sürdü; soket okuması iptalle kesilmedi", elapsedMs < 1_500)

            val fastClient = DecisionClient(
                baseUrl = "http://127.0.0.1:${fast.port}/v1",
                apiKey = "test-key",
                model = "test-model",
                http = http,
                timeoutMs = 2_000
            )
            val next = withTimeoutOrNull(3_000) {
                runCatching {
                    fastClient.complete(JSONArray().put(DecisionProtocol.userMessage("b")), JSONArray())
                }.getOrNull()
            }
            assertNotNull("iptalden sonraki çağrı 3 sn içinde tamamlanmadı (bekçi iş parçacığı bozulmuş olabilir)", next)
            assertEquals("tamam", next?.content)
        } finally {
            release.countDown()
            hanging.close()
            fast.close()
        }
    }
}
