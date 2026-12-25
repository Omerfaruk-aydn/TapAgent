package app.tapagent.actions

import app.tapagent.access.ScreenController
import app.tapagent.access.Screenshot
import app.tapagent.agent.AgentTools
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeScreen(
    override var isAvailable: Boolean = true,
    var shot: Screenshot? = Screenshot(byteArrayOf(1, 2, 3), 1080, 2400),
    var tapResult: Boolean = true,
    var swipeResult: Boolean = true,
    var typeResult: Boolean = true,
    var keyResult: Boolean = true
) : ScreenController {
    val taps = mutableListOf<Pair<Float, Float>>()
    val swipes = mutableListOf<SwipeCall>()
    val typed = mutableListOf<String>()
    val keys = mutableListOf<String>()
    var screenshotCalls = 0

    override suspend fun screenshot(maxSide: Int, quality: Int): Screenshot? {
        screenshotCalls++
        return shot
    }

    override suspend fun tap(x: Float, y: Float): Boolean {
        taps += x to y
        return tapResult
    }

    override suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean {
        swipes += SwipeCall(x1, y1, x2, y2, durationMs)
        return swipeResult
    }

    override suspend fun typeText(text: String): Boolean {
        typed += text
        return typeResult
    }

    override suspend fun pressKey(key: String): Boolean {
        keys += key
        return keyResult
    }
}

private data class SwipeCall(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val durationMs: Long)

private class FakeActions(
    var openAppReply: String = """{"ok":true,"opened":"YouTube"}""",
    var answerCallReply: String = """{"ok":true,"answered":true}""",
    var openUrlReply: String = """{"ok":true,"opened":"https://example.com"}"""
) : DeviceActions {
    val openedApps = mutableListOf<String>()
    val openedUrls = mutableListOf<String>()
    var answerCalls = 0

    override fun openApp(label: String): String {
        openedApps += label
        return openAppReply
    }

    override fun openUrl(url: String): String {
        openedUrls += url
        return openUrlReply
    }

    override fun answerCall(): String {
        answerCalls++
        return answerCallReply
    }

    override fun vibrate(pattern: LongArray) {}
}

class ToolExecutorTest {
    private fun args(vararg pairs: Pair<String, Any>): JSONObject {
        val obj = JSONObject()
        for ((key, value) in pairs) obj.put(key, value)
        return obj
    }

    @Test fun openAppTrimsLabelParsesOutcomeAndRequestsCapture() = runBlocking<Unit> {
        val actions = FakeActions()
        val executor = ToolExecutor(actions, FakeScreen())
        val out = executor.execute(AgentTools.OPEN_APP, args("label" to "  YouTube  "))
        assertTrue(out.ok)
        assertEquals("""{"ok":true,"opened":"YouTube"}""", out.detail)
        assertTrue(out.captureAfter)
        assertEquals(listOf("YouTube"), actions.openedApps)
    }

    @Test fun openAppFailureDoesNotRequestCapture() = runBlocking<Unit> {
        val actions = FakeActions(openAppReply = """{"ok":false,"error":"bulunamadı"}""")
        val out = ToolExecutor(actions, FakeScreen()).execute(AgentTools.OPEN_APP, args("label" to "Yok"))
        assertFalse(out.ok)
        assertFalse(out.captureAfter)
        assertEquals(listOf("Yok"), actions.openedApps)
    }

    @Test fun answerCallAndOpenUrlDelegateAndParseOk() = runBlocking<Unit> {
        val actions = FakeActions()
        val executor = ToolExecutor(actions, FakeScreen())
        val call = executor.execute(AgentTools.ANSWER_CALL, JSONObject())
        assertTrue(call.ok)
        assertFalse(call.captureAfter)
        assertEquals(1, actions.answerCalls)
        val url = executor.execute(AgentTools.OPEN_URL, args("url" to "https://example.com"))
        assertTrue(url.ok)
        assertEquals(listOf("https://example.com"), actions.openedUrls)
    }

    @Test fun answerCallFailureIsReported() = runBlocking<Unit> {
        val actions = FakeActions(answerCallReply = """{"ok":false,"error":"Çalan arama yok"}""")
        val out = ToolExecutor(actions, FakeScreen()).execute(AgentTools.ANSWER_CALL, JSONObject())
        assertFalse(out.ok)
        assertEquals(1, actions.answerCalls)
    }

    @Test fun seeScreenReturnsScreenshotWithDimensions() = runBlocking<Unit> {
        val shot = Screenshot(byteArrayOf(9, 8, 7), 1080, 2400)
        val screen = FakeScreen(shot = shot)
        val out = ToolExecutor(FakeActions(), screen).execute(AgentTools.SEE_SCREEN, JSONObject())
        assertTrue(out.ok)
        assertSame(shot, out.screenshot)
        assertTrue(out.detail.contains("1080x2400"))
        assertEquals(1, screen.screenshotCalls)
    }

