package app.tapagent.net

import org.junit.Assert.assertEquals
import org.junit.Test

class RealtimeProtocolRedTeam2Test {
    @Test fun buildUrlReplacesExistingModelParameterInsteadOfDuplicatingIt() {
        assertEquals(
            "wss://x/ws?model=new",
            RealtimeProtocol.buildUrl("wss://x/ws?model=old", "new")
        )
    }

    @Test fun buildUrlKeepsModelParameterBeforeFragment() {
        assertEquals(
            "wss://x/ws?model=m#frag",
            RealtimeProtocol.buildUrl("wss://x/ws#frag", "m")
        )
    }
}
