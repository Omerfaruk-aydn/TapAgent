package app.tapagent.speech

import org.junit.Assert.assertEquals
import org.junit.Test

class VoskTranscriptTest {
    @Test
    fun `result text parses and trims`() {
        assertEquals(
            "hey atlas youtube'u aç",
            VoskTranscript.resultText("{\"text\" : \" hey atlas youtube'u aç \"}")
        )
    }

    @Test
    fun `partial text parses partial field`() {
        assertEquals("hey at", VoskTranscript.partialText("{\"partial\" : \"hey at\"}"))
    }

    @Test
    fun `partial text ignores text field and result ignores partial field`() {
        assertEquals("", VoskTranscript.partialText("{\"text\" : \"hey atlas\"}"))
        assertEquals("", VoskTranscript.resultText("{\"partial\" : \"hey at\"}"))
    }

    @Test
    fun `empty blank null and malformed inputs give empty string`() {
        assertEquals("", VoskTranscript.resultText(null))
        assertEquals("", VoskTranscript.resultText(""))
        assertEquals("", VoskTranscript.resultText("   "))
        assertEquals("", VoskTranscript.resultText("not json"))
        assertEquals("", VoskTranscript.resultText("{"))
        assertEquals("", VoskTranscript.partialText(null))
        assertEquals("", VoskTranscript.partialText("[]"))
    }

    @Test
    fun `json null or non string values give empty string`() {
        assertEquals("", VoskTranscript.resultText("{\"text\" : null}"))
        assertEquals("", VoskTranscript.resultText("{\"text\" : 42}"))
        assertEquals("", VoskTranscript.resultText("{\"text\" : {\"a\":1}}"))
        assertEquals("", VoskTranscript.partialText("{\"partial\" : false}"))
    }

    @Test
    fun `result with word array keeps text and turkish letters`() {
        val json = "{\"result\":[{\"conf\":1.0,\"start\":0.1,\"end\":0.4,\"word\":\"merhaba\"}],\"text\":\"merhaba dünya çğıöşü\"}"
        assertEquals("merhaba dünya çğıöşü", VoskTranscript.resultText(json))
    }
}
