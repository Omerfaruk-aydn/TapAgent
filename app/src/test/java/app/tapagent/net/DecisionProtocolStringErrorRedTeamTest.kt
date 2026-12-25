package app.tapagent.net

import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DecisionProtocolStringErrorRedTeamTest {
    @Test fun stringValuedErrorEnvelopeIsSurfacedNotSilentlyDropped() {
        val state = DecisionStreamState()
        try {
            val progressed = state.onDelta("""{"error":"rate_limit_exceeded: slow down"}""")
            fail("error alanı düz metin olan hata zarfı sessizce yutuldu: onDelta=$progressed, result=${state.result()}")
        } catch (expected: DecisionException) {
            assertTrue(
                "hata mesajı sunucunun error metnini içermeliydi: ${expected.message}",
                expected.message.orEmpty().contains("rate_limit_exceeded")
            )
        }
    }
}
