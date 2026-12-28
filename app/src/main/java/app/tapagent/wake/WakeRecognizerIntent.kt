package app.tapagent.wake

import android.content.Intent
import android.speech.RecognizerIntent

/**
 * Uyandırma için [RecognizerIntent] eklerinin saf hesabı.
 *
 * Not: Google'ın konuşma tanıma servisleri (Speech Services by Google / GoogleTTSRecognitionService
 * ve Android System Intelligence / AiAiSpeechRecognitionService) her tanıma oturumunun başında ve
 * hatayla sonunda kısa bipler çalar. Cihazdaki APK dex incelemesi ve cihaz ölçümü, bu bipleri
 * susturan çalışan bir intent eki olmadığını gösterdi:
 * `com.google.recognition.extra.MUTE_AUDIO_BEEPS` yalnızca `raw/open` ve `raw/success` biplerini
 * bir kapıya bağlar, `raw/failure` bipini hiç etkilemez ve belgelenmiş bir ek değildir.
 * Bu yüzden bipler [app.tapagent.audio.ListeningSoundMuter] ile ses akışı düzeyinde susturulur;
 * burada yalnızca dil, kısmi sonuç, en fazla sonuç ve gerekirse çevrimdışı zorlama ekleri kurulur.
 */
object WakeRecognizerIntent {
    /**
     * [mode] için RecognizerIntent ekleri. Yalnızca cihaz-içi modda çevrimdışı zorlanır
     * ([RecognizerIntent.EXTRA_PREFER_OFFLINE]); sistem yedeği ağ kullanabilmeli.
     */
    fun extras(mode: WakeRecognizerMode, languageTag: String, callingPackage: String): Map<String, Any> {
        val extras = linkedMapOf<String, Any>(
            RecognizerIntent.EXTRA_LANGUAGE_MODEL to RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
            RecognizerIntent.EXTRA_LANGUAGE to languageTag,
            RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE to languageTag,
            RecognizerIntent.EXTRA_PARTIAL_RESULTS to true,
            RecognizerIntent.EXTRA_MAX_RESULTS to 1,
            RecognizerIntent.EXTRA_CALLING_PACKAGE to callingPackage
        )
        if (mode == WakeRecognizerMode.ON_DEVICE) extras[RecognizerIntent.EXTRA_PREFER_OFFLINE] = true
        return extras
    }

    /** [extras] haritasını [intent]e tipli olarak yazar. */
    fun applyTo(intent: Intent, mode: WakeRecognizerMode, languageTag: String, callingPackage: String) {
        for ((key, value) in extras(mode, languageTag, callingPackage)) {
            when (value) {
                is Boolean -> intent.putExtra(key, value)
                is Int -> intent.putExtra(key, value)
                is String -> intent.putExtra(key, value)
            }
        }
    }
}
