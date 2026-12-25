package app.tapagent.net

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class RealtimeProtocolTest {
    @Test fun sessionUpdateIsTextOnlyWithManualTurnDetection() {
        val json = JSONObject(RealtimeProtocol.sessionUpdate())
        assertEquals("session.update", json.getString("type"))
        val session = json.getJSONObject("session")
        assertEquals("text", session.getJSONArray("modalities").getString(0))
        assertEquals(1, session.getJSONArray("modalities").length())
        assertEquals("pcm", session.getString("input_audio_format"))
        assertTrue(session.isNull("turn_detection"))
    }

    @Test fun appendAudioBase64RoundTrips() {
        val pcm = byteArrayOf(1, -2, 3, -4, 127, -128)
        val json = JSONObject(RealtimeProtocol.appendAudio(pcm))
        assertEquals("input_audio_buffer.append", json.getString("type"))
        val decoded = Base64.getDecoder().decode(json.getString("audio"))
        assertTrue(pcm.contentEquals(decoded))
    }

    @Test fun buildUrlAppendsModelParameter() {
        assertEquals(
            "wss://token-plan.ap-southeast-1.maas.aliyuncs.com/api-ws/v1/realtime?model=qwen-audio-3.0-realtime-plus",
            RealtimeProtocol.buildUrl("wss://token-plan.ap-southeast-1.maas.aliyuncs.com/api-ws/v1/realtime", "qwen-audio-3.0-realtime-plus")
        )
        assertEquals("wss://x/ws?foo=1&model=m", RealtimeProtocol.buildUrl("wss://x/ws?foo=1", "m"))
    }

    @Test fun parsesTranscriptAndErrors() {
        val done = RealtimeProtocol.parse("""{"type":"conversation.item.input_audio_transcription.completed","transcript":"YouTube'u aç"}""")
        assertNotNull(done)
        assertEquals("YouTube'u aç", done!!.transcript)
        val err = RealtimeProtocol.parse("""{"type":"error","error":{"code":"invalid_api_key","message":"bad key"}}""")
        assertEquals("invalid_api_key: bad key", err!!.error)
        assertNull(RealtimeProtocol.parse("not json"))
    }
}
