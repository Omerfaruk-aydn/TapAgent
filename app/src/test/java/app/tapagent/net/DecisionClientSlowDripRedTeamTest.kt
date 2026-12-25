package app.tapagent.net

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class DecisionClientSlowDripRedTeamTest {
    @Test fun serverDrippingKeepAliveBytesStillHitsOverallTimeout() = runBlocking<Unit> {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val stop = CountDownLatch(1)
        thread(isDaemon = true, name = "slow-drip-sse-stub") {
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
                    fun sendChunk(text: String) {
                        val chunk = text.toByteArray()
                        out.write("${Integer.toHexString(chunk.size)}\r\n".toByteArray())
                        out.write(chunk)
                        out.write("\r\n".toByteArray())
                        out.flush()
                    }
                    // Her 100 ms'de bir SSE yorum satırı: okuma zaman aşımı (800 ms) hiç dolmaz.
                    sendChunk(": keepalive\n")
                    var ping = 0
                    while (!stop.await(100, TimeUnit.MILLISECONDS) && ping < 100) {
                        ping++
                        sendChunk(": keepalive $ping\n")
                    }
                }
            } catch (_: Throwable) {
                // İstemci bağlantıyı kapatırsa buraya düşer.
            }
        }
        try {
            val http = OkHttpClient.Builder().connectTimeout(2, TimeUnit.SECONDS).build()
            val client = DecisionClient(
                baseUrl = "http://127.0.0.1:${server.localPort}/v1",
                apiKey = "test-key",
                model = "test-model",
                http = http,
                timeoutMs = 800
            )
            val scope = CoroutineScope(Dispatchers.Default)
            val job = scope.launch {
                try {
                    client.complete(JSONArray().put(DecisionProtocol.userMessage("merhaba")), JSONArray())
                } catch (_: Throwable) {
                    // Beklenen: zaman aşımı karar hatası.
                }
            }
            val finished = withTimeoutOrNull(4_000) {
                job.join()
                true
            }
            assertNotNull(
                "timeoutMs=800 olmasına rağmen sunucu 100 ms'de bir SSE yorum satırı gönderdiğinde " +
                    "complete() 4 sn içinde bitmedi; timeoutMs yalnızca okumalar arası boşluk zaman aşımı, toplam süre sınırı değil",
                finished
            )
        } finally {
            stop.countDown()
            server.close()
        }
    }
}
