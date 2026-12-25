package app.tapagent.net

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DecisionProtocolTest {
    @Test fun requestBodyDisablesThinkingAndStreams() {
        val body = DecisionProtocol.requestBody("deepseek-v4.1-flash", JSONArray(), JSONArray())
        assertEquals("deepseek-v4.1-flash", body.getString("model"))
        assertFalse(body.getBoolean("enable_thinking"))
        assertTrue(body.getBoolean("stream"))
        assertEquals("auto", body.getString("tool_choice"))
    }

    @Test fun parsesSseLines() {
        assertNull(DecisionProtocol.ssePayload(": keep-alive"))
        assertNull(DecisionProtocol.ssePayload("data: [DONE]"))
        assertEquals("""{"a":1}""", DecisionProtocol.ssePayload("data: {\"a\":1}"))
        assertTrue(DecisionProtocol.isDone("data: [DONE]"))
        assertFalse(DecisionProtocol.isDone("data: {\"a\":1}"))
    }

    @Test fun assemblesStreamedToolCallAcrossChunks() {
        val state = DecisionStreamState()
        val chunks = listOf(
            """{"choices":[{"delta":{"role":"assistant","tool_calls":[{"index":0,"id":"call_1","type":"function","function":{"name":"open_app","arguments":""}}]}}]}""",
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"{\"label\":"}}]}}]}""",
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\"YouTube\"}"}}]}}]}""",
            """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}"""
        )
        assertTrue(state.onDelta(chunks[0]))
        assertTrue(state.onDelta(chunks[1]))
        assertTrue(state.onDelta(chunks[2]))
        assertFalse(state.onDelta(chunks[3]))
        val result = state.result()
        assertEquals(1, result.toolCalls.size)
        assertEquals("call_1", result.toolCalls[0].id)
        assertEquals("open_app", result.toolCalls[0].name)
        assertEquals("""{"label":"YouTube"}""", result.toolCalls[0].arguments)
        assertEquals("tool_calls", result.finishReason)
    }

    @Test fun assemblesContentDeltas() {
        val state = DecisionStreamState()
        state.onDelta("""{"choices":[{"delta":{"content":"Açtım"}}]}""")
        state.onDelta("""{"choices":[{"delta":{"content":"."}}]}""")
        assertEquals("Açtım.", state.result().content)
    }

    @Test(expected = DecisionException::class)
    fun throwsOnErrorDelta() {
        DecisionStreamState().onDelta("""{"error":{"code":"rate_limit","message":"slow down"}}""")
    }

    @Test fun buildsMultimodalAndToolMessages() {
        val image = DecisionProtocol.imageMessage("ekran", "image/jpeg", "QUJD")
        assertEquals("user", image.getString("role"))
        val content = image.getJSONArray("content")
        assertEquals("text", content.getJSONObject(0).getString("type"))
        assertEquals("data:image/jpeg;base64,QUJD", content.getJSONObject(1).getJSONObject("image_url").getString("url"))

        val assistant = DecisionProtocol.assistantMessage("", listOf(ToolCall("call_9", "finish", """{"summary":"tamam"}""")))
        assertEquals("assistant", assistant.getString("role"))
        assertTrue(assistant.isNull("content"))
        assertEquals("finish", assistant.getJSONArray("tool_calls").getJSONObject(0).getJSONObject("function").getString("name"))

        val tool = DecisionProtocol.toolResult("call_9", """{"ok":true}""")
        assertEquals("tool", tool.getString("role"))
        assertEquals("call_9", tool.getString("tool_call_id"))
    }
}
