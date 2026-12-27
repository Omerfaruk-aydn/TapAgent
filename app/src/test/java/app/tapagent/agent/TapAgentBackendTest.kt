package app.tapagent.agent

import app.tapagent.access.ScreenController
import app.tapagent.access.Screenshot
import app.tapagent.actions.DeviceActions
import app.tapagent.data.TapAgentSettings
import app.tapagent.net.Decision
import app.tapagent.net.ToolCall
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class BackendScreen(
    private val shots: List<Screenshot> = listOf(Screenshot(byteArrayOf(1, 2, 3), 1080, 2400))
) : ScreenController {
    override val isAvailable: Boolean = true
    var screenshotCalls = 0
    var taps = 0

    override suspend fun screenshot(maxSide: Int, quality: Int): Screenshot? {
        val index = screenshotCalls.coerceAtMost(shots.lastIndex)
        screenshotCalls++
        return shots[index]
    }

    override suspend fun tap(x: Float, y: Float): Boolean {
        taps++
        return true
    }

    override suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean = true
    override suspend fun typeText(text: String): Boolean = true
    override suspend fun pressKey(key: String): Boolean = true
}

private class BackendActions(
    var openUrlReply: String = """{"ok":true,"opened":"https://example.com"}"""
) : DeviceActions {
    val openedUrls = mutableListOf<String>()

    override fun openApp(label: String): String = """{"ok":true,"opened":"${'$'}label"}"""
    override fun openUrl(url: String): String {
        openedUrls += url
        return openUrlReply
    }

    override fun answerCall(): String = """{"ok":true,"answered":true}"""
    override fun vibrate(pattern: LongArray) {}
}

/** AI backend: open_url hızlı yolu ve bağlamda tek güncel ekran görüntüsü. */
class TapAgentBackendTest {
    private fun agent(
        script: ArrayDeque<Decision>,
        screen: ScreenController,
        actions: DeviceActions,
        onDecide: (prompt: String) -> Unit
    ): TapAgent = TapAgent(
        settings = TapAgentSettings(),
        apiKey = "test-key",
        http = OkHttpClient(),
        screen = screen,
        actions = actions,
        trace = LatencyTrace("ses", 1000L) { 1000L },
        settleMs = 0,
        decide = { messages, _, token ->
            onDecide(messages.toString())
            check(script.isNotEmpty()) { "beklenmedik ek model turu" }
            token()
            script.removeFirst()
        }
    )

    private fun imagePartCount(prompt: String): Int = Regex("\"type\":\"image_url\"").findAll(prompt).count()

    @Test fun singleSuccessfulOpenUrlFinishesImmediately() {
        val screen = BackendScreen()
        val actions = BackendActions()
        var decideCalls = 0
        val script = ArrayDeque(
            listOf(
                Decision("", listOf(ToolCall("c1", AgentTools.OPEN_URL, """{"url":"https://example.com"}""")), "tool_calls"),
                Decision("ikinci tur", emptyList())
            )
        )
        val tapAgent = agent(script, screen, actions, onDecide = { decideCalls++ })
        val result = runBlocking { tapAgent.run("example.com'u aç") }
        assertTrue(result.ok)
        assertEquals("Bağlantı açıldı.", result.summary)
        assertEquals(1, decideCalls)
        assertEquals(listOf("https://example.com"), actions.openedUrls)
        assertEquals(0, screen.taps)
        assertEquals(0, screen.screenshotCalls)
    }

    @Test fun failedOpenUrlGoesBackToModel() {
        val screen = BackendScreen()
        val actions = BackendActions(openUrlReply = """{"ok":false,"error":"Adres açılamadı: tarayıcı yok"}""")
        val prompts = mutableListOf<String>()
        val script = ArrayDeque(
            listOf(
                Decision("", listOf(ToolCall("c1", AgentTools.OPEN_URL, """{"url":"https://example.com"}""")), "tool_calls"),
                Decision("", listOf(ToolCall("c2", AgentTools.FINISH, """{"summary":"Tarayıcı olmadığı için açılamadı."}""")), "tool_calls")
            )
        )
        val tapAgent = agent(script, screen, actions, onDecide = { prompts += it })
        val result = runBlocking { tapAgent.run("example.com'u aç") }
        assertTrue(result.ok)
        assertEquals("Tarayıcı olmadığı için açılamadı.", result.summary)
        assertEquals(2, prompts.size)
        assertTrue(prompts[1].contains("tarayıcı yok"))
    }

    @Test fun onlyLatestScreenshotStaysInModelContext() {
        val screen = BackendScreen(
            listOf(
                Screenshot(byteArrayOf(1, 2, 3), 1080, 2400), // base64: AQID
                Screenshot(byteArrayOf(9, 9, 9), 1080, 2400)  // base64: CQkJ
            )
        )
        val actions = BackendActions()
        val prompts = mutableListOf<String>()
        val script = ArrayDeque(
            listOf(
                Decision("", listOf(ToolCall("c1", AgentTools.SEE_SCREEN, "{}")), "tool_calls"),
                Decision("", listOf(ToolCall("c2", AgentTools.TAP, """{"x":10,"y":20}""")), "tool_calls"),
                Decision("", listOf(ToolCall("c3", AgentTools.FINISH, """{"summary":"Tamam"}""")), "tool_calls")
            )
        )
        val tapAgent = agent(script, screen, actions, onDecide = { prompts += it })
        val result = runBlocking { tapAgent.run("ekrana bak ve dokun") }
        assertTrue(result.ok)
        assertEquals("Tamam", result.summary)
        assertEquals(3, prompts.size)
        assertEquals("ilk turda görüntü olmamalı", 0, imagePartCount(prompts[0]))
        assertEquals("ikinci turda tek görüntü olmalı", 1, imagePartCount(prompts[1]))
        assertTrue(prompts[1].contains("AQID"))
        assertEquals("üçüncü turda yine tek görüntü olmalı", 1, imagePartCount(prompts[2]))
        assertTrue("yeni görüntü eklenmeli", prompts[2].contains("CQkJ"))
        assertFalse("eski görüntü bağlamdan çıkarılmalı", prompts[2].contains("AQID"))
        assertTrue("araç çağrısı geçmişi korunmalı", prompts[2].contains("\"role\":\"assistant\""))
        assertTrue("araç sonucu geçmişi korunmalı", prompts[2].contains("\"role\":\"tool\""))
        assertEquals(2, screen.screenshotCalls)
        assertEquals(1, screen.taps)
    }
}
