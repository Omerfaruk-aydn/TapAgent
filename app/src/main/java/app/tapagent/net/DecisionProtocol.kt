package app.tapagent.net

import org.json.JSONArray
import org.json.JSONObject

class DecisionException(message: String) : Exception(message)

data class ToolCall(val id: String, val name: String, val arguments: String)

data class Decision(val content: String, val toolCalls: List<ToolCall>, val finishReason: String? = null)

/**
 * OpenAI-uyumlu SSE akışını (DeepSeek-V4.1-Flash) araç çağrılarıyla birlikte toplar.
 * İlk içerik/araç parçası geldiğinde onDelta true döner (ilk token ölçümü için).
 */
class DecisionStreamState {
    private val content = StringBuilder()
    private val calls = sortedMapOf<Int, PartialCall>()

    @Volatile
    var finishReason: String? = null
        private set

    private class PartialCall {
        var id: String = ""
        var name: String = ""
        val arguments = StringBuilder()
    }

    fun onDelta(payload: String): Boolean {
        val root = try {
            JSONObject(payload)
        } catch (t: Throwable) {
            throw DecisionException("Akış verisi JSON değil: ${payload.take(120)}")
        }
        val error = root.optJSONObject("error")
        if (error != null) throw DecisionException(errorText(error))
        if (!root.isNull("error")) {
            val plainError = root.optString("error").trim()
            if (plainError.isNotEmpty()) throw DecisionException(plainError)
        }
        val choices = root.optJSONArray("choices")
        if (choices == null) {
            val message = if (root.isNull("message")) "" else root.optString("message").trim()
            val code = if (root.isNull("code")) "" else root.optString("code").trim()
            val text = listOf(code, message).filter { it.isNotEmpty() }.joinToString(": ")
            if (text.isNotEmpty()) throw DecisionException(text)
            return false
        }
        if (choices.length() == 0) return false
        val choice = choices.optJSONObject(0) ?: return false
        var progressed = false

        val delta = choice.optJSONObject("delta")
        if (delta != null) {
            if (!delta.isNull("content")) {
                val piece = delta.optString("content")
                if (piece.isNotEmpty()) {
                    content.append(piece)
                    progressed = true
                }
            }
            val toolCalls = delta.optJSONArray("tool_calls")
            if (toolCalls != null) {
                for (i in 0 until toolCalls.length()) {
                    val item = toolCalls.optJSONObject(i) ?: continue
                    val index = item.optInt("index", i)
                    val call = calls.getOrPut(index) { PartialCall() }
                    if (!item.isNull("id")) {
                        val id = item.optString("id")
                        if (id.isNotEmpty()) call.id = id
                    }
                    val fn = item.optJSONObject("function")
                    if (fn != null) {
                        if (!fn.isNull("name")) {
                            val name = fn.optString("name")
                            if (name.isNotEmpty()) call.name += name
                        }
                        if (!fn.isNull("arguments")) {
                            val args = fn.optString("arguments")
                            if (args.isNotEmpty()) call.arguments.append(args)
                        }
                    }
                    progressed = true
                }
            }
        }
        if (!choice.isNull("finish_reason")) finishReason = choice.optString("finish_reason")
        return progressed
    }

    fun result(): Decision = Decision(
        content = content.toString().trim(),
        toolCalls = calls.entries.mapNotNull { (index, c) ->
            if (c.name.isBlank()) null
            else ToolCall(
                id = c.id.ifBlank { "call_$index" },
                name = c.name.trim(),
                arguments = c.arguments.toString().ifBlank { "{}" }
            )
        },
        finishReason = finishReason
    )

    private fun errorText(error: JSONObject): String {
        val code = if (error.isNull("code")) "" else error.optString("code")
        val message = if (error.isNull("message")) "" else error.optString("message")
        return listOf(code, message).filter { it.isNotEmpty() }.joinToString(": ").ifEmpty { error.toString() }
    }
}

object DecisionProtocol {
    fun requestBody(model: String, messages: JSONArray, tools: JSONArray): JSONObject = JSONObject()
        .put("model", model)
        .put("messages", messages)
        .put("tools", tools)
        .put("tool_choice", "auto")
        .put("stream", true)
        .put("enable_thinking", false)

    fun userMessage(text: String): JSONObject = JSONObject().put("role", "user").put("content", text)

    fun systemMessage(text: String): JSONObject = JSONObject().put("role", "system").put("content", text)

    fun toolResult(toolCallId: String, content: String): JSONObject =
        JSONObject().put("role", "tool").put("tool_call_id", toolCallId).put("content", content)

    fun assistantMessage(content: String, calls: List<ToolCall>): JSONObject {
        val array = JSONArray()
        for (c in calls) {
            array.put(
                JSONObject().put("id", c.id).put("type", "function").put(
                    "function",
                    JSONObject().put("name", c.name).put("arguments", c.arguments.ifBlank { "{}" })
                )
            )
        }
        val message = JSONObject().put("role", "assistant").put("tool_calls", array)
        if (content.isBlank()) message.put("content", JSONObject.NULL) else message.put("content", content)
        return message
    }

    /** Ekran görüntüsünü OpenAI uyumlu data URL içerik parçası olarak ekler. */
    fun imageMessage(text: String, mimeType: String, base64: String): JSONObject {
        val textPart = JSONObject().put("type", "text").put("text", text)
        val imagePart = JSONObject().put("type", "image_url")
            .put("image_url", JSONObject().put("url", "data:$mimeType;base64,$base64"))
        return JSONObject().put("role", "user").put("content", JSONArray().put(textPart).put(imagePart))
    }

    /** Akıştan satır satır gelen SSE'yi ayrıştırır: "data: {...}" ise içeriği, [DONE] ise null döner. */
    fun ssePayload(line: String): String? {
        val trimmed = line.trim()
        if (!trimmed.startsWith("data:")) return null
        val payload = trimmed.removePrefix("data:").trim()
        if (payload.isEmpty() || payload == "[DONE]") return null
        return payload
    }

    fun isDone(line: String): Boolean = line.trim().removePrefix("data:").trim() == "[DONE]"
}
