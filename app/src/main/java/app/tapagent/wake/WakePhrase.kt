package app.tapagent.wake

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/**
 * Türkçe metni karşılaştırmaya uygun biçime indirger:
 * küçük harf (tr), aksan/çengel işaretleri atılır, noktasız ı -> i.
 * "Hey, Ahmet!" -> "hey" + "ahmet"; "İŞE GİT" -> "ise" + "git".
 */
object TurkishText {
    private val TR = Locale.forLanguageTag("tr")
    private val TOKEN = Regex("""[\p{L}\p{N}]+""")
    private val MARKS = Regex("""\p{Mn}+""")

    data class Token(val original: String, val folded: String, val start: Int, val endExclusive: Int)

    fun fold(text: String): String {
        val lower = text.lowercase(TR)
        val stripped = Normalizer.normalize(lower, Normalizer.Form.NFD).replace(MARKS, "")
        return stripped.replace('\u0131', 'i')
    }

    fun tokens(text: String): List<Token> = TOKEN.findAll(text).map { m ->
        Token(m.value, fold(m.value), m.range.first, m.range.last + 1)
    }.toList()

    fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            val swap = prev
            prev = cur
            cur = swap
        }
        return prev[b.length]
    }

    /** İki kelime eşleşiyor mu: birebir ya da (en az 4 harfli kelimelerde) tek harf farkı. */
    fun tokenMatches(a: String, b: String): Boolean {
        if (a == b) return true
        if (minOf(a.length, b.length) < 4) return false
        if (abs(a.length - b.length) > 1) return false
        return levenshtein(a, b) <= 1
    }
}

data class WakeMatch(val matched: Boolean, val remainder: String) {
    companion object {
        val None = WakeMatch(false, "")
    }
}

/** Konuşma metninde "hey ahmet" gibi uyandırma ifadesini arar; kalan metni döndürür. */
object WakePhraseMatcher {
    private val LEADING_PUNCTUATION = charArrayOf(',', ':', ';', '-', '\u2014', '.', '!', '?')

    fun match(text: String, wakePhrase: String): WakeMatch {
        val phrase = TurkishText.tokens(wakePhrase)
        if (phrase.isEmpty() || text.isBlank()) return WakeMatch.None
        val tokens = TurkishText.tokens(text)
        if (tokens.isEmpty()) return WakeMatch.None

        // Tek kelimeye birleşmiş hâl: "heyahmet youtube'u aç"
        if (phrase.size > 1) {
            val joined = phrase.joinToString("") { it.folded }
            for (i in tokens.indices) {
                if (tokens[i].folded == joined) {
                    return WakeMatch(true, remainderAfter(text, tokens, i))
                }
            }
        }

        if (tokens.size < phrase.size) return WakeMatch.None
        outer@ for (start in 0..tokens.size - phrase.size) {
            for (k in phrase.indices) {
                if (!TurkishText.tokenMatches(tokens[start + k].folded, phrase[k].folded)) continue@outer
            }
            return WakeMatch(true, remainderAfter(text, tokens, start + phrase.size - 1))
        }
        return WakeMatch.None
    }

    private fun remainderAfter(text: String, tokens: List<TurkishText.Token>, lastIndex: Int): String {
        val end = tokens[lastIndex].endExclusive
        if (end >= text.length) return ""
        return text.substring(end).trimStart(*LEADING_PUNCTUATION).trim()
    }
}
