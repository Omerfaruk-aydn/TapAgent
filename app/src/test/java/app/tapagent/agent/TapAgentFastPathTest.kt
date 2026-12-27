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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class RecordingScreen(
    var shot: Screenshot? = Screenshot(byteArrayOf(1, 2, 3), 1080, 2400)
) : ScreenController {
    override val isAvailable: Boolean = true
    var screenshotCalls = 0

    override suspend fun screenshot(maxSide: Int, quality: Int): Screenshot? {
        screenshotCalls++
        return shot
    }

    override suspend fun tap(x: Float, y: Float): Boolean = true
    override suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean = true
    override suspend fun typeText(text: String): Boolean = true
    override suspend fun pressKey(key: String): Boolean = true
}

private class RecordingActions(
    var openAppReply: String = """{"ok":true,"opened":"YouTube"}""",
    var answerCallReply: String = """{"ok":true,"answered":true}"""
) : DeviceActions {
    val openedApps = mutableListOf<String>()
    var answerCalls = 0

    override fun openApp(label: String): String {
        openedApps += label
        return openAppReply
    }

    override fun openUrl(url: String): String = """{"ok":true,"opened":"$url"}"""

    override fun answerCall(): String {
        answerCalls++
        return answerCallReply
    }

    override fun vibrate(pattern: LongArray) {}
}

/** Hızlı yol: tek adımlık open_app / answer_call başarısı ikinci model turu beklemeden bitirir. */
class TapAgentFastPathTest {
    private fun agent(
        script: ArrayDeque<Decision>,
        screen: RecordingScreen,
        actions: RecordingActions,
        trace: LatencyTrace,
        onDecide: (prompt: String) -> Unit,
        onFirstToken: () -> Unit = {}
    ): TapAgent = TapAgent(
        settings = TapAgentSettings(),
        apiKey = "test-key",
        http = OkHttpClient(),
        screen = screen,
        actions = actions,
        trace = trace,
        settleMs = 0,
        decide = { messages, _, token ->
            onDecide(messages.toString())
            check(script.isNotEmpty()) { "beklenmedik ek model turu" }
            token()
            onFirstToken()
            script.removeFirst()
        }
    )

    @Test fun singleSuccessfulOpenAppFinishesWithoutSecondModelRound() {
        val screen = RecordingScreen()
        val actions = RecordingActions()
        var now = 1000L
        val trace = LatencyTrace("ses", 1000L) { now }
        var decideCalls = 0
        val script = ArrayDeque(
            listOf(
                Decision("", listOf(ToolCall("c1", AgentTools.OPEN_APP, """{"label":"YouTube"}""")), "tool_calls"),
                Decision("ikinci tur", emptyList())
            )
        )
        val tapAgent = agent(
            script, screen, actions, trace,
            onDecide = { decideCalls++; now += 10 },
            onFirstToken = { now += 5 }
        )
        val result = runBlocking { tapAgent.run("YouTube'u aç") }
        assertTrue(result.ok)
        assertEquals("YouTube açıldı.", result.summary)
        assertEquals(1, decideCalls)
        assertEquals(listOf("YouTube"), actions.openedApps)
        assertEquals(0, screen.screenshotCalls)
        assertNotNull(trace.thinkEndAt)
        val marks = result.trace
        assertNotNull(marks)
        assertEquals(10L, marks?.firstTokenMs)
        assertEquals(15L, marks?.thinkMs)
    }

    @Test fun failedOpenAppIsSentBackToModelInsteadOfFastFinishing() {
        val screen = RecordingScreen()
        val actions = RecordingActions(
            openAppReply = """{"ok":false,"error":"'Yutub' adında yüklü uygulama bulunamadı."}"""
        )
        val trace = LatencyTrace("ses", 1000L) { 1000L }
        val prompts = mutableListOf<String>()
        val script = ArrayDeque(
            listOf(
                Decision("", listOf(ToolCall("c1", AgentTools.OPEN_APP, """{"label":"Yutub"}""")), "tool_calls"),
                Decision("", listOf(ToolCall("c2", AgentTools.FINISH, """{"summary":"YouTube uygulaması bulunamadı."}""")), "tool_calls")
            )
        )
        val tapAgent = agent(script, screen, actions, trace, onDecide = { prompts += it })
        val result = runBlocking { tapAgent.run("Yutub'u aç") }
        assertTrue(result.ok)
        assertEquals("YouTube uygulaması bulunamadı.", result.summary)
        assertEquals(2, prompts.size)
        assertTrue(prompts[1].contains("\"role\":\"tool\""))
        assertTrue(prompts[1].contains("yüklü uygulama bulunamadı"))
        assertEquals(listOf("Yutub"), actions.openedApps)
        assertEquals(0, screen.screenshotCalls)
    }

    @Test fun openAppPairedWithSeeScreenContinuesAndAttachesScreenshot() {
        val screen = RecordingScreen()
        val actions = RecordingActions()
        val trace = LatencyTrace("ses", 1000L) { 1000L }
        val prompts = mutableListOf<String>()
        val script = ArrayDeque(
            listOf(
                Decision(
                    "",
                    listOf(
                        ToolCall("c1", AgentTools.OPEN_APP, """{"label":"YouTube"}"""),
                        ToolCall("c2", AgentTools.SEE_SCREEN, "{}")
                    ),
                    "tool_calls"
                ),
                Decision("", listOf(ToolCall("c3", AgentTools.FINISH, """{"summary":"YouTube açıldı, ana sayfa görünüyor."}""")), "tool_calls")
            )
        )
        val tapAgent = agent(script, screen, actions, trace, onDecide = { prompts += it })
        val result = runBlocking { tapAgent.run("YouTube'u aç ve ana sayfayı göster") }
        assertTrue(result.ok)
        assertEquals("YouTube açıldı, ana sayfa görünüyor.", result.summary)
        assertEquals(2, prompts.size)
        assertEquals(listOf("YouTube"), actions.openedApps)
        assertEquals(1, screen.screenshotCalls)
        assertTrue(prompts[1].contains("image_url"))
        assertTrue(prompts[1].contains("data:image/jpeg;base64"))
    }

