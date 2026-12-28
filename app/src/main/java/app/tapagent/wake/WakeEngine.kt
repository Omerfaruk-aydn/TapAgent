package app.tapagent.wake

/** Uyandırma motorlarının ortak arayüzü: sistem konuşma tanıması ya da cihaz-içi Vosk modeli. */
interface WakeEngine {
    fun start()
    fun pause()
    fun stop()

    companion object {
        const val STATE_LISTENING = "listening"
        const val STATE_LISTENING_SYSTEM = "listening_system"
        const val STATE_LISTENING_LOCAL = "listening_local"
        const val STATE_WOKE = "woke"
        const val STATE_UNAVAILABLE = "unavailable"
        const val STATE_PERMISSION = "permission"
        const val STATE_LANGUAGE = "language"
        const val STATE_MODEL_ERROR = "model_error"
    }
}
