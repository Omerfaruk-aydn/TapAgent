package app.tapagent.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentContextTest {
    private fun imageMessage(b64: String) = JSONObject(
        """{"role":"user","content":[{"type":"text","text":"ekran"},{"type":"image_url","image_url":{"url":"data:image/jpeg;base64,$b64"}}]}"""
    )

    private fun textMessage(role: String, text: String) = JSONObject().put("role", role).put("content", text)

    @Test fun isImageMessageDetectsOnlyImageParts() {
        assertTrue(AgentContext.isImageMessage(imageMessage("AAA")))
        assertFalse(AgentContext.isImageMessage(textMessage("user", "merhaba")))
        assertFalse(
            AgentContext.isImageMessage(
                JSONObject().put("role", "user").put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "x")))
            )
        )
        assertFalse(AgentContext.isImageMessage(JSONObject().put("role", "user").put("content", JSONObject.NULL)))
        assertFalse(AgentContext.isImageMessage(JSONObject().put("role", "user")))
    }

    @Test fun putScreenshotRemovesEarlierImagesAndAppendsNewOne() {
        val messages = JSONArray()
        messages.put(textMessage("system", "sistem"))
        messages.put(imageMessage("OLD1"))
        messages.put(textMessage("assistant", "araç çağrısı"))
        messages.put(imageMessage("OLD2"))
        messages.put(textMessage("tool", """{"ok":true}"""))
        AgentContext.putScreenshot(messages, "Güncel ekran", "image/jpeg", "NEW")
        assertEquals(1, AgentContext.imageMessageCount(messages))
        val json = messages.toString()
        assertFalse("eski görüntü 1 kalmamalı", json.contains("OLD1"))
        assertFalse("eski görüntü 2 kalmamalı", json.contains("OLD2"))
        assertTrue("yeni görüntü eklenmeli", json.contains("NEW"))
        assertEquals(4, messages.length())
        assertEquals("system", messages.getJSONObject(0).getString("role"))
        assertTrue("yeni görüntü en sonda olmalı", AgentContext.isImageMessage(messages.getJSONObject(messages.length() - 1)))
    }

    @Test fun putScreenshotOnEmptyArrayAddsSingleImage() {
        val messages = JSONArray()
        AgentContext.putScreenshot(messages, "ekran", "image/jpeg", "NEW")
        assertEquals(1, messages.length())
        assertEquals(1, AgentContext.imageMessageCount(messages))
    }

    @Test fun putScreenshotIgnoresNonObjectEntriesWithoutCrashing() {
        val messages = JSONArray().put("düz metin")
        messages.put(JSONObject.NULL)
        messages.put(imageMessage("OLD"))
        AgentContext.putScreenshot(messages, "ekran", "image/jpeg", "NEW")
        assertEquals(1, AgentContext.imageMessageCount(messages))
        assertFalse(messages.toString().contains("OLD"))
        assertTrue(messages.toString().contains("NEW"))
    }
}
