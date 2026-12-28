package app.tapagent.audio

import app.tapagent.data.TapAgentSettings
import app.tapagent.net.RealtimeAsrClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/** Komut kaydı yollarının ortak arayüzü: bulut realtime ASR ya da cihaz-içi Vosk. */
interface CommandCapturer {
    suspend fun capture(): CommandCapture.Result
}

/**
 * Uyandırdıktan sonraki komutu kaydeder: enerji VAD konuşmanın bitişini algılayınca
 * Qwen-Audio-Realtime oturumuna commit atar ve transkripti döndürür.
 * WebSocket kayıtla paralel bağlanır; session.updated gelene kadar ses istemcide kuyruklanır.
 */
class CommandCapture(
    private val settings: TapAgentSettings,
    private val apiKey: String,
    private val http: OkHttpClient
) : CommandCapturer {
    sealed class Result {
        data class Transcript(val text: String) : Result()
        object NoSpeech : Result()
        data class Failure(val message: String) : Result()
    }

    override suspend fun capture(): Result = withContext(Dispatchers.IO) {
        val recorder = PcmRecorder()
        if (!recorder.start()) return@withContext Result.Failure("Mikrofon başlatılamadı")
        val client = RealtimeAsrClient(settings.realtimeUrl, apiKey, settings.realtimeModel, http)
        client.connect()
        try {
            val vad = EnergyVad()
            val chunk = ByteArray(PcmRecorder.CHUNK_BYTES)
            val preRoll = ArrayDeque<ByteArray>()
            var elapsed = 0L
            var streaming = false
            while (true) {
                // İptal edilen komut kaydı hemen bitsin (bloklayan okuma ~100 ms içinde döner).
                currentCoroutineContext().ensureActive()
                // Realtime oturumu hata verdiyse transkript beklemek yerine erken başarısız ol.
                client.lastError?.let { return@withContext Result.Failure(it) }
                val n = recorder.readChunk(chunk)
                if (n <= 0) return@withContext Result.Failure("Ses kaydı kesildi")
                val copy = chunk.copyOf(n)
                elapsed += PcmRecorder.CHUNK_MS
                val signal = vad.onAudio(copy, copy.size, elapsed)
                if (signal == VadSignal.END_NO_SPEECH) {
                    client.close()
                    return@withContext Result.NoSpeech
                }
                if (signal == VadSignal.END_SPEECH) {
                    if (streaming) {
                        client.appendAudio(copy)
                        client.commit()
                    }
                    break
                }
                if (!streaming) {
                    preRoll.addLast(copy)
                    while (preRoll.size > PRE_ROLL_CHUNKS) preRoll.removeFirst()
                    if (signal == VadSignal.SPEAKING) {
                        streaming = true
                        for (c in preRoll) client.appendAudio(c)
                        preRoll.clear()
                    }
                } else if (signal == VadSignal.SPEAKING) {
                    client.appendAudio(copy)
                }
            }
            recorder.stop()
            val transcript = client.awaitTranscript(TRANSCRIPT_TIMEOUT_MS)
            val error = client.lastError
            client.close()
            val text = transcript?.trim().orEmpty()
            when {
                text.isNotEmpty() -> Result.Transcript(text)
                error != null -> Result.Failure(error)
                else -> Result.NoSpeech
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Result.Failure(t.message ?: t.javaClass.simpleName)
        } finally {
            recorder.stop()
            client.close()
        }
    }

    companion object {
        /** Konuşma başlamadan önceki kısa sesi de gönderir (kelime başı kaybolmasın). */
        private const val PRE_ROLL_CHUNKS = 3
        private const val TRANSCRIPT_TIMEOUT_MS = 8000L
    }
}
