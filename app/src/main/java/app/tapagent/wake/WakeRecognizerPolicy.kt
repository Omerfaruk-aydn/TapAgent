package app.tapagent.wake

/** Uyandırma için kullanılacak konuşma tanıma yolu. */
enum class WakeRecognizerMode {
    /** Cihaz-içi (çevrimdışı) tanıma: ses cihazdan çıkmaz. */
    ON_DEVICE,
    /** Cihazın varsayılan sistem tanıması: cihaz-içi yoksa/dil paketi eksikse/üst üste hata verirse yedek; ağ kullanabilir. */
    SYSTEM
}

/**
 * Uyandırma tanıma yolunun seçimi ve cihaz-içi tanımanın çalışmadığı durumlarda sistem tanımasına
 * düşme kararı. Android sınıflarına dokunmayan saf mantıktır; JVM birim testleriyle doğrulanır.
 */
object WakeRecognizerPolicy {
    /**
     * Cihaz-içi tanıma hiç "hazır" olamadan üst üste bu kadar hata verirse (ör. dil paketi yok,
     * oturum hemen düşüyor) sistem tanımasına düşülür. Tek tük hatalar yedek aramaz.
     */
    const val ON_DEVICE_FAILURE_LIMIT = 2

    /**
     * Cihaz-içi tanıma varsa onu (çevrimdışı, gizlilik dostu) seçer; yoksa sistem tanımasına düşer.
     * İkisi de yoksa null: cihazda hiçbir konuşma tanıma servisi yok demektir.
     */
    fun choose(onDeviceAvailable: Boolean, systemAvailable: Boolean): WakeRecognizerMode? = when {
        onDeviceAvailable -> WakeRecognizerMode.ON_DEVICE
        systemAvailable -> WakeRecognizerMode.SYSTEM
        else -> null
    }

    /**
     * Cihaz-içi tanıma dil paketi eksik/desteklenmiyor hatası verdiyse ya da hiç hazır olamadan
     * üst üste [consecutiveFailures] kez hata verdiysse ve sistem tanıması varsa sistem tanımasına
     * düşülür. Sistem modunda aynı durum tekrar yedek aramaz.
     */
    fun shouldFallBackToSystem(
        mode: WakeRecognizerMode,
        languageError: Boolean,
        systemAvailable: Boolean,
        consecutiveFailures: Int = 0
    ): Boolean = mode == WakeRecognizerMode.ON_DEVICE && systemAvailable &&
        (languageError || consecutiveFailures >= ON_DEVICE_FAILURE_LIMIT)
}