    @Test fun singleSuccessfulAnswerCallFinishesImmediately() {
        val screen = RecordingScreen()
        val actions = RecordingActions()
        val trace = LatencyTrace("ses", 1000L) { 1000L }
        var decideCalls = 0
        val script = ArrayDeque(
            listOf(
                Decision("", listOf(ToolCall("c1", AgentTools.ANSWER_CALL, "{}")), "tool_calls"),
                Decision("ikinci tur", emptyList())
            )
        )
        val tapAgent = agent(script, screen, actions, trace, onDecide = { decideCalls++ })
        val result = runBlocking { tapAgent.run("bu aramı cevapla") }
        assertTrue(result.ok)
        assertEquals("Arama cevaplandı.", result.summary)
        assertEquals(1, decideCalls)
        assertEquals(1, actions.answerCalls)
        assertEquals(0, screen.screenshotCalls)
    }

    @Test fun failedAnswerCallIsReportedBackToModel() {
        val screen = RecordingScreen()
        val actions = RecordingActions(answerCallReply = """{"ok":false,"error":"Çalan arama yok"}""")
        val trace = LatencyTrace("ses", 1000L) { 1000L }
        val prompts = mutableListOf<String>()
        val script = ArrayDeque(
            listOf(
                Decision("", listOf(ToolCall("c1", AgentTools.ANSWER_CALL, "{}")), "tool_calls"),
                Decision("", listOf(ToolCall("c2", AgentTools.FINISH, """{"summary":"Şu an çalan bir arama yok."}""")), "tool_calls")
            )
        )
        val tapAgent = agent(script, screen, actions, trace, onDecide = { prompts += it })
        val result = runBlocking { tapAgent.run("bu aramı cevapla") }
        assertTrue(result.ok)
        assertEquals("Şu an çalan bir arama yok.", result.summary)
        assertEquals(2, prompts.size)
        assertTrue(prompts[1].contains("Çalan arama yok"))
        assertEquals(1, actions.answerCalls)
        assertEquals(0, screen.screenshotCalls)
    }

    @Test fun openAppSummaryFallsBackToRequestedLabelWhenDetailOmitsOpened() {
        val screen = RecordingScreen()
        val actions = RecordingActions(openAppReply = """{"ok":true}""")
        val trace = LatencyTrace("ses", 1000L) { 1000L }
        val script = ArrayDeque(
            listOf(Decision("", listOf(ToolCall("c1", AgentTools.OPEN_APP, """{"label":"Haritalar"}""")), "tool_calls"))
        )
        val tapAgent = agent(script, screen, actions, trace, onDecide = {})
        val result = runBlocking { tapAgent.run("Haritalar'ı aç") }
        assertTrue(result.ok)
        assertEquals("Haritalar açıldı.", result.summary)
    }

    @Test fun openAppSummaryFallsBackToGenericTextWhenNoLabelIsAvailable() {
        val screen = RecordingScreen()
        val actions = RecordingActions(openAppReply = """{"ok":true}""")
        val trace = LatencyTrace("ses", 1000L) { 1000L }
        val script = ArrayDeque(
            listOf(Decision("", listOf(ToolCall("c1", AgentTools.OPEN_APP, """{"label":"  "}""")), "tool_calls"))
        )
        val tapAgent = agent(script, screen, actions, trace, onDecide = {})
        val result = runBlocking { tapAgent.run("bir uygulama aç") }
        assertTrue(result.ok)
        assertEquals("Uygulama açıldı.", result.summary)
    }

    @Test fun cancelledCoroutineIsNotSwallowedByFastPath() {
        val screen = RecordingScreen()
        val actions = RecordingActions()
        val trace = LatencyTrace("ses", 1000L) { 1000L }
        val tapAgent = TapAgent(
            settings = TapAgentSettings(),
            apiKey = "test-key",
            http = OkHttpClient(),
            screen = screen,
            actions = actions,
            trace = trace,
            settleMs = 0,
            decide = { _, _, _ -> throw kotlinx.coroutines.CancellationException("iptal") }
        )
        val thrown = runCatching { runBlocking { tapAgent.run("YouTube'u aç") } }.exceptionOrNull()
        assertTrue(thrown is kotlinx.coroutines.CancellationException)
        assertEquals(0, screen.screenshotCalls)
    }

    @Test fun traceHasNoFirstTokenMarkWhenDecideNeverSignalsOne() {
        val screen = RecordingScreen()
        val actions = RecordingActions()
        val trace = LatencyTrace("ses", 1000L) { 1000L }
        val script = ArrayDeque(
            listOf(Decision("", listOf(ToolCall("c1", AgentTools.OPEN_APP, """{"label":"YouTube"}""")), "tool_calls"))
        )
        val tapAgent = TapAgent(
            settings = TapAgentSettings(),
            apiKey = "test-key",
            http = OkHttpClient(),
            screen = screen,
            actions = actions,
            trace = trace,
            settleMs = 0,
            decide = { _, _, _ -> script.removeFirst() }
        )
        val result = runBlocking { tapAgent.run("YouTube'u aç") }
        assertTrue(result.ok)
        assertNull(result.trace?.firstTokenMs)
    }
}
