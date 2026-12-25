package app.tapagent.actions

import app.tapagent.access.ScreenController
import app.tapagent.access.Screenshot
import app.tapagent.agent.AgentTools
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class RedTeam3Screen : ScreenController {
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

private class RedTeam3Actions : DeviceActions {
    override fun openApp(label: String): String = """{"ok":true}"""
    override fun openUrl(url: String): String = """{"ok":true}"""
    override fun answerCall(): String = """{"ok":true}"""
    override fun vibrate(pattern: LongArray) {}
}

/**
 * Red-team tur 3 (F12): `type_text` yalnızca boş olmayan gerçek dize kabul etmeli;
 * null / eksik / boşluk / sayı / nesne / dizi / boolean erişilebilirliğe ulaşmamalı.
 */
class ToolExecutorTypeRedTeam3Test {
    @Test fun typeTextRejectsNullMissingAndWhitespaceOnlyTextWithoutTouchingAccessibility() = runBlocking<Unit> {
        val rejected = listOf(
            "null" to JSONObject("""{"text":null}"""),
            "eksik" to JSONObject("""{}"""),
            "bos" to JSONObject("""{"text":""}"""),
            "bosluk" to JSONObject("""{"text":"   \t\n"}"""),
            "sifir-sayi" to JSONObject("""{"text":0}"""),
            "ondalik" to JSONObject("""{"text":3.14}"""),
            "ic-nesne" to JSONObject("""{"text":{"text":"x"}}"""),
            "ic-dizi" to JSONObject("""{"text":["x"]}"""),
            "yanlis-tip" to JSONObject("""{"text":false}""")
        )
        for ((label, args) in rejected) {
            val screen = RedTeam3Screen()
            val out = ToolExecutor(RedTeam3Actions(), screen).execute(AgentTools.TYPE_TEXT, args)
            assertFalse("$label: reddedilmeliydi (çıktı=${out.detail})", out.ok)
            assertTrue("$label: erişilebilirlik katmanına ulaştı: ${screen.typed}", screen.typed.isEmpty())
        }
    }

    @Test fun typeTextPassesValidStringThroughUntrimmed() = runBlocking<Unit> {
        val screen = RedTeam3Screen()
        val out = ToolExecutor(RedTeam3Actions(), screen)
            .execute(AgentTools.TYPE_TEXT, JSONObject("""{"text":"  merhaba dünya  "}"""))
        assertTrue("geçerli dize reddedildi: ${out.detail}", out.ok)
        assertEquals(listOf("  merhaba dünya  "), screen.typed)
    }

    @Test fun typeTextAcceptsSingleCharacterZeroString() = runBlocking<Unit> {
        val screen = RedTeam3Screen()
        val out = ToolExecutor(RedTeam3Actions(), screen)
            .execute(AgentTools.TYPE_TEXT, JSONObject("""{"text":"0"}"""))
        assertTrue("'0' dizesi reddedildi: ${out.detail}", out.ok)
        assertEquals(listOf("0"), screen.typed)
    }
}
