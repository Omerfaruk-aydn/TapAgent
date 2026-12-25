package app.tapagent.net

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DecisionProtocolRedTeamTest {
    @Test fun messageOnlyErrorEnvelopeThrowsInsteadOfBeingSilentlyDropped() {
        val state = DecisionStreamState()
        try {
            val progressed = state.onDelta("""{"message":"upstream gateway timeout"}""")
            fail("code alanı olmayan hata zarfı sessizce yutuldu: onDelta=$progressed, result=${state.result()}")
        } catch (expected: DecisionException) {
            assertTrue(expected.message.orEmpty().contains("upstream gateway timeout"))
        }
    }

    @Test fun codeAndMessageErrorEnvelopeStillThrows() {
        val state = DecisionStreamState()
        var thrown: DecisionException? = null
        try {
            state.onDelta("""{"code":"Throttling","message":"rate limit"}""")
        } catch (e: DecisionException) {
            thrown = e
        }
        assertNotNull("code+message hata zarfı DecisionException üretmeliydi", thrown)
        assertTrue(thrown!!.message.orEmpty().contains("rate limit"))
    }
}
