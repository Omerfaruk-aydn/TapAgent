package app.tapagent.net

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

/**
 * Qwen-Audio-Realtime ile tek seferlik ASR oturumu.
 * Bağlantı kurulmadan biriken ses parçaları session.updated gelince sırayla gönderilir.
 */
class RealtimeAsrClient(
    baseUrl: String,
    private val apiKey: String,
    model: String,
    http: OkHttpClient,
    private val onEvent: (String) -> Unit = {}
) {
    private val url: String = RealtimeProtocol.buildUrl(baseUrl, model)
    private val client: OkHttpClient = http.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(15, TimeUnit.SECONDS)
        .build()

    private val lock = Any()
    private val pending = ArrayDeque<ByteArray>()
    private var commitQueued = false
    @Volatile
    private var ready = false
    @Volatile
    private var finished = false
    private var socket: WebSocket? = null

    @Volatile
    var lastError: String? = null
        private set

    private val readySignal = CompletableDeferred<Boolean>()
    private val transcriptSignal = CompletableDeferred<String?>()

    fun connect() {
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $apiKey")
            .build()
        socket = client.newWebSocket(request, listener)
    }

    fun appendAudio(pcm: ByteArray) {
        synchronized(lock) {
            if (!ready || pending.isNotEmpty()) {
                pending.addLast(pcm)
                return
            }
            socket?.send(RealtimeProtocol.appendAudio(pcm))
        }
    }

    fun commit() {
        synchronized(lock) {
            if (!ready || pending.isNotEmpty()) {
                commitQueued = true
                return
            }
            socket?.send(RealtimeProtocol.commit())
        }
    }

    suspend fun awaitReady(timeoutMs: Long): Boolean =
        withTimeoutOrNull(timeoutMs) { readySignal.await() } ?: false

    suspend fun awaitTranscript(timeoutMs: Long): String? =
        withTimeoutOrNull(timeoutMs) { transcriptSignal.await() }

    fun close() {
        finished = true
        if (!readySignal.isCompleted) readySignal.complete(false)
        if (!transcriptSignal.isCompleted) transcriptSignal.complete(null)
        val ws = socket
        socket = null
        try {
            ws?.close(1000, "done")
        } catch (_: Throwable) {
        }
    }

    private fun onSessionReady() {
        synchronized(lock) {
            if (ready) return
            ready = true
            for (chunk in pending) socket?.send(RealtimeProtocol.appendAudio(chunk))
            pending.clear()
            if (commitQueued) {
                commitQueued = false
                socket?.send(RealtimeProtocol.commit())
            }
        }
        if (!readySignal.isCompleted) readySignal.complete(true)
    }

    private fun fail(message: String) {
        if (finished) return
        if (lastError == null) lastError = message
        if (!readySignal.isCompleted) readySignal.complete(false)
        if (!transcriptSignal.isCompleted) transcriptSignal.complete(null)
    }

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            webSocket.send(RealtimeProtocol.sessionUpdate())
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val event = RealtimeProtocol.parse(text) ?: return
            onEvent(event.type)
            when (event.type) {
                RealtimeProtocol.SESSION_UPDATED -> onSessionReady()
                RealtimeProtocol.TRANSCRIPTION_COMPLETED -> {
                    if (!transcriptSignal.isCompleted) transcriptSignal.complete(event.transcript ?: "")
                }
                RealtimeProtocol.TRANSCRIPTION_FAILED, RealtimeProtocol.ERROR ->
                    fail(event.error ?: event.type)
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            try {
                webSocket.close(1000, null)
            } catch (_: Throwable) {
            }
            fail("Bağlantı kapandı ($code)")
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            fail("Bağlantı kapandı ($code)")
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            fail(t.message ?: "WebSocket hatası")
        }
    }
}
