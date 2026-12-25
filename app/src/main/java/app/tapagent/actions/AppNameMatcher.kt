package app.tapagent.actions

import app.tapagent.wake.TurkishText

data class InstalledApp(val label: String, val packageName: String)

/** "youtube", "YouTube'u aç", "youtube music" gibi ifadeleri yüklü uygulama adlarıyla eşler. */
object AppNameMatcher {
    fun best(query: String, apps: List<InstalledApp>): InstalledApp? {
        val q = TurkishText.tokens(query).map { it.folded }
        if (q.isEmpty()) return null
        var bestApp: InstalledApp? = null
        var bestScore = 0
        for (app in apps) {
            val score = score(q, TurkishText.tokens(app.label).map { it.folded })
            if (score > bestScore) {
                bestScore = score
                bestApp = app
            }
        }
        return if (bestScore >= 70) bestApp else null
    }

    private fun score(q: List<String>, label: List<String>): Int {
        if (label.isEmpty()) return 0
        return when {
            q == label -> 100
            q.size > label.size && q.subList(0, label.size) == label -> 88
            label.size > q.size && label.subList(0, q.size) == q -> 85
            label.containsAll(q) -> 70 + (q.size * 10 / label.size)
            isFuzzySingle(q, label) -> 72
            else -> 0
        }
    }

    private fun isFuzzySingle(q: List<String>, label: List<String>): Boolean {
        if (q.size != 1 || label.size != 1) return false
        val a = q[0]
        val b = label[0]
        if (minOf(a.length, b.length) < 4) return false
        if (a.startsWith(b) || b.startsWith(a)) return true
        return kotlin.math.abs(a.length - b.length) <= 1 && TurkishText.levenshtein(a, b) <= 1
    }
}
