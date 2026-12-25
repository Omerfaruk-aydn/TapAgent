package app.tapagent.wake

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WakePhraseTest {
    @Test fun foldsTurkishCharacters() {
        assertEquals("ise git", TurkishText.fold("İŞE GİT"))
        assertEquals("ciglik", TurkishText.fold("ÇIĞLIK"))
        assertEquals("youtube", TurkishText.fold("YouTube"))
    }

    @Test fun tokenizesWithOffsets() {
        val tokens = TurkishText.tokens("Hey, Ahmet! youtube'u aç")
        assertEquals(listOf("hey", "ahmet", "youtube", "u", "ac"), tokens.map { it.folded })
    }

    @Test fun levenshteinCountsEdits() {
        assertEquals(0, TurkishText.levenshtein("ahmet", "ahmet"))
        assertEquals(1, TurkishText.levenshtein("ahmet", "ahmett"))
        assertEquals(3, TurkishText.levenshtein("kitten", "sitting"))
        assertEquals(4, TurkishText.levenshtein("kitap", "kalem"))
    }

    @Test fun matchesWakePhraseAtStartAndReturnsRemainder() {
        val m = WakePhraseMatcher.match("Hey Ahmet YouTube'u aç", "hey Ahmet")
        assertTrue(m.matched)
        assertEquals("YouTube'u aç", m.remainder)
    }

    @Test fun matchesJoinedWakeWord() {
        val m = WakePhraseMatcher.match("Heyahmet youtube'u aç", "hey Ahmet")
        assertTrue(m.matched)
        assertEquals("youtube'u aç", m.remainder)
    }

    @Test fun matchesInMiddleAndToleratesOneLetterError() {
        val m = WakePhraseMatcher.match("lütfen hey ahmett youtube aç", "hey ahmet")
        assertTrue(m.matched)
        assertEquals("youtube aç", m.remainder)
    }

    @Test fun matchesWakeOnlyWithEmptyRemainder() {
        val m = WakePhraseMatcher.match("hey ahmet", "hey ahmet")
        assertTrue(m.matched)
        assertEquals("", m.remainder)
    }

    @Test fun rejectsUnrelatedSpeech() {
        assertFalse(WakePhraseMatcher.match("bugün hava çok güzel", "hey ahmet").matched)
        assertFalse(WakePhraseMatcher.match("", "hey ahmet").matched)
        assertFalse(WakePhraseMatcher.match("hey", "hey ahmet").matched)
    }
}
