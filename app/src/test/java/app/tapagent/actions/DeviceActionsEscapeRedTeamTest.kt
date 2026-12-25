package app.tapagent.actions

import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceActionsEscapeRedTeamTest {
    @Test fun escapeLeavesNoRawControlCharactersThatBreakJsonStringLiterals() {
        val raw = "a\tb\rc"
        val escaped = DeviceActions.escape(raw)
        val offenders = escaped.filter { it.code < 0x20 }.map { it.code }
        assertTrue(
            "DeviceActions.escape() JSON dize değişmezine ham kontrol karakteri bıraktı: $offenders " +
                "(çıktı uzunluğu=${escaped.length})",
            offenders.isEmpty()
        )
    }
}
