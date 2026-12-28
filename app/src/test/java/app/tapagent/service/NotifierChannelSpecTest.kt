package app.tapagent.service

import android.app.NotificationManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * Sonuç bildirimleri her komutta varsayılan bildirim sesini ("dıdın") çalıyordu: eski "results"
 * kanalı IMPORTANCE_DEFAULT ile oluşturulmuştu ve aynı kimlikle yeniden oluşturmak eski sesli
 * ayarları geri getirir. Sessiz sonuç kanalının sözleşmesi bu testte sabitlenir.
 */
class NotifierChannelSpecTest {

    @Test
    fun sonucKanaliSessizVeDusukOnemlidir() {
        val spec = Notifier.resultsChannelSpec()
        assertEquals(Notifier.CHANNEL_RESULTS, spec.id)
        assertEquals(NotificationManager.IMPORTANCE_LOW, spec.importance)
        assertFalse("sonuç kanalı ses çalmamalı", spec.sound)
        assertFalse("sonuç kanalı titreşmemeli", spec.vibration)
    }

    @Test
    fun sonucKanaliEskiSesliKanaldanFarkliKimlikKullanir() {
        assertEquals("results_silent", Notifier.CHANNEL_RESULTS)
        assertEquals("results", Notifier.LEGACY_CHANNEL_RESULTS)
        assertNotEquals(Notifier.CHANNEL_RESULTS, Notifier.LEGACY_CHANNEL_RESULTS)
    }

    @Test
    fun dinlemeKanaliSonucKanalindanAyridir() {
        assertNotEquals(Notifier.CHANNEL_LISTENING, Notifier.CHANNEL_RESULTS)
    }
}
