package app.tapagent.data

import org.json.JSONArray
import org.json.JSONObject

enum class CustomAction(val id: String) {
    OPEN_APP("open_app"),
    OPEN_URL("open_url");

    companion object {
        fun fromId(id: String): CustomAction? = entries.firstOrNull { it.id == id }
    }
}

data class CustomCommand(val id: String, val phrase: String, val action: CustomAction, val target: String)

object CustomCommandCodec {
    fun encode(commands: List<CustomCommand>): String {
        val array = JSONArray()
        for (c in commands) {
            array.put(JSONObject().put("id", c.id).put("phrase", c.phrase).put("action", c.action.id).put("target", c.target))
        }
        return array.toString()
    }

    fun decode(raw: String?): List<CustomCommand> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                val phrase = o.optString("phrase").trim()
                val target = o.optString("target").trim()
                val action = CustomAction.fromId(o.optString("action")) ?: return@mapNotNull null
                if (phrase.isEmpty() || target.isEmpty()) null
                else CustomCommand(o.optString("id").ifBlank { "c$i" }, phrase, action, target)
            }
        } catch (t: Throwable) {
            emptyList()
        }
    }
}
