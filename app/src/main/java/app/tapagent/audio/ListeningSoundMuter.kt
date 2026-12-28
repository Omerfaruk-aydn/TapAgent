package app.tapagent.audio

/**
 * Dinleme sırasında konuşma tanıma servisinin oturum başına/sonuna çaldığı "bip" seslerini
 * susturur.
 *
 * Google tanıma servisleri (Speech Services by Google / GoogleTTSRecognitionService ve Android
 * System Intelligence / AiAiSpeechRecognitionService) biplerini `USAGE_NOTIFICATION_EVENT` ile
 * çalar; cihazda bu kullanım `AUDIO_STREAM_NOTIFICATION` akışına eşlenir (dumpsys
 * media.audio_policy: grup 7, stream AUDIO_STREAM_NOTIFICATION). Servislerde bipleri kapatacak
 * çalışan bir intent eki yoktur (bkz. WakeRecognizerIntent). Bu yüzden dinleme süresince akış
 * [StreamControl] üzerinden susturulur, dinleme bitince eski hâline döndürülür.
 *
 * Kurallar:
 * - Akış zaten susturulmuş ya da sesi 0'daysa dokunulmaz; böylece durunca kullanıcının kendi
 *   ayarı (sessiz mod, elle kısılmış bildirim sesi) geri açılmaz.
 * - [mute] birden çok kez çağrılsa da akış bir kez susturulur; [restore] yalnızca bu nesnenin
 *   gerçekten susturduğu akışı açar, iki kez çağrılırsa ikincisi hiçbir şey yapmaz.
 * - Susturma başarısız olursa (ör. ROM izin vermedi) hiçbir zaman açma çağrısı yapılmaz; sonraki
 *   [mute] yeniden dener.
 */
class ListeningSoundMuter(private val control: StreamControl) {

    /** Platformdan bağımsız ses akışı denetimi; testlerde sahtesi kullanılır. */
    interface StreamControl {
        /** Biplerin gittiği ses akışı (AudioManager.STREAM_*); çözülemezse <= 0. */
        fun beepStream(): Int
        fun volume(stream: Int): Int
        fun isMuted(stream: Int): Boolean
        /** Akışı susturur/açar; işlem gerçekleştiyse true. */
        fun setMuted(stream: Int, muted: Boolean): Boolean
    }

    private var mutedStream: Int? = null

    val isMuting: Boolean get() = mutedStream != null

    fun mute() {
        if (mutedStream != null) return
        val stream = control.beepStream()
        if (stream <= 0) return
        if (control.isMuted(stream) || control.volume(stream) <= 0) return
        if (control.setMuted(stream, true)) mutedStream = stream
    }

    fun restore() {
        val stream = mutedStream ?: return
        mutedStream = null
        control.setMuted(stream, false)
    }
}
