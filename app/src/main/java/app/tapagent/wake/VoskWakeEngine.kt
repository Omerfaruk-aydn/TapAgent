package app.tapagent.wake

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import app.tapagent.audio.PcmRecorder
import app.tapagent.speech.LocalSpeech
import app.tapagent.speech.VoskModelStore
import app.tapagent.speech.VoskTranscript
import org.vosk.Recognizer

/**
 * Uyandırma ifadesini cihaz-içi Vosk Türkçe modeliyle sürekli dinler.
 *
 * Tamamen çevrimdışıdır: ses cihazdan çıkmaz, sistem konuşma tanıma servisi kullanılmaz.
 * Worker iş parçacığı 16 kHz PCM parçalarını Vosk Recognizer'a besler; kısmi ve final metinler
 * [WakeGate]e iletilir. Uyandırma kararı verilince kayıt durdurulur ve onDecision çağrılır;
 * servis komut bitince [start] ile yeniden başlatır.
 */
class VoskWakeEngine(
    private val context: Context,
    private val wakePhrase: String,
    private val onDecision: (WakeDecision) -> Unit,
    private val onState: (String) -> Unit = {}
) : WakeEngine {
    private val main = Handler(Looper.getMainLooper())
    private val gate = WakeGate(wakePhrase, allowLastNameOnly = true)

    @Volatile
    private var desired = false

    @Volatile
    private var sessionId = 0

    // Aşağıdaki alanlar yalnızca ana iş parçacığında okunur/yazılır (worker sonuçları main.post ile döner).
    private var worker: Thread? = null
    private var retryTask: Runnable? = null
    private var tickerAlive = false
    private var ticker: Runnable? = null

    @Volatile
    private var activeRecorder: PcmRecorder? = null

    override fun start() {
        desired = true
        main.post {
            startTicker()
            startWorkerIfNeeded()
        }
    }

    override fun pause() {
        desired = false
        main.post {
            stopTicker()
            gate.reset()
            requestStopWorker()
        }
    }

    override fun stop() {
        desired = false
        main.post {
            stopTicker()
            gate.reset()
            requestStopWorker()
        }
    }

    private fun startTicker() {
        if (tickerAlive) return
        tickerAlive = true
        val r = object : Runnable {
            override fun run() {
                if (!tickerAlive) return
                if (desired) {
                    val decision = gate.tick(SystemClock.elapsedRealtime())
                    if (decision.directive == WakeDirective.COMMAND || decision.directive == WakeDirective.CAPTURE) {
                        handle(decision)
                    }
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

    private fun startWorkerIfNeeded() {
        if (!desired || worker != null || retryTask != null) return
        val sid = ++sessionId
        val t = Thread({ workerLoop(sid) }, "tapagent-vosk")
        t.isDaemon = true
        worker = t
        t.start()
    }

    /** Çalışan worker'ı geçersiz kılar ve kaydı durdurur; worker kendi kaynaklarını finally'de kapatır. */
    private fun requestStopWorker() {
        sessionId++
        cancelRetry()
        activeRecorder?.stop()
    }

    private fun isCurrent(sid: Int): Boolean = desired && sessionId == sid

    private fun postIfCurrent(sid: Int, block: () -> Unit) {
        main.post { if (isCurrent(sid)) block() }
    }

    private fun scheduleRetry() {
        if (!desired || retryTask != null) return
        val r = Runnable {
            retryTask = null
            if (desired) startWorkerIfNeeded()
        }
        retryTask = r
        main.postDelayed(r, RETRY_MS)
    }

    private fun cancelRetry() {
        retryTask?.let { main.removeCallbacks(it) }
        retryTask = null
    }

    private fun failEngine(state: String) {
        desired = false
        sessionId++
        cancelRetry()
        stopTicker()
        gate.reset()
        onState(state)
    }

    private fun workerLoop(sid: Int) {
        val dir = VoskModelStore.modelDir(context)
        if (!VoskModelStore.isInstalled(dir)) {
            postIfCurrent(sid) { failEngine(WakeEngine.STATE_MODEL_ERROR) }
            return
        }
        val recognizer: Recognizer = try {
            LocalSpeech.newRecognizer(dir)
        } catch (t: Throwable) {
            Log.w(TAG, "yerel model yüklenemedi", t)
            postIfCurrent(sid) { failEngine(WakeEngine.STATE_MODEL_ERROR) }
            return
        }
        val recorder = PcmRecorder()
        try {
            if (!recorder.start()) {
                postIfCurrent(sid) {
                    if (hasMicPermission()) scheduleRetry() else failEngine(WakeEngine.STATE_PERMISSION)
                }
                return
            }
            activeRecorder = recorder
            if (!isCurrent(sid)) return
            postIfCurrent(sid) {
                if (isCurrent(sid)) {
                    Log.i(TAG, "yerel uyandırma başladı (Vosk $MODEL_LABEL)")
                    onState(WakeEngine.STATE_LISTENING_LOCAL)
                }
            }
            val buffer = ByteArray(PcmRecorder.CHUNK_BYTES)
            while (isCurrent(sid)) {
                val n = try {
                    recorder.readChunk(buffer)
                } catch (t: Throwable) {
                    Log.w(TAG, "ses okunamadı", t)
                    -1
                }
                if (n <= 0) {
                    if (isCurrent(sid)) postIfCurrent(sid) { scheduleRetry() }
                    break
                }
                if (recognizer.acceptWaveForm(buffer, n)) {
                    val text = VoskTranscript.resultText(recognizer.getResult())
                    postIfCurrent(sid) { onFinalText(text, sid) }
                } else {
                    val partial = VoskTranscript.partialText(recognizer.getPartialResult())
                    if (partial.isNotEmpty()) postIfCurrent(sid) { onPartialText(partial, sid) }
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "yerel uyandırma döngüsü hatası", t)
            postIfCurrent(sid) { scheduleRetry() }
        } finally {
            if (activeRecorder === recorder) activeRecorder = null
            recorder.stop()
            LocalSpeech.closeRecognizer(recognizer)
            main.post {
                if (worker === Thread.currentThread()) {
                    worker = null
                    if (desired && retryTask == null) startWorkerIfNeeded()
                }
            }
        }
    }

    private fun onPartialText(text: String, sid: Int) {
        if (!isCurrent(sid)) return
        gate.onPartial(text, SystemClock.elapsedRealtime())
    }

    private fun onFinalText(text: String, sid: Int) {
        if (!isCurrent(sid)) return
        val decision = gate.onFinal(text, SystemClock.elapsedRealtime())
        if (decision.directive == WakeDirective.COMMAND || decision.directive == WakeDirective.CAPTURE) {
            handle(decision)
        }
    }

    private fun handle(decision: WakeDecision) {
        if (!desired) return
        desired = false
        gate.reset()
        stopTicker()
        requestStopWorker()
        onState(WakeEngine.STATE_WOKE)
        onDecision(decision)
    }

    private fun hasMicPermission(): Boolean = try {
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    } catch (t: Throwable) {
        false
    }

    companion object {
        private const val TAG = "TapAgentWake"
        private const val MODEL_LABEL = "tr"
        private const val TICK_MS = 100L
        private const val RETRY_MS = 1200L
    }
}