    @Test fun seeScreenWithoutScreenshotFails() = runBlocking<Unit> {
        val screen = FakeScreen(shot = null)
        val out = ToolExecutor(FakeActions(), screen).execute(AgentTools.SEE_SCREEN, JSONObject())
        assertFalse(out.ok)
        assertNull(out.screenshot)
        assertTrue(out.detail.contains("Ekran görüntüsü alınamadı"))
    }

    @Test fun screenToolsRequireAccessibilityService() = runBlocking<Unit> {
        val screen = FakeScreen(isAvailable = false)
        val executor = ToolExecutor(FakeActions(), screen)
        val calls = listOf(
            AgentTools.TAP to args("x" to 10, "y" to 20),
            AgentTools.SWIPE to args("x1" to 1, "y1" to 2, "x2" to 3, "y2" to 4),
            AgentTools.TYPE_TEXT to args("text" to "merhaba"),
            AgentTools.PRESS_KEY to args("key" to "back")
        )
        for ((tool, toolArgs) in calls) {
            val out = executor.execute(tool, toolArgs)
            assertFalse("$tool erişilebilirlik kapalıyken başarılı olmamalı", out.ok)
            assertTrue("$tool mesajı erişilebilirliği anmalı", out.detail.contains("Erişilebilirlik servisi kapalı"))
        }
        assertTrue(screen.taps.isEmpty())
        assertTrue(screen.swipes.isEmpty())
        assertTrue(screen.typed.isEmpty())
        assertTrue(screen.keys.isEmpty())
    }

    @Test fun tapValidatesCoordinatesAndDispatches() = runBlocking<Unit> {
        val screen = FakeScreen()
        val executor = ToolExecutor(FakeActions(), screen)
        val missing = executor.execute(AgentTools.TAP, args("x" to 10))
        assertFalse(missing.ok)
        assertTrue(missing.detail.contains("x ve y sayı olarak gerekli"))
        assertTrue(screen.taps.isEmpty())

        val ok = executor.execute(AgentTools.TAP, args("x" to 120.5, "y" to 240.25))
        assertTrue(ok.ok)
        assertTrue(ok.captureAfter)
        assertEquals(listOf(120.5f to 240.25f), screen.taps)

        val failed = ToolExecutor(FakeActions(), FakeScreen(tapResult = false))
            .execute(AgentTools.TAP, args("x" to 1, "y" to 2))
        assertFalse(failed.ok)
        assertFalse(failed.captureAfter)
        assertTrue(failed.detail.contains("Dokunma uygulanamadı"))
    }

    @Test fun swipePassesDurationAndDefaultsTo300ms() = runBlocking<Unit> {
        val screen = FakeScreen()
        val executor = ToolExecutor(FakeActions(), screen)
        val missing = executor.execute(AgentTools.SWIPE, args("x1" to 1, "y1" to 2, "x2" to 3))
        assertFalse(missing.ok)
        assertTrue(missing.detail.contains("x1, y1, x2, y2 sayı olarak gerekli"))
        assertTrue(screen.swipes.isEmpty())

        val ok = executor.execute(AgentTools.SWIPE, args("x1" to 1, "y1" to 2, "x2" to 3, "y2" to 4))
        assertTrue(ok.ok)
        assertTrue(ok.captureAfter)
        executor.execute(AgentTools.SWIPE, args("x1" to 1, "y1" to 2, "x2" to 3, "y2" to 4, "duration_ms" to 750))
        assertEquals(
            listOf(SwipeCall(1f, 2f, 3f, 4f, 300L), SwipeCall(1f, 2f, 3f, 4f, 750L)),
            screen.swipes
        )

        val failed = ToolExecutor(FakeActions(), FakeScreen(swipeResult = false))
            .execute(AgentTools.SWIPE, args("x1" to 1, "y1" to 2, "x2" to 3, "y2" to 4))
        assertFalse(failed.ok)
        assertTrue(failed.detail.contains("Kaydırma uygulanamadı"))
    }

    @Test fun typeTextRejectsBlankAndDispatches() = runBlocking<Unit> {
        val screen = FakeScreen()
        val executor = ToolExecutor(FakeActions(), screen)
        val blank = executor.execute(AgentTools.TYPE_TEXT, args("text" to "   "))
        assertFalse(blank.ok)
        assertTrue(blank.detail.contains("text boş olamaz"))
        assertTrue(screen.typed.isEmpty())

        val ok = executor.execute(AgentTools.TYPE_TEXT, args("text" to "merhaba dünya"))
        assertTrue(ok.ok)
        assertTrue(ok.captureAfter)
        assertEquals(listOf("merhaba dünya"), screen.typed)

        val failed = ToolExecutor(FakeActions(), FakeScreen(typeResult = false))
            .execute(AgentTools.TYPE_TEXT, args("text" to "x"))
        assertFalse(failed.ok)
        assertTrue(failed.detail.contains("Metin yazılamadı"))
    }

