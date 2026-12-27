package app.tapagent.agent

import app.tapagent.net.DecisionProtocol
import org.json.JSONArray
import org.json.JSONObject

/**
 * Model bağlamı yardımcıları.
 *
 * Modele yalnızca tek bir güncel ekran görüntüsü gider: yeni görüntü eklenmeden önce önceki
 * `image_url` içerikli mesajlar `messages` dizisinden çıkarılır. Böylece çok adımlı görevlerde
 * bağlam ve istek gövdesi büyümez; eski ekran görüntüleri modeli yanıltmaz.
 */
object AgentContext {
    private const val TYPE_IMAGE_URL = "image_url"

    fun isImageMessage(message: JSONObject): Boolean {
        val content = message.opt("content")
        if (content !is JSONArray) return false
        for (i in 0 until content.length()) {
            val part = content.optJSONObject(i) ?: continue
            if (part.optString("type") == TYPE_IMAGE_URL) return true
        }
        return false
    }

    fun imageMessageCount(messages: JSONArray): Int {
        var count = 0
        for (i in 0 until messages.length()) {
            val message = messages.optJSONObject(i) ?: continue
            if (isImageMessage(message)) count++
        }
        return count
    }

    /** Önceki ekran görüntüsü mesajlarını kaldırır, sonra yeni görüntü mesajını sona ekler. */
    fun putScreenshot(messages: JSONArray, text: String, mediaType: String, base64: String) {
        for (i in messages.length() - 1 downTo 0) {
            val message = messages.optJSONObject(i) ?: continue
            if (isImageMessage(message)) messages.remove(i)
        }
        messages.put(DecisionProtocol.imageMessage(text, mediaType, base64))
    }
}
