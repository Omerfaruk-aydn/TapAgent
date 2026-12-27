package app.tapagent.net

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resumeWithException

/** Token Plan OpenAI-uyumlu sohbet ucuna araçlı, akışlı istek atar. */
class DecisionClient(
    baseUrl: String,
    private val apiKey: String,
    private val model: String,
    private val http: OkHttpClient,
    private val timeoutMs: Long = 25_000,
    private val onFirstToken: () -> Unit = {},
    private val maxRetries: Int = 1,
    private val retryDelayMs: Long = 250
) {
    private val endpoint: String = baseUrl.trimEnd('/') + "/chat/completions"

    /**
     * Karar isteğini tamamlar. Geçici hatalarda (ağ hatası, HTTP 5xx/429) ve henüz ilk token
     * gelmemişse en çok [maxRetries] kez, [retryDelayMs] bekleyerek yeniden dener. 4xx, zaman
     * aşımı, iptal ve ilk token'dan sonraki hatalar yeniden denenmez.
     */
    suspend fun complete(
        messages: JSONArray,
        tools: JSONArray,
        onProgress: (DecisionStreamState) -> Unit = {}
    ): Decision {
        val request = buildRequest(messages, tools)
        var attempt = 0
        while (true) {
            attempt++
            val firstTokenSeen = AtomicBoolean(false)
            try {
                return completeOnce(request, onProgress) {
                    firstTokenSeen.set(true)
                    onFirstToken()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: DecisionException) {
                if (attempt > maxRetries || firstTokenSeen.get() || !isTransient(e)) throw e
                if (retryDelayMs > 0) delay(retryDelayMs)
            }
        }
    }

    private fun buildRequest(messages: JSONArray, tools: JSONArray): Request = try {
        Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer $apiKey")
            .header("Accept", "text/event-stream")
            .post(DecisionProtocol.requestBody(model, messages, tools).toString().toRequestBody(JSON_MEDIA))
            .build()
    } catch (t: IllegalArgumentException) {
        throw DecisionException("Sohbet adresi geçersiz: $endpoint")
    }

    private fun isTransient(error: DecisionException): Boolean {
        val message = error.message.orEmpty()
        if (message.startsWith("Ağ hatası:")) return true
        val status = HTTP_STATUS.find(message)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: return false
        return status == 429 || status in 500..599
    }

    private suspend fun completeOnce(
        request: Request,
        onProgress: (DecisionStreamState) -> Unit,
        firstToken: () -> Unit
    ): Decision {
        val client = http.newBuilder().readTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
        val call = client.newCall(request)
        val timedOut = AtomicBoolean(false)
        val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs.coerceAtLeast(1L))
        return suspendCancellableCoroutine { cont ->
            // Toplam süre sınırı: sunucu yavaş yavaş bayt göndererek okuma zaman aşımını
            // sıfırlasa bile çağrı timeoutMs dolunca kesilir.
            val watchdog = if (timeoutMs > 0) {
                WATCHDOG.schedule({
                    if (timedOut.compareAndSet(false, true)) call.cancel()
                }, timeoutMs, TimeUnit.MILLISECONDS)
            } else {
                null
            }
            // İptal edildiğinde bloklayan soket okumasını kesmek için çağrı iptal edilir.
            cont.invokeOnCancellation {
                watchdog?.cancel(false)
                call.cancel()
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    watchdog?.cancel(false)
                    if (!cont.isActive) return
                    val error = when {
                        timedOut.get() -> timeoutError()
                        call.isCanceled() -> CancellationException("İstek iptal edildi")
                        else -> DecisionException("Ağ hatası: ${e.message ?: e.javaClass.simpleName}")
                    }
                    cont.resumeWithException(error)
                }

                override fun onResponse(call: Call, response: Response) {
                    val outcome = try {
                        response.use { resp -> readStream(resp, { cont.isActive }, onProgress, deadlineNanos, firstToken) }
                    } catch (e: DecisionException) {
                        Result.failure(if (timedOut.get()) timeoutError() else e)
                    } catch (e: IOException) {
                        Result.failure(
                            when {
                                timedOut.get() -> timeoutError()
                                !cont.isActive || call.isCanceled() -> CancellationException("İstek iptal edildi")
                                else -> DecisionException("Ağ hatası: ${e.message ?: e.javaClass.simpleName}")
                            }
                        )
                    } catch (e: Throwable) {
                        when {
                            e is CancellationException -> Result.failure(e)
                            timedOut.get() -> Result.failure(timeoutError())
                            else -> Result.failure(DecisionException("Beklenmeyen hata: ${e.message ?: e.javaClass.simpleName}"))
                        }
                    }
                    watchdog?.cancel(false)
                    if (cont.isActive) cont.resumeWith(outcome)
                }
            })
        }
    }

    private fun timeoutError(): DecisionException =
        DecisionException("Karar isteği $timeoutMs ms içinde tamamlanmadı")

    private fun readStream(
        response: Response,
        isActive: () -> Boolean,
        onProgress: (DecisionStreamState) -> Unit,
        deadlineNanos: Long,
        firstToken: () -> Unit
    ): Result<Decision> {
        if (!response.isSuccessful) {
            val body = response.body?.string()?.take(800).orEmpty()
            return Result.failure(DecisionException("HTTP ${response.code}: ${extractError(body)}"))
        }
        val source = response.body?.source()
            ?: return Result.failure(DecisionException("Yanıt gövdesi boş"))
        val state = DecisionStreamState()
        var first = false
        while (true) {
            if (!isActive()) return Result.failure(CancellationException("İstek iptal edildi"))
            if (timeoutMs > 0 && System.nanoTime() > deadlineNanos) return Result.failure(timeoutError())
            val line = source.readUtf8Line() ?: break
            if (DecisionProtocol.isDone(line)) break
            val data = DecisionProtocol.ssePayload(line) ?: continue
            val progressed = state.onDelta(data)
            if (progressed) {
                onProgress(state)
                if (!first) {
                    first = true
                    firstToken()
                }
            }
        }
        return Result.success(state.result())
    }

    private fun extractError(body: String): String {
        if (body.isBlank()) return "boş hata gövdesi"
        return try {
            val json = JSONObject(body)
            val error = json.optJSONObject("error")
            val code = if (error != null && !error.isNull("code")) error.optString("code") else ""
            val message = if (error != null && !error.isNull("message")) error.optString("message") else json.optString("message")
            listOf(code, message).filter { it.isNotBlank() }.joinToString(": ").ifEmpty { body.take(300) }
        } catch (t: Throwable) {
            body.take(300)
        }
    }

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private val HTTP_STATUS = Regex("^HTTP (\\d{3})")
        private val WATCHDOG: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "tapagent-decision-timeout").apply { isDaemon = true }
        }
    }
}
