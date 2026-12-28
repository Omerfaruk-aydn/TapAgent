package app.tapagent.agent

import android.util.Log
import app.tapagent.access.ScreenController
import app.tapagent.access.Screenshot
import app.tapagent.actions.DeviceActions
import app.tapagent.actions.ToolExecutor
import app.tapagent.actions.ToolOutcome
import app.tapagent.data.TapAgentSettings
import app.tapagent.net.Decision
import app.tapagent.net.DecisionClient
import app.tapagent.net.DecisionException
import app.tapagent.net.DecisionProtocol
import app.tapagent.net.ToolCall
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

data class AgentResult(val ok: Boolean, val summary: String, val trace: TraceMarks?)

/**
 * Metin komutunu DeepSeek-V4.1-Flash ile yürütür: araç çağrısı -> cihaz eylemi -> güncel ekran -> sonuç.
 * Ekran görüntüsü yalnızca araç sonucu gerektirdiğinde ya da see_screen çağrıldığında eklenir.
 */
class TapAgent(
    private val settings: TapAgentSettings,
    private val apiKey: String,
    private val http: OkHttpClient,
    private val screen: ScreenController,
    private val actions: DeviceActions,
    private val trace: LatencyTrace,
    private val settleMs: Long = 350,
    private val decide: suspend (JSONArray, JSONArray, () -> Unit) -> Decision = { messages, tools, onFirstToken ->
        DecisionClient(
            baseUrl = settings.chatBaseUrl,
            apiKey = apiKey,
            model = settings.decisionModel,
            http = http,
            onFirstToken = onFirstToken
        ).complete(messages, tools)
    },
    /** İmleç etiketi gibi ilerleme bildirimleri; platform katmanı bağlar, testler boş bırakır. */
    private val announce: (String) -> Unit = {}
) {
    private val executor = ToolExecutor(actions, screen)

    suspend fun run(command: String): AgentResult {
        val messages = JSONArray()
            .put(DecisionProtocol.systemMessage(systemPrompt()))
            .put(DecisionProtocol.userMessage(command))
        val tools = AgentTools.schema()
        var steps = 0
        var rounds = 0
        var emptyReplies = 0
        val maxRounds = settings.maxScreenSteps + 6
        val startedAt = System.nanoTime()
        return try {
            while (true) {
                currentCoroutineContext().ensureActive()
                if (++rounds > maxRounds) {
                    return result(false, "Adım sınırı aşıldı, görev tamamlanamadı.", startedAt, steps)
                }
                if (rounds == 1) trace.markThinkStart()
                val marked = booleanArrayOf(trace.firstTokenAt != null)
                val onFirstToken = {
                    if (!marked[0]) {
                        marked[0] = true
                        trace.markFirstToken()
                    }
                }
                val decision = decide(messages, tools, onFirstToken)
                val roundMs = (System.nanoTime() - startedAt) / 1_000_000
                Log.i(TAG, "tur=$rounds süre=${roundMs}ms çağrılar=" + decision.toolCalls.joinToString(",") { it.name }.ifEmpty { "yok" })

                if (decision.toolCalls.isEmpty()) {
                    if (decision.content.isNotBlank()) {
                        return result(true, decision.content, startedAt, steps)
                    }
                    if (++emptyReplies > 1) {
                        return result(false, "Model boş yanıt döndürdü.", startedAt, steps)
                    }
                    messages.put(DecisionProtocol.userMessage("Yanıtın boştu. Kullanıcıya kısa bir sonuç özeti yaz."))
                    continue
                }
                emptyReplies = 0
                messages.put(DecisionProtocol.assistantMessage(decision.content, decision.toolCalls))

                var directShot: Screenshot? = null
                var needFreshShot = false
                val singleCall = decision.toolCalls.size == 1
                for (call in decision.toolCalls) {
                    if (call.name == AgentTools.FINISH) {
                        val summary = parseArgs(call.arguments).optString("summary").trim()
                            .ifBlank { decision.content.trim().ifBlank { "Tamamlandı." } }
                        return result(true, summary, startedAt, steps)
                    }
                    if (steps >= settings.maxScreenSteps) {
                        messages.put(
                            DecisionProtocol.toolResult(
                                call.id,
                                """{"ok":false,"error":"Adım sınırına ulaşıldı. Elindeki bilgiyle finish çağır."}"""
                            )
                        )
                        continue
                    }
                    steps++
                    when (call.name) {
                        AgentTools.OPEN_APP -> announce("Uygulama açılıyor…")
                        AgentTools.OPEN_URL -> announce("Bağlantı açılıyor…")
                        AgentTools.ANSWER_CALL -> announce("Arama cevaplanıyor…")
                    }
                    val outcome = executor.execute(call.name, parseArgs(call.arguments))
                    if (singleCall) {
                        val summary = fastPathSummary(call, outcome)
                        if (summary != null) {
                            return result(true, summary, startedAt, steps)
                        }
                    }
                    if (outcome.screenshot != null) directShot = outcome.screenshot
                    if (outcome.captureAfter) needFreshShot = true
                    messages.put(DecisionProtocol.toolResult(call.id, outcome.detail))
                }

                var attached = directShot
                if (attached == null && needFreshShot) {
                    delay(settleMs)
                    attached = screen.screenshot()
                }
                if (attached != null) {
                    val text = "Güncel ekran görüntüsü (gerçek çözünürlük ${attached.width}x${attached.height} piksel; " +
                        "dokunma ve kaydırma koordinatları bu piksel uzayındadır)."
                    val b64 = Base64.getEncoder().encodeToString(attached.jpeg)
                    AgentContext.putScreenshot(messages, text, "image/jpeg", b64)
                }
            }
            @Suppress("UNREACHABLE_CODE")
            AgentResult(false, "Beklenmeyen döngü sonu.", trace.marks())
        } catch (e: CancellationException) {
            throw e
        } catch (e: DecisionException) {
            result(false, "Model hatası: ${e.message}", startedAt, steps)
        } catch (t: Throwable) {
            result(false, "Beklenmeyen hata: ${t.message ?: t.javaClass.simpleName}", startedAt, steps)
        }
    }

    private fun result(ok: Boolean, summary: String, startedAt: Long, steps: Int): AgentResult {
        trace.markThinkEnd()
        val totalMs = (System.nanoTime() - startedAt) / 1_000_000
        Log.i(TAG, "bitti ok=$ok toplam=${totalMs}ms adım=$steps özet=${summary.take(120)}")
        return AgentResult(ok, summary, trace.marks())
    }

    /**
     * Tek adımlık terminal eylem başarılıysa ikinci model turunu (ekran görüntüsü + karar) beklemeden bitirir:
     * open_app -> "<Uygulama> açıldı.", answer_call -> "Arama cevaplandı.". Başarısızlıkta null döner; model
     * araç sonucunu görüp yeniden dener ya da dürüstçe finish çağırır. Birden çok araç çağrılan turda uygulanmaz.
     */
    private fun fastPathSummary(call: ToolCall, outcome: ToolOutcome): String? = when (call.name) {
        AgentTools.OPEN_APP -> {
            if (!outcome.ok) null
            else {
                val opened = try {
                    JSONObject(outcome.detail).optString("opened").trim()
                } catch (t: Throwable) {
                    ""
                }
                val label = opened.ifBlank { parseArgs(call.arguments).optString("label").trim() }
                if (label.isBlank()) "Uygulama açıldı." else "$label açıldı."
            }
        }
        AgentTools.ANSWER_CALL -> if (outcome.ok) "Arama cevaplandı." else null
        AgentTools.OPEN_URL -> if (outcome.ok) "Bağlantı açıldı." else null
        else -> null
    }

    private fun parseArgs(raw: String): JSONObject = try {
        JSONObject(raw.ifBlank { "{}" })
    } catch (t: Throwable) {
        JSONObject()
    }

    private fun systemPrompt(): String = """
        Sen TapAgent adlı bir Android telefon ajanısın. Kullanıcının sesli komutunu telefondaki gerçek eylemlerle tamamlarsın.

        Kurallar:
        - Yüklü bir uygulamayı açmak için open_app kullan (label: uygulamanın görünen adı, ör. YouTube, WhatsApp, Ayarlar).
        - Komut yalnızca bir uygulamayı açmaktan ibaretse SADECE open_app çağır; başarılı olursa ajan otomatik biter ve kullanıcıya "<Uygulama> açıldı." denir. Uygulamayı açtıktan sonra ekranda işlem yapman gerekiyorsa aynı yanıtta open_app ile birlikte see_screen de çağır (ekran görüntüsü sonraki turda gelir). open_app başarısız olursa farklı bir adla yeniden dene ya da durumu finish ile bildir.
        - Çalan telefonu cevaplamak için answer_call kullan. Komut yalnızca aramayı cevaplamaksa SADECE answer_call çağır; başarılı olursa ajan otomatik biter ("Arama cevaplandı.").
        - Web adresi açmak için open_url kullan; komut yalnızca bir adres açmaktan ibaretse SADECE open_url çağır; başarılı olursa ajan otomatik biter ("Bağlantı açıldı.").
        - Ekranda gezinmek, dokunmak, yazı yazmak, kaydırmak gerekiyorsa önce see_screen ile ekranı gör; sonra tap / swipe / type_text / press_key kullan. Koordinatlar tüm ekranın gerçek piksel çözünürlüğündedir (görüntünün yanında bildirilir).
        - Bir işlem yaptıktan sonra ekran görüntüsü sana gönderilir; gerekirse buna göre devam et. Gereksiz adım atmadan en kısa yoldan sonuca ulaş.
        - Şifre alanlarına asla yazma. Ödeme, para transferi, silme gibi geri alınamaz işlemleri onaylamadan yapma.
        - İşin bitince ya da yapılamıyorsa mutlaka finish çağır. finish özeti kullanıcıya okunacak kadar kısa (1-2 cümle) ve dürüst olsun.
        - Yanıtların kullanıcının diliyle (Türkçe) olsun.
    """.trimIndent()

    companion object {
        private const val TAG = "TapAgent"
    }
}
