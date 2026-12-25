package app.tapagent.actions

import app.tapagent.access.ScreenController
import app.tapagent.access.Screenshot
import app.tapagent.agent.AgentTools
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class RecordingScreen : ScreenController {
    override var isAvailable: Boolean = true
    val taps = mutableListOf<Pair<Float, Float>>()
    val swipes = mutableListOf<List<Float>>()

    override suspend fun screenshot(maxSide: Int, quality: Int): Screenshot? =
        Screenshot(byteArrayOf(1), 1080, 2400)

    override suspend fun tap(x: Float, y: Float): Boolean {
        taps += x to y
        return true
    }

    override suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean {
        swipes += listOf(x1, y1, x2, y2)
        return true
    }

    override suspend fun typeText(text: String): Boolean = true

    override suspend fun pressKey(key: String): Boolean = true
}

private class NoopActions : DeviceActions {
    override fun openApp(label: String): String = """{"ok":true,"opened":"x"}"""
    override fun openUrl(url: String): String = """{"ok":true,"opened":"x"}"""
    override fun answerCall(): String = """{"ok":true,"answered":true}"""
    override fun vibrate(pattern: LongArray) {}
}

class ToolExecutorRedTeamTest {
    @Test fun tapRejectsNonFiniteCoordinates() = runBlocking<Unit> {
        val screen = RecordingScreen()
        val out = ToolExecutor(NoopActions(), screen)
            .execute(AgentTools.TAP, JSONObject("""{"x":"1e400","y":10}"""))
        assertFalse("x=\"1e400\" (Infinity) reddedilmeliydi; detail=${out.detail}", out.ok)
        assertTrue("geçersiz koordinatla dokunma gönderildi: ${screen.taps}", screen.taps.isEmpty())
    }

    @Test fun swipeRejectsNonFiniteCoordinates() = runBlocking<Unit> {
        val screen = RecordingScreen()
        val out = ToolExecutor(NoopActions(), screen)
            .execute(AgentTools.SWIPE, JSONObject("""{"x1":1,"y1":2,"x2":3,"y2":"Infinity"}"""))
        assertFalse("y2=\"Infinity\" reddedilmeliydi; detail=${out.detail}", out.ok)
        assertTrue("geçersiz koordinatla kaydırma gönderildi: ${screen.swipes}", screen.swipes.isEmpty())
    }
}
