package app.tapagent.actions

import app.tapagent.access.ScreenController
import app.tapagent.access.Screenshot
import app.tapagent.agent.AgentTools
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class TypingScreen : ScreenController {
    override var isAvailable: Boolean = true
    val typed = mutableListOf<String>()

    override suspend fun screenshot(maxSide: Int, quality: Int): Screenshot? = null
    override suspend fun tap(x: Float, y: Float): Boolean = true
    override suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean = true
    override suspend fun typeText(text: String): Boolean {
        typed += text
        return true
    }
    override suspend fun pressKey(key: String): Boolean = true
}

private class NullActions : DeviceActions {
    override fun openApp(label: String): String = """{"ok":true}"""
    override fun openUrl(url: String): String = """{"ok":true}"""
    override fun answerCall(): String = """{"ok":true}"""
    override fun vibrate(pattern: LongArray) {}
}

class ToolExecutorTypeRedTeamTest {
    @Test fun typeTextRejectsNonStringTextInsteadOfTypingJsonCoercion() = runBlocking<Unit> {
        val cases = listOf(
            """{"text":{"note":"x"}}""",
            """{"text":["a","b"]}""",
            """{"text":true}""",
            """{"text":12345}"""
        )
        for (raw in cases) {
            val screen = TypingScreen()
            val out = ToolExecutor(NullActions(), screen)
                .execute(AgentTools.TYPE_TEXT, JSONObject(raw))
            assertFalse(
                "text alanı dize değilken ($raw) araç başarılı döndü; yazılan: ${screen.typed}",
                out.ok
            )
            assertTrue(
                "dize olmayan text değeri ($raw) metne zorlanıp yazıldı: ${screen.typed}",
                screen.typed.isEmpty()
            )
        }
    }
}
