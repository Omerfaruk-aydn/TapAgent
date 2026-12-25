package app.tapagent.actions

import app.tapagent.access.ScreenController
import app.tapagent.access.Screenshot
import app.tapagent.agent.AgentTools
import kotlinx.coroutines.delay
import org.json.JSONObject

data class ToolOutcome(
    val ok: Boolean,
    val detail: String,
    val screenshot: Screenshot? = null,
    val captureAfter: Boolean = false
)

/** Modelin araç çağrılarını cihazdaki gerçek işlemlere çevirir. */
class ToolExecutor(
    private val actions: DeviceActions,
    private val screen: ScreenController,
    private val sleep: suspend (Long) -> Unit = { delay(it) }
) {
    suspend fun execute(name: String, args: JSONObject): ToolOutcome = when (name) {
        AgentTools.OPEN_APP -> {
            val detail = actions.openApp(args.optString("label").trim())
            val ok = detailOk(detail)
            ToolOutcome(ok, detail, captureAfter = ok)
        }
        AgentTools.ANSWER_CALL -> {
            val detail = actions.answerCall()
            ToolOutcome(detailOk(detail), detail)
        }
        AgentTools.OPEN_URL -> {
            val detail = actions.openUrl(args.optString("url"))
            ToolOutcome(detailOk(detail), detail)
        }
        AgentTools.SEE_SCREEN -> {
            val shot = screen.screenshot()
            if (shot == null) {
                ToolOutcome(false, """{"ok":false,"error":"Ekran görüntüsü alınamadı. Erişilebilirlik servisi açık mı?"}""")
            } else {
                ToolOutcome(true, """{"ok":true,"note":"Güncel ekran görüntüsü ektedir (${shot.width}x${shot.height} piksel)."}""", screenshot = shot)
            }
        }
        AgentTools.TAP -> {
            val x = coord(args.optDouble("x", Double.NaN))
            val y = coord(args.optDouble("y", Double.NaN))
            if (!screen.isAvailable) ToolOutcome(false, NO_ACCESSIBILITY)
            else if (x == null || y == null) {
                ToolOutcome(false, """{"ok":false,"error":"x ve y sayı olarak gerekli (0 veya daha büyük, sonlu)"}""")
            } else {
                val ok = screen.tap(x, y)
                ToolOutcome(ok, if (ok) """{"ok":true}""" else """{"ok":false,"error":"Dokunma uygulanamadı"}""", captureAfter = ok)
            }
        }
        AgentTools.SWIPE -> {
            val x1 = coord(args.optDouble("x1", Double.NaN))
            val y1 = coord(args.optDouble("y1", Double.NaN))
            val x2 = coord(args.optDouble("x2", Double.NaN))
            val y2 = coord(args.optDouble("y2", Double.NaN))
            if (!screen.isAvailable) ToolOutcome(false, NO_ACCESSIBILITY)
            else if (x1 == null || y1 == null || x2 == null || y2 == null) {
                ToolOutcome(false, """{"ok":false,"error":"x1, y1, x2, y2 sayı olarak gerekli (0 veya daha büyük, sonlu)"}""")
            } else {
                val ok = screen.swipe(x1, y1, x2, y2, args.optLong("duration_ms", 300L))
                ToolOutcome(ok, if (ok) """{"ok":true}""" else """{"ok":false,"error":"Kaydırma uygulanamadı"}""", captureAfter = ok)
            }
        }
        AgentTools.TYPE_TEXT -> {
            if (!screen.isAvailable) ToolOutcome(false, NO_ACCESSIBILITY)
            else {
                val raw = args.opt("text")
                when {
                    raw !is String -> ToolOutcome(false, """{"ok":false,"error":"text dize olarak gerekli"}""")
                    raw.isBlank() -> ToolOutcome(false, """{"ok":false,"error":"text boş olamaz"}""")
                    else -> {
                        val ok = screen.typeText(raw)
                        ToolOutcome(ok, if (ok) """{"ok":true}""" else """{"ok":false,"error":"Metin yazılamadı (odakta düzenlenebilir alan yok ya da alan şifreli)"}""", captureAfter = ok)
                    }
                }
            }
        }
        AgentTools.PRESS_KEY -> {
            if (!screen.isAvailable) ToolOutcome(false, NO_ACCESSIBILITY)
            else {
                val ok = screen.pressKey(args.optString("key"))
                ToolOutcome(ok, if (ok) """{"ok":true}""" else """{"ok":false,"error":"Tuş uygulanamadı. key: back|home|recents"}""", captureAfter = ok)
            }
        }
        AgentTools.WAIT -> {
            val ms = args.optLong("ms", 500L).coerceIn(0L, 5000L)
            sleep(ms)
            ToolOutcome(true, """{"ok":true,"waited_ms":$ms}""", captureAfter = true)
        }
        else -> ToolOutcome(false, """{"ok":false,"error":"Bilinmeyen araç: ${DeviceActions.escape(name)}"}""")
    }

    companion object {
        private const val NO_ACCESSIBILITY =
            """{"ok":false,"error":"Erişilebilirlik servisi kapalı. Ayarlar > Erişilebilirlik > TapAgent Ekran Kontrolü'nü aç."}"""

        /** Sonlu ve negatif olmayan koordinatı Float'a çevirir; aksi halde null. */
        private fun coord(value: Double): Float? {
            if (!value.isFinite() || value < 0.0) return null
            val f = value.toFloat()
            return if (f.isFinite()) f else null
        }

        /** Cihaz eylemlerinin JSON ayrıntısındaki "ok" alanını güvenli okur; bozuk gövde başarısızlıktır. */
        private fun detailOk(detail: String): Boolean = try {
            JSONObject(detail).optBoolean("ok", false)
        } catch (t: Throwable) {
            false
        }
    }
}
