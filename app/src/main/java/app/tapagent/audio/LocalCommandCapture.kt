package app.tapagent.audio

import app.tapagent.speech.LocalSpeech
import app.tapagent.speech.VoskTranscript
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.vosk.Recognizer
import java.io.File

/**
 * Uyandırdıktan sonraki komutu cihaz-içi Vosk Türkçe modeliyle yazıya çevirir.
 * Enerji VAD konuşmanın bitişini algılar; ses cihazdan çıkmaz, internet gerekmez.
 */
class LocalCommandCapture(private val modelDir: File) : CommandCapturer {
    override suspend fun capture(): CommandCapture.Result = withContext(Dispatchers.IO) {
        captureBlock()
    }

    private suspend fun captureBlock(): CommandCapture.Result {
        val recorder = PcmRecorder()
        if (!recorder.start()) return CommandCapture.Result.Failure("Mikrofon başlatılamadı")
        var recognizer: Recognizer? = null
        try {
            recognizer = try {
                LocalSpeech.newRecognizer(modelDir)
            } catch (t: Throwable) {
                return CommandCapture.Result.Failure(
                    "Yerel model yüklenemedi: ${t.message ?: t.javaClass.simpleName}"
                )
            }
            val vad = EnergyVad()
            val chunk = ByteArray(PcmRecorder.CHUNK_BYTES)
            val preRoll = ArrayDeque<ByteArray>()
            val parts = StringBuilder()
            var elapsed = 0L
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = recorder.readChunk(chunk)
                if (n <= 0) return CommandCapture.Result.Failure("Ses kaydı kesildi")
                val copy = chunk.copyOf(n)
                elapsed += PcmRecorder.CHUNK_MS
                when (vad.onAudio(copy, copy.size, elapsed)) {
                    VadSignal.END_NO_SPEECH -> return CommandCapture.Result.NoSpeech
                    VadSignal.WAITING -> {
                        preRoll.addLast(copy)
                        while (preRoll.size > PRE_ROLL_CHUNKS) preRoll.removeFirst()
                    }
                    VadSignal.SPEAKING -> {
                        while (preRoll.isNotEmpty()) feed(recognizer, preRoll.removeFirst(), parts)
                        feed(recognizer, copy, parts)
                    }
                    VadSignal.END_SPEECH -> {
                        feed(recognizer, copy, parts)
                        val tail = VoskTranscript.resultText(recognizer.getFinalResult())
                        if (tail.isNotEmpty()) appendPart(parts, tail)
                        val text = parts.toString().trim()
                        return if (text.isEmpty()) CommandCapture.Result.NoSpeech
                        else CommandCapture.Result.Transcript(text)
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            return CommandCapture.Result.Failure(t.message ?: t.javaClass.simpleName)
        } finally {
            recorder.stop()
            recognizer?.let { LocalSpeech.closeRecognizer(it) }
        }
    }

    private fun feed(recognizer: Recognizer, pcm: ByteArray, parts: StringBuilder) {
        if (recognizer.acceptWaveForm(pcm, pcm.size)) {
            val text = VoskTranscript.resultText(recognizer.getResult())
            if (text.isNotEmpty()) appendPart(parts, text)
        }
    }

    private fun appendPart(parts: StringBuilder, text: String) {
        if (parts.isNotEmpty()) parts.append(' ')
        parts.append(text)
    }

    companion object {
        /** Konuşma başlamadan önceki kısa sesi de tanıyıcıya verir (kelime başı kaybolmasın). */
        private const val PRE_ROLL_CHUNKS = 3
    }
}
