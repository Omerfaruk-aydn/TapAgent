package app.tapagent.speech

import org.json.JSONObject

/**
 * Vosk JSON sonuçlarını metne çevirir.
 * Vosk `getResult()` / `getFinalResult()` için `{"text":"..."}`, `getPartialResult()` için
 * `{"partial":"..."}` döndürür. Bozuk, boş ya da beklenmeyen türdeki yanıtlar güvenle "" olur.
 */
object VoskTranscript {
    fun resultText(json: String?): String = field(json, "text")

    fun partialText(json: String?): String = field(json, "partial")

    private fun field(json: String?, key: String): String {
        if (json.isNullOrBlank()) return ""
        return try {
            val obj = JSONObject(json)
            if (!obj.has(key) || obj.isNull(key)) return ""
            val value = obj.opt(key)
            if (value is String) value.trim() else ""
        } catch (t: Throwable) {
            ""
        }
    }
}
