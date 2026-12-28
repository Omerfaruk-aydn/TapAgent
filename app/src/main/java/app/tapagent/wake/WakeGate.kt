package app.tapagent.wake

enum class WakeDirective { NONE, WAIT, COMMAND, CAPTURE }

data class WakeDecision(val directive: WakeDirective, val command: String = "", val reason: String = "") {
    companion object {
        val None = WakeDecision(WakeDirective.NONE)
        val Wait = WakeDecision(WakeDirective.WAIT)
    }
}

/**
 * Uyandırma ifadesi duyulduktan sonra komut metnini toplar.
 *
 * - "hey ahmet youtube'u aç"  -> kısmi sonuçlarda kalan kısım sabitlenince COMMAND
 * - "hey ahmet"               -> final sonuçta kalan yoksa CAPTURE (mikrofon realtime ASR'a devredilir)
 * - Konuşma tanıma servisi kısmi sonuç vermeden final verirse bile COMMAND/CAPTURE üretilir.
 */
class WakeGate(
    private val wakePhrase: String,
    private val quietMs: Long = 1200,
    private val pauseMs: Long = 1500,
    private val allowLastNameOnly: Boolean = false
) {
    // Küçük yerel modeller kısa ön eki düşürebilir ("hey ahmet" -> "ahmet"). Yerel motorda
    // çok kelimeli ifadenin son kelimesi (ad) tek başına duyulunca da uyan.
    private val nameOnlyPhrase: String? =
        if (allowLastNameOnly) TurkishText.tokens(wakePhrase).takeIf { it.size > 1 }?.last()?.original else null

    private fun findMatch(text: String): WakeMatch {
        val full = WakePhraseMatcher.match(text, wakePhrase)
        if (full.matched || nameOnlyPhrase == null) return full
        return WakePhraseMatcher.match(text, nameOnlyPhrase)
    }

    private var armed = false
    private var armedAt = 0L
    private var remainder = ""
    private var remainderAt = 0L

    val isArmed: Boolean get() = armed
    val currentRemainder: String get() = remainder

    fun onPartial(text: String, nowMs: Long): WakeDecision {
        val match = findMatch(text)
        if (!match.matched) return if (armed) WakeDecision.Wait else WakeDecision.None
        if (!armed) {
            armed = true
            armedAt = nowMs
            remainder = ""
            remainderAt = 0L
        }
        val next = match.remainder.trim()
        if (next.isNotEmpty() && next != remainder) {
            remainder = next
            remainderAt = nowMs
        }
        return WakeDecision.Wait
    }

    fun onFinal(text: String, nowMs: Long): WakeDecision {
        val match = findMatch(text)
        if (!armed) {
            if (!match.matched) return WakeDecision.None
            val rest = match.remainder.trim()
            return if (rest.isNotEmpty()) WakeDecision(WakeDirective.COMMAND, rest, "final")
            else WakeDecision(WakeDirective.CAPTURE, "", "final-wake-only")
        }
        if (match.matched) {
            val rest = match.remainder.trim()
            if (rest.isNotEmpty()) return WakeDecision(WakeDirective.COMMAND, rest, "final")
            if (remainder.isNotEmpty()) return WakeDecision(WakeDirective.COMMAND, remainder, "final-partial")
            return WakeDecision(WakeDirective.CAPTURE, "", "final-wake-only")
        }
        if (remainder.isNotEmpty()) return WakeDecision(WakeDirective.COMMAND, remainder, "final-revised")
        return WakeDecision(WakeDirective.CAPTURE, "", "final-revised-empty")
    }

    fun tick(nowMs: Long): WakeDecision {
        if (!armed) return WakeDecision.None
        if (remainder.isNotEmpty()) {
            return if (nowMs - remainderAt >= quietMs)
                WakeDecision(WakeDirective.COMMAND, remainder, "quiet")
            else WakeDecision.Wait
        }
        return if (nowMs - armedAt >= pauseMs)
            WakeDecision(WakeDirective.CAPTURE, "", "pause")
        else WakeDecision.Wait
    }

    fun reset() {
        armed = false
        armedAt = 0L
        remainder = ""
        remainderAt = 0L
    }
}
