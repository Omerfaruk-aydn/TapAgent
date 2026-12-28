package app.tapagent.wake

import android.speech.RecognizerIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Uyandırma tanıma intent eklerinin sözleşmesi:
 * - Dil, kısmi sonuç, en fazla 1 sonuç ve çağıran paket her modda konur.
 * - `EXTRA_PREFER_OFFLINE` yalnızca cihaz-içi modda konur; sistem yedeği ağ kullanabilmeli.
 * - Google tanıma servislerinin oturum biplerini susturduğu sanılan `MUTE_AUDIO_BEEPS` eki
 *   gönderilmez: cihazdaki servislerde `raw/failure` bipini susturmuyor, belgelenmiş bir ek
 *   değil (dex incelemesi + cihaz ölçümü). Bipler akış düzeyinde susturulur (ListeningSoundMuter).
 */
class WakeRecognizerIntentTest {

    @Test
    fun sistemModundaDilKismiSonucVeCagiranPaketKonurCevrimdisiZorlanmaz() {
        val extras = WakeRecognizerIntent.extras(WakeRecognizerMode.SYSTEM, "tr-TR", "app.tapagent")
        assertFalse(extras.containsKey(RecognizerIntent.EXTRA_PREFER_OFFLINE))
        assertEquals("tr-TR", extras[RecognizerIntent.EXTRA_LANGUAGE])
        assertEquals("tr-TR", extras[RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE])
        assertEquals(RecognizerIntent.LANGUAGE_MODEL_FREE_FORM, extras[RecognizerIntent.EXTRA_LANGUAGE_MODEL])
        assertEquals(true, extras[RecognizerIntent.EXTRA_PARTIAL_RESULTS])
        assertEquals(1, extras[RecognizerIntent.EXTRA_MAX_RESULTS])
        assertEquals("app.tapagent", extras[RecognizerIntent.EXTRA_CALLING_PACKAGE])
    }

    @Test
    fun cihazIciModdaCevrimdisiZorlamaEklenir() {
        val extras = WakeRecognizerIntent.extras(WakeRecognizerMode.ON_DEVICE, "tr-TR", "app.tapagent")
        assertEquals(true, extras[RecognizerIntent.EXTRA_PREFER_OFFLINE])
        assertEquals("tr-TR", extras[RecognizerIntent.EXTRA_LANGUAGE])
    }

    @Test
    fun googleBipSusturmaEkiGonderilmez() {
        for (mode in WakeRecognizerMode.values()) {
            val extras = WakeRecognizerIntent.extras(mode, "tr-TR", "app.tapagent")
            assertTrue(extras.keys.none { it.startsWith("com.google.recognition.extra.") })
            assertFalse(extras.containsKey("com.google.recognition.extra.MUTE_AUDIO_BEEPS"))
            assertTrue(extras.values.none { it == "com.google.recognition.extra.MUTE_AUDIO_BEEPS" })
        }
    }

    @Test
    fun ozelDilEtiketiVePaketAdiKorunur() {
        val extras = WakeRecognizerIntent.extras(WakeRecognizerMode.SYSTEM, "en-US", "com.example.app")
        assertEquals("en-US", extras[RecognizerIntent.EXTRA_LANGUAGE])
        assertEquals("en-US", extras[RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE])
        assertEquals("com.example.app", extras[RecognizerIntent.EXTRA_CALLING_PACKAGE])
    }
}
