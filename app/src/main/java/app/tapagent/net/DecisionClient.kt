package app.tapagent.net

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Token Plan OpenAI-uyumlu sohbet ucuna araçlı, akışlı istek atar. */
class DecisionClient(
    baseUrl: String,
    private val apiKey: String,
    private val model: String,
    private val http: OkHttpClient,
    private val timeoutMs: Long = 25_000,
    private val onFirstToken: () -> Unit = {}
) {
    private val endpoint: String = baseUrl.trimEnd('/') + "/chat/completions"

    suspend fun complete(
        messages: JSONArray,
        tools: JSONArray,
        onProgress: (DecisionStreamState) -> Unit = {}
    ): Decision = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer $apiKey")
            .header("Accept", "text/event-stream")
            .post(DecisionProtocol.requestBody(model, messages, tools).toString().toRequestBody(JSON_MEDIA))
            .build()
        val client = http.newBuilder().readTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
        val call = client.newCall(request)
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val body = response.body?.string()?.take(800).orEmpty()
                    throw DecisionException("HTTP ${response.code}: ${extractError(body)}")
                }
                val source = response.body?.source() ?: throw DecisionException("Yanıt gövdesi boş")
                val state = DecisionStreamState()
                var first = false
                while (true) {
                    ensureActive()
                    val line = source.readUtf8Line() ?: break
                    if (DecisionProtocol.isDone(line)) break
                    val data = DecisionProtocol.ssePayload(line) ?: continue
                    val progressed = state.onDelta(data)
                    if (progressed) {
                        onProgress(state)
                        if (!first) {
                            first = true
                            onFirstToken()
                        }
                    }
                }
                state.result()
            }
        } catch (e: CancellationException) {
            call.cancel()
            throw e
        } catch (e: DecisionException) {
            throw e
        } catch (e: IOException) {
            call.cancel()
            throw DecisionException("Ağ hatası: ${e.message ?: e.javaClass.simpleName}")
        }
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
    }
}
