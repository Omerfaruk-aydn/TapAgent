package app.tapagent.speech

import app.tapagent.audio.PcmRecorder
import java.io.File
import java.io.IOException

/**
 * 16 kHz mono 16-bit PCM dosyasını cihaz-içi Vosk modeliyle yazıya çevirir.
 * Teşhis/test yolu: `TapAgentService` `ACTION_TRANSCRIBE` ile bir PCM dosyasını çevirebilir.
 */
object LocalFileTranscriber {
    @Throws(IOException::class)
    fun transcribe(modelDir: File, pcm: File): String {
        if (!pcm.isFile || !pcm.canRead()) throw IOException("PCM dosyası okunamadı: ${pcm.path}")
        val recognizer = LocalSpeech.newRecognizer(modelDir)
        try {
            val parts = StringBuilder()
            val buffer = ByteArray(PcmRecorder.CHUNK_BYTES)
            pcm.inputStream().use { input ->
                while (true) {
                    var read = 0
                    while (read < buffer.size) {
                        val n = input.read(buffer, read, buffer.size - read)
                        if (n < 0) break
                        read += n
                    }
                    if (read <= 0) break
                    if (recognizer.acceptWaveForm(buffer, read)) {
                        val text = VoskTranscript.resultText(recognizer.getResult())
                        if (text.isNotEmpty()) appendPart(parts, text)
                    }
                    if (read < buffer.size) break
                }
            }
            val tail = VoskTranscript.resultText(recognizer.getFinalResult())
            if (tail.isNotEmpty()) appendPart(parts, tail)
            return parts.toString().trim()
        } finally {
            LocalSpeech.closeRecognizer(recognizer)
        }
    }

    private fun appendPart(parts: StringBuilder, text: String) {
        if (parts.isNotEmpty()) parts.append(' ')
        parts.append(text)
    }
}
