package app.tapagent.net

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class DecisionClientRedTeamTest {
    @Test fun cancellingCompleteUnblocksPromptlyWhenServerStallsMidStream() = runBlocking<Unit> {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val progressed = CountDownLatch(1)
        val release = CountDownLatch(1)
        thread(isDaemon = true, name = "stalled-sse-stub") {
            try {
                server.accept().use { sock ->
                    val input = sock.getInputStream()
                    val headerEnd = byteArrayOf(13, 10, 13, 10)
                    var matched = 0
                    while (matched < 4) {
                        val b = input.read()
                        if (b < 0) break
                        val v = b.toByte()
                        matched = if (v == headerEnd[matched]) matched + 1 else if (v == headerEnd[0]) 1 else 0
                    }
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
                    // Akışı kapatmadan askıda bırak: sunucu bir daha veri göndermiyor.
                    release.await(15, TimeUnit.SECONDS)
                }
            } catch (_: Throwable) {
                // İstemci bağlantıyı iptal ederse buraya düşer.
            }
        }
        try {
            val http = OkHttpClient.Builder().connectTimeout(2, TimeUnit.SECONDS).build()
            val client = DecisionClient(
                baseUrl = "http://127.0.0.1:${server.localPort}/v1",
                apiKey = "test-key",
                model = "test-model",
                http = http,
                timeoutMs = 4_000,
                onFirstToken = { progressed.countDown() }
            )
            // Bağımsız kapsam: alt görevin hatası runBlocking ebeveynini iptal edip asıl iddiayı gölgelemesin.
            val scope = CoroutineScope(Dispatchers.Default)
            var jobFailure: Throwable? = null
            val job = scope.launch {
                client.complete(JSONArray().put(DecisionProtocol.userMessage("merhaba")), JSONArray())
            }
            job.invokeOnCompletion { jobFailure = it }
            assertTrue("akışın ilk parçası 3 sn içinde işlenmedi", progressed.await(3, TimeUnit.SECONDS))
            // İlk parça işlendi; istemci artık sonraki satırı okumak için sokette bloklu.
            Thread.sleep(200)
            val cancelAt = System.nanoTime()
            job.cancelAndJoin()
            val elapsedMs = (System.nanoTime() - cancelAt) / 1_000_000
            release.countDown()
            assertTrue(
                "cancelAndJoin ${elapsedMs}ms sürdü; OkHttp çağrısı iptal edilmediği için okuma zaman aşımı " +
                    "(4000ms) bekleniyor" +
                    (jobFailure?.let { "; görev sonucu: ${it.javaClass.simpleName}: ${it.message}" } ?: ""),
                elapsedMs < 1_500
            )
        } finally {
            release.countDown()
            server.close()
        }
    }
}
