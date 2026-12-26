package app.tapagent.wake

/** Uyandırma için kullanılacak konuşma tanıma yolu. */
enum class WakeRecognizerMode {
    /** Cihaz-içi (çevrimdışı) tanıma: ses cihazdan çıkmaz. */
    ON_DEVICE,
    /** Cihazın varsayılan sistem tanıması: cihaz-içi yoksa/dil paketi eksikse yedek; ağ kullanabilir. */
    SYSTEM
}

/**
 * Uyandırma tanıma yolunun seçimi ve cihaz-içi dil hatasında sistem tanımasına düşme kararı.
 * Android sınıflarına dokunmayan saf mantıktır; JVM birim testleriyle doğrulanır.
 */
object WakeRecognizerPolicy {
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
     * Cihaz-içi tanıma dil paketi eksik/ desteklenmiyor hatası verdiyse ve sistem tanıması varsa
     * bir kez sistem tanımasına düşülür. Sistem modunda aynı hata tekrar yedek aramaz.
     */
    fun shouldFallBackToSystem(
        mode: WakeRecognizerMode,
        languageError: Boolean,
        systemAvailable: Boolean
    ): Boolean = mode == WakeRecognizerMode.ON_DEVICE && languageError && systemAvailable
}
