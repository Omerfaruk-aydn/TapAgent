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

/**
 * Uyandırma ifadesini cihazın kendi (çevrimdışı) konuşma tanımasıyla sürekli dinler.
 * Model APK'ya girmez; tanıma işletim sisteminin servisinde yapılır.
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
        val available = try {
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        } catch (t: Throwable) {
            false
        }
        if (!available) {
            desired = false
            onState(STATE_UNAVAILABLE)
            return
        }
        val rec = try {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        } catch (t: Throwable) {
            null
        }
        if (rec == null) {
            scheduleRestart(1500)
            return
        }
        recognizer = rec
        rec.setRecognitionListener(listener)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, LANGUAGE_TAG)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, LANGUAGE_TAG)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        }
        try {
            rec.startListening(intent)
        } catch (t: Throwable) {
            destroyRecognizer()
            scheduleRestart(1200)
        }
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
            if (desired) onState(STATE_LISTENING)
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
            when (error) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    desired = false
                    destroyRecognizer()
                    onState(STATE_PERMISSION)
                    return
                }
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> {
                    desired = false
                    destroyRecognizer()
                    onState(STATE_LANGUAGE)
                    return
                }
            }
            destroyRecognizer()
            if (!desired) return
            val quiet = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
            if (quiet) {
                consecutiveErrors = 0
                scheduleRestart(QUIET_RESTART_MS)
            } else {
                consecutiveErrors++
                scheduleRestart(minOf(3000L, 250L * (1L shl minOf(consecutiveErrors, 4))))
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    companion object {
        const val STATE_LISTENING = "listening"
        const val STATE_WOKE = "woke"
        const val STATE_UNAVAILABLE = "unavailable"
        const val STATE_PERMISSION = "permission"
        const val STATE_LANGUAGE = "language"
        const val LANGUAGE_TAG = "tr-TR"
        private const val TICK_MS = 100L
        private const val QUIET_RESTART_MS = 90L
    }
}
