package app.tapagent.net

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Red-team tur 3 (F12): ikinci turda değişen realtime URL kurma sözleşmesini
 * sorgu parametresi / fragment / kodlama sınırlarında sabitler.
 */
class RealtimeProtocolRedTeam3Test {
    @Test fun buildUrlPreservesOtherParametersAndFragmentWhileReplacingModel() {
        assertEquals(
            "wss://x/ws?foo=1&bar=2&model=m%20n#frag",
            RealtimeProtocol.buildUrl("wss://x/ws?foo=1&model=old&bar=2#frag", "m n")
        )
        assertEquals(
            "wss://x/ws?api-version=2025-01&model=qwen-audio-3.0-realtime-plus",
            RealtimeProtocol.buildUrl("wss://x/ws?api-version=2025-01&Model=old", "qwen-audio-3.0-realtime-plus")
        )
        assertEquals(
            "wss://x/ws?foo=1&model=m",
            RealtimeProtocol.buildUrl("wss://x/ws?foo=1", "m")
        )
    }

    @Test fun buildUrlEncodesReservedCharactersInModel() {
        assertEquals(
            "wss://x/ws?model=qwen%2Bplus%26x%3D1%23y",
            RealtimeProtocol.buildUrl("wss://x/ws", "qwen+plus&x=1#y")
        )
        assertEquals(
            "wss://x/ws?model=qwen-%C3%B6zel#frag",
            RealtimeProtocol.buildUrl("wss://x/ws#frag", "qwen-özel")
        )
        assertEquals(
            "wss://x/ws?model=qwen-audio-3.0-realtime-plus",
            RealtimeProtocol.buildUrl("wss://x/ws", "  qwen-audio-3.0-realtime-plus  ")
        )
    }

    @Test fun buildUrlHandlesWeirdQueriesAroundModelParameter() {
        assertEquals(
            "wss://x/ws?foo=a=b&model=m",
            RealtimeProtocol.buildUrl("wss://x/ws?foo=a=b&model=old", "m")
        )
        assertEquals(
            "wss://x/ws?model=m",
            RealtimeProtocol.buildUrl("wss://x/ws?&&model=old&&", "m")
        )
        assertEquals(
            "wss://x/ws?model_v2=keep&model=m",
            RealtimeProtocol.buildUrl("wss://x/ws?model_v2=keep", "m")
        )
        assertEquals(
            "wss://x/ws?x=1&model=m#model=old",
            RealtimeProtocol.buildUrl("wss://x/ws?x=1#model=old", "m")
        )
    }
}