    @Test fun pressKeyDispatchesKeyAndReportsFailure() = runBlocking<Unit> {
        val screen = FakeScreen()
        val ok = ToolExecutor(FakeActions(), screen).execute(AgentTools.PRESS_KEY, args("key" to "home"))
        assertTrue(ok.ok)
        assertTrue(ok.captureAfter)
        assertEquals(listOf("home"), screen.keys)

        val failed = ToolExecutor(FakeActions(), FakeScreen(keyResult = false))
            .execute(AgentTools.PRESS_KEY, args("key" to "back"))
        assertFalse(failed.ok)
        assertTrue(failed.detail.contains("Tuş uygulanamadı"))
    }

    @Test fun waitClampsDurationAndSleepsRequestedTime() = runBlocking<Unit> {
        val slept = mutableListOf<Long>()
        val sleep: suspend (Long) -> Unit = { ms -> slept += ms }
        val executor = ToolExecutor(FakeActions(), FakeScreen(), sleep)
        val long = executor.execute(AgentTools.WAIT, args("ms" to 99999))
        assertTrue(long.ok)
        assertTrue(long.captureAfter)
        assertEquals("""{"ok":true,"waited_ms":5000}""", long.detail)
        val negative = executor.execute(AgentTools.WAIT, args("ms" to -50))
        assertEquals("""{"ok":true,"waited_ms":0}""", negative.detail)
        val default = executor.execute(AgentTools.WAIT, JSONObject())
        assertEquals("""{"ok":true,"waited_ms":500}""", default.detail)
        assertEquals(listOf(5000L, 0L, 500L), slept)
    }

    @Test fun tapAndSwipeRejectNegativeAndOverflowCoordinates() = runBlocking<Unit> {
        val screen = FakeScreen()
        val executor = ToolExecutor(FakeActions(), screen)
        val negativeTap = executor.execute(AgentTools.TAP, args("x" to -1, "y" to 10))
        assertFalse(negativeTap.ok)
        assertTrue(negativeTap.detail.contains("x ve y sayı olarak gerekli"))
        val overflowTap = executor.execute(AgentTools.TAP, args("x" to 1e300, "y" to 10))
        assertFalse(overflowTap.ok)
        assertTrue(overflowTap.detail.contains("x ve y sayı olarak gerekli"))
        val negativeSwipe = executor.execute(AgentTools.SWIPE, args("x1" to 1, "y1" to 2, "x2" to -3, "y2" to 4))
        assertFalse(negativeSwipe.ok)
        assertTrue(negativeSwipe.detail.contains("x1, y1, x2, y2 sayı olarak gerekli"))
        val overflowSwipe = executor.execute(AgentTools.SWIPE, args("x1" to 1, "y1" to 2, "x2" to 3, "y2" to 1e300))
        assertFalse(overflowSwipe.ok)
        assertTrue(overflowSwipe.detail.contains("x1, y1, x2, y2 sayı olarak gerekli"))
        assertTrue(screen.taps.isEmpty())
        assertTrue(screen.swipes.isEmpty())
    }

    @Test fun malformedDeviceActionDetailIsReportedAsFailureNotCrash() = runBlocking<Unit> {
        val actions = FakeActions(openAppReply = "not json", answerCallReply = "{", openUrlReply = "")
        val executor = ToolExecutor(actions, FakeScreen())
        val app = executor.execute(AgentTools.OPEN_APP, args("label" to "X"))
        assertFalse(app.ok)
        assertFalse(app.captureAfter)
        assertFalse(executor.execute(AgentTools.ANSWER_CALL, JSONObject()).ok)
        assertFalse(executor.execute(AgentTools.OPEN_URL, args("url" to "https://x")).ok)
    }

    @Test fun unknownToolIsRejectedAndEscaped() = runBlocking<Unit> {
        val executor = ToolExecutor(FakeActions(), FakeScreen())
        val out = executor.execute("rm_rf", JSONObject())
        assertFalse(out.ok)
        assertNull(out.screenshot)
        assertFalse(out.captureAfter)
        assertTrue(out.detail.contains("Bilinmeyen araç"))

        val quoted = executor.execute("a\"b\nc", JSONObject())
        assertEquals("Bilinmeyen araç: a\"b c", JSONObject(quoted.detail).getString("error"))
    }
}
