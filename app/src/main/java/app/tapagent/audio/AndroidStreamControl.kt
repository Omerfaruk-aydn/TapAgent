package app.tapagent.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.util.Log

/**
 * [ListeningSoundMuter.StreamControl] gerçek Android uygulaması.
 *
 * Akış: `USAGE_NOTIFICATION_EVENT` için platform eşlemesi ([AudioAttributes.getVolumeControlStream],
 * cihazda `STREAM_NOTIFICATION`) kullanılır; çözülemezse `STREAM_NOTIFICATION`a düşülür.
 *
 * Susturma iki aşamalıdır:
 * 1. [AudioManager.adjustStreamVolume] ile `ADJUST_MUTE`/`ADJUST_UNMUTE` (ses seviyesi değişmez,
 *    geri alma kayıpsızdır).
 * 2. Bazı ROM'lar uygulama için mute bayrağını işlemezse (`isStreamMute` false kalırsa) ses
 *    seviyesi 0'a çekilir ve önceki seviye saklanır; açarken yalnızca kullanıcı arada sesi
 *    yükseltmediyse eski seviyeye dönülür.
 *
 * Süreç susturma sırasında ölürse (çökme, force-stop) akış susturulmuş kalmasın diye durum
 * SharedPreferences'a yazılır; [healStale] bir sonraki açılışta bunu geri alır.
 */
class AndroidStreamControl(context: Context) : ListeningSoundMuter.StreamControl {
    private val app = context.applicationContext
    private val manager = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun beepStream(): Int {
        val mapped = try {
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
                .volumeControlStream
        } catch (t: Throwable) {
            Log.w(TAG, "bip akışı çözümlenemedi", t)
            0
        }
        return if (mapped > 0) mapped else AudioManager.STREAM_NOTIFICATION
    }

    override fun volume(stream: Int): Int = try {
        manager?.getStreamVolume(stream) ?: 0
    } catch (t: Throwable) {
        0
    }

    override fun isMuted(stream: Int): Boolean = try {
        manager?.isStreamMute(stream) ?: true
    } catch (t: Throwable) {
        true
    }

    override fun setMuted(stream: Int, muted: Boolean): Boolean {
        val am = manager ?: return false
        return try {
            if (muted) mute(am, stream) else unmute(am, stream)
        } catch (t: Throwable) {
            Log.w(TAG, "ses akışı değiştirilemedi stream=$stream muted=$muted", t)
            false
        }
    }

    private fun mute(am: AudioManager, stream: Int): Boolean {
        val before = am.getStreamVolume(stream)
        if (before <= 0 || am.isStreamMute(stream)) return false
        am.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, 0)
        if (am.isStreamMute(stream)) {
            remember(stream, SAVED_NONE)
        } else {
            // ADJUST_MUTE etkisiz kaldı: ses seviyesini 0'a çekip önceki seviyeyi sakla.
            am.setStreamVolume(stream, 0, 0)
            if (am.getStreamVolume(stream) != 0) {
                forget()
                Log.w(TAG, "bip akışı susturulamadı stream=$stream")
                return false
            }
            remember(stream, before)
        }
        Log.i(TAG, "bip akışı susturuldu stream=$stream")
        return true
    }

    private fun unmute(am: AudioManager, stream: Int): Boolean {
        val saved = prefs.getInt(KEY_SAVED_VOLUME, SAVED_NONE)
        val savedStream = prefs.getInt(KEY_STREAM, -1)
        if (saved >= 0 && savedStream == stream) {
            // Yalnızca kullanıcı arada sesi açmadıysa eski seviyeye dön.
            if (am.getStreamVolume(stream) <= 0) am.setStreamVolume(stream, saved, 0)
        } else {
            am.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, 0)
        }
        forget()
        Log.i(TAG, "bip akışı geri açıldı stream=$stream")
        return true
    }

    /**
     * Önceki bir süreçte (çökme, force-stop) yarıda kalan susturmayı geri alır.
     * Yalnızca servis çalışmıyorken çağrılmalıdır; canlı bir dinlemenin susturmasına dokunmaz
     * çünkü o durumda servis bu nesneyi kendisi yönetir.
     */
    fun healStale() {
        val stream = prefs.getInt(KEY_STREAM, -1)
        if (stream <= 0) return
        val am = manager
        if (am == null) {
            forget()
            return
        }
        try {
            val saved = prefs.getInt(KEY_SAVED_VOLUME, SAVED_NONE)
            if (saved >= 0) {
                if (am.getStreamVolume(stream) <= 0) am.setStreamVolume(stream, saved, 0)
            } else {
                am.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, 0)
            }
            Log.i(TAG, "önceki oturumdan kalan susturma geri alındı stream=$stream")
        } catch (t: Throwable) {
            Log.w(TAG, "kalan susturma geri alınamadı stream=$stream", t)
        }
        forget()
    }

    private fun remember(stream: Int, savedVolume: Int) {
        prefs.edit().putInt(KEY_STREAM, stream).putInt(KEY_SAVED_VOLUME, savedVolume).commit()
    }

    private fun forget() {
        prefs.edit().remove(KEY_STREAM).remove(KEY_SAVED_VOLUME).commit()
    }

    companion object {
        private const val TAG = "TapAgentAudio"
        private const val PREFS_NAME = "tapagent_audio"
        private const val KEY_STREAM = "muted_stream"
        private const val KEY_SAVED_VOLUME = "saved_volume"
        private const val SAVED_NONE = -1
    }
}
