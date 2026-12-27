package app.tapagent.wake

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log

/**
 * Uyandırma ifadesini cihazın kendi konuşma tanımasıyla sürekli dinler.
 * Önce cihaz-içi (çevrimdışı) tanıma kullanılır; cihaz-içi tanıma yoksa, dil paketi eksikse
 * ya da üst üste hata veriyorsa sistem tanımasına düşülür. Model APK'ya girmez; tanıma işletim
 * sisteminin servisinde yapılır.
 * Uyandırma duyulunca onDecision çağrılır ve motor duraklar; servis komut bitince start() ile devam ettirir.
 */
class SpeechWakeEngine(
    private val context: Context,
    private val wakePhrase: String,
    private val onDecision: (WakeDecision) -> Unit,
    private val onState: (String) -> Unit = {}
) {
    private val main = Handler(Looper.getMainLooper())
    private val gate = WakeGate(wakePhrase)
    private var recognizer: SpeechRecognizer? = null
    private var mode: WakeRecognizerMode? = null
    private var desired = false
    private var tickerAlive = false
    private var consecutiveErrors = 0
    private var restartTask: Runnable? = null
    private var ticker: Runnable? = null

    fun start() {
        desired = true
        main.post {
            if (!tickerAlive) startTicker()
            if (recognizer == null && restartTask == null) startRecognizer()
        }
    }

    fun pause() {
        desired = false
        main.post {
            cancelRestart()
            gate.reset()
            destroyRecognizer()
        }
    }

    fun stop() {
        desired = false
        main.post {
            cancelRestart()
            stopTicker()
            gate.reset()
            destroyRecognizer()
            mode = null
        }
    }

    private fun startTicker() {
        tickerAlive = true
        val r = object : Runnable {
            override fun run() {
                if (!tickerAlive) return
                val decision = gate.tick(SystemClock.elapsedRealtime())
                if (decision.directive == WakeDirective.COMMAND || decision.directive == WakeDirective.CAPTURE) {
                    handle(decision)
                }
                main.postDelayed(this, TICK_MS)
            }
        }
        ticker = r
        main.postDelayed(r, TICK_MS)
    }

    private fun stopTicker() {
        tickerAlive = false
        ticker?.let { main.removeCallbacks(it) }
        ticker = null
    }

    private fun startRecognizer() {
        if (!desired || recognizer != null) return
        val systemAvailable = isSystemRecognitionAvailable()
        var chosen = mode
        if (chosen == null) {
            val onDeviceAvailable = try {
                SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
            } catch (t: Throwable) {
                false
            }
            chosen = WakeRecognizerPolicy.choose(onDeviceAvailable, systemAvailable)
            if (chosen == null) {
                desired = false
                onState(STATE_UNAVAILABLE)
                return
            }
        }
        if (chosen == WakeRecognizerMode.SYSTEM && !systemAvailable) {
            desired = false
            onState(STATE_UNAVAILABLE)
            return
        }
        var rec = createRecognizer(chosen)
        if (rec == null && chosen == WakeRecognizerMode.ON_DEVICE && systemAvailable) {
            // Cihaz-içi tanıma oluşturulamadı; sistem tanımasına düş.
            chosen = WakeRecognizerMode.SYSTEM
            rec = createRecognizer(chosen)
        }
        if (rec == null) {
            scheduleRestart(1500)
            return
        }
        mode = chosen
        recognizer = rec
        rec.setRecognitionListener(listener)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, LANGUAGE_TAG)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, LANGUAGE_TAG)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            // Yalnızca cihaz-içi modda çevrimdışına zorla; sistem yedeği ağ kullanabilmeli.
            if (chosen == WakeRecognizerMode.ON_DEVICE) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        }
        try {
            rec.startListening(intent)
        } catch (t: Throwable) {
            destroyRecognizer()
            if (chosen == WakeRecognizerMode.ON_DEVICE && systemAvailable) {
                mode = WakeRecognizerMode.SYSTEM
                scheduleRestart(0)
            } else {
                scheduleRestart(1200)
            }
        }
    }

    private fun createRecognizer(mode: WakeRecognizerMode): SpeechRecognizer? = try {
        when (mode) {
            WakeRecognizerMode.ON_DEVICE -> SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            WakeRecognizerMode.SYSTEM -> SpeechRecognizer.createSpeechRecognizer(context)
        }
    } catch (t: Throwable) {
        null
    }

    private fun isSystemRecognitionAvailable(): Boolean = try {
        SpeechRecognizer.isRecognitionAvailable(context)
    } catch (t: Throwable) {
        false
    }

    private fun scheduleRestart(delayMs: Long) {
        if (!desired) return
        cancelRestart()
        val r = Runnable {
            restartTask = null
            startRecognizer()
        }
        restartTask = r
        main.postDelayed(r, delayMs)
    }

    private fun cancelRestart() {
        restartTask?.let { main.removeCallbacks(it) }
        restartTask = null
    }

    private fun destroyRecognizer() {
        val rec = recognizer ?: return
        recognizer = null
        try {
            rec.cancel()
        } catch (_: Throwable) {
        }
        try {
            rec.destroy()
        } catch (_: Throwable) {
        }
    }

    private fun handle(decision: WakeDecision) {
        gate.reset()
        desired = false
        cancelRestart()
        destroyRecognizer()
        onState(STATE_WOKE)
        onDecision(decision)
    }

    private fun firstResult(bundle: Bundle?): String? {
        val list = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return null
        return list.firstOrNull { it.isNotBlank() }?.trim()
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            if (recognizer == null) return
            consecutiveErrors = 0
            if (desired) {
                onState(if (mode == WakeRecognizerMode.SYSTEM) STATE_LISTENING_SYSTEM else STATE_LISTENING)
            }
        }

        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}

        override fun onPartialResults(partialResults: Bundle?) {
            if (recognizer == null) return
            val text = firstResult(partialResults) ?: return
            gate.onPartial(text, SystemClock.elapsedRealtime())
        }

        override fun onResults(results: Bundle?) {
            if (recognizer == null) return
            val text = firstResult(results).orEmpty()
            val now = SystemClock.elapsedRealtime()
            val decision = gate.onFinal(text, now)
            if (decision.directive == WakeDirective.COMMAND || decision.directive == WakeDirective.CAPTURE) {
                handle(decision)
                return
            }
            gate.reset()
            destroyRecognizer()
            if (desired) scheduleRestart(QUIET_RESTART_MS)
        }

        override fun onError(error: Int) {
            if (recognizer == null) return
            if (gate.isArmed) {
                val decision = gate.onFinal("", SystemClock.elapsedRealtime())
                if (decision.directive == WakeDirective.COMMAND || decision.directive == WakeDirective.CAPTURE) {
                    handle(decision)
                    return
                }
            }
            if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                desired = false
                destroyRecognizer()
                onState(STATE_PERMISSION)
                return
            }
            val quiet = error == SpeechRecognizer.ERROR_NO_MATCH ||
                error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
            val languageError = error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE
            if (!quiet) consecutiveErrors++
            val current = mode
            if (current != null && WakeRecognizerPolicy.shouldFallBackToSystem(
                    current,
                    languageError = languageError,
                    systemAvailable = isSystemRecognitionAvailable(),
                    consecutiveFailures = consecutiveErrors
                )
            ) {
                // Cihaz-içi tanıma çalışmıyor (dil paketi yok ya da oturum üst üste hata veriyor):
                // sistem tanımasına düş. Sistem yedeği ağ kullanabilir.
                Log.i(TAG, "uyandırma: cihaz-içi tanıma hatası (kod=$error), sistem tanımasına düşülüyor")
                mode = WakeRecognizerMode.SYSTEM
                consecutiveErrors = 0
                gate.reset()
                destroyRecognizer()
                if (desired) scheduleRestart(0)
                return
            }
            if (languageError) {
                Log.i(TAG, "uyandırma: dil hatası (kod=$error, mod=$current)")
                desired = false
                destroyRecognizer()
                onState(STATE_LANGUAGE)
                return
            }
            destroyRecognizer()
            if (!desired) return
            if (quiet) {
                consecutiveErrors = 0
                scheduleRestart(QUIET_RESTART_MS)
            } else {
                Log.i(TAG, "uyandırma: hata (kod=$error, mod=$current, ardışık=$consecutiveErrors)")
                scheduleRestart(minOf(3000L, 250L * (1L shl minOf(consecutiveErrors, 4))))
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    companion object {
        private const val TAG = "TapAgentWake"
        const val STATE_LISTENING = "listening"
        const val STATE_LISTENING_SYSTEM = "listening_system"
        const val STATE_WOKE = "woke"
        const val STATE_UNAVAILABLE = "unavailable"
        const val STATE_PERMISSION = "permission"
        const val STATE_LANGUAGE = "language"
        const val LANGUAGE_TAG = "tr-TR"
        private const val TICK_MS = 100L
        private const val QUIET_RESTART_MS = 90L
    }
}
