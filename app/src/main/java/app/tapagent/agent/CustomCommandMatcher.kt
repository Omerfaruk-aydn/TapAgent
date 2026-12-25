package app.tapagent.agent

import app.tapagent.data.CustomCommand
import app.tapagent.wake.TurkishText

/** Kullanıcının tanımladığı özel komut sözlerini konuşma metninde arar (modele gitmeden hızlı yol). */
object CustomCommandMatcher {
    fun match(text: String, commands: List<CustomCommand>): CustomCommand? {
        val spoken = TurkishText.tokens(text).map { it.folded }
        if (spoken.isEmpty()) return null
        for (command in commands) {
            val phrase = TurkishText.tokens(command.phrase).map { it.folded }
            if (phrase.isEmpty()) continue
            if (containsInOrder(spoken, phrase)) return command
        }
        return null
    }

    private fun containsInOrder(spoken: List<String>, phrase: List<String>): Boolean {
        if (phrase.size > spoken.size) return false
        for (start in 0..spoken.size - phrase.size) {
            var ok = true
            for (k in phrase.indices) {
                if (!TurkishText.tokenMatches(spoken[start + k], phrase[k])) {
                    ok = false
                    break
                }
            }
            if (ok) return true
        }
        return false
    }
}
