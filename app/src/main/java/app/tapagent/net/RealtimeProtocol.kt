package app.tapagent.net

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Base64

data class RealtimeEvent(val type: String, val transcript: String? = null, val error: String? = null)

/**
 * Qwen-Audio-Realtime WebSocket olayları (manuel mod).
 * Akış: session.update -> session.updated -> input_audio_buffer.append* -> commit
 *       -> conversation.item.input_audio_transcription.completed { transcript }
 */
object RealtimeProtocol {
    const val SESSION_UPDATED = "session.updated"
    const val TRANSCRIPTION_COMPLETED = "conversation.item.input_audio_transcription.completed"
    const val TRANSCRIPTION_FAILED = "conversation.item.input_audio_transcription.failed"
    const val ERROR = "error"

    private const val INSTRUCTIONS =
        "Sadece kullanıcının söylediği komutu kelimesi kelimesine yazıya dök. Yanıt verme, yorum yapma, açıklama ekleme."

    /** Çıktı yalnızca metin; ses üretilmez. VAD kapalı: kaydı biz commit ederiz. */
    fun sessionUpdate(): String = JSONObject()
        .put("type", "session.update")
        .put(
            "session",
            JSONObject()
                .put("modalities", JSONArray().put("text"))
                .put("input_audio_format", "pcm")
                .put("turn_detection", JSONObject.NULL)
                .put("instructions", INSTRUCTIONS)
        )
        .toString()

    fun appendAudio(pcm: ByteArray): String = JSONObject()
        .put("type", "input_audio_buffer.append")
        .put("audio", Base64.getEncoder().encodeToString(pcm))
        .toString()

    fun commit(): String = JSONObject().put("type", "input_audio_buffer.commit").toString()

    fun parse(message: String): RealtimeEvent? {
        val json = try {
            JSONObject(message)
        } catch (t: Throwable) {
            return null
        }
        val type = json.optString("type")
        if (type.isEmpty()) return null
        return when (type) {
            TRANSCRIPTION_COMPLETED -> RealtimeEvent(type, transcript = text(json, "transcript"))
            TRANSCRIPTION_FAILED -> RealtimeEvent(type, error = errorText(json) ?: "Transkripsiyon başarısız")
            ERROR -> RealtimeEvent(type, error = errorText(json) ?: "Realtime hata")
            else -> RealtimeEvent(type)
        }
    }

    /** Realtime soketine model parametresini ekler. */
    fun buildUrl(baseUrl: String, model: String): String {
        val trimmed = baseUrl.trim()
        val sep = if (trimmed.contains('?')) "&" else "?"
        val encoded = URLEncoder.encode(model.trim(), "UTF-8").replace("+", "%20")
        return trimmed + sep + "model=" + encoded
    }

    private fun text(json: JSONObject, key: String): String =
        if (json.isNull(key)) "" else json.optString(key)

    private fun errorText(json: JSONObject): String? {
        val err = json.optJSONObject("error")
        if (err != null) {
            val code = text(err, "code")
            val message = text(err, "message")
            val joined = listOf(code, message).filter { it.isNotEmpty() }.joinToString(": ")
            if (joined.isNotEmpty()) return joined
        }
        val direct = text(json, "message")
        return direct.ifEmpty { null }
    }
}
