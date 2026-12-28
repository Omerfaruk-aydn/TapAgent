package app.tapagent.service

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import app.tapagent.R
import app.tapagent.access.AccessibilityScreenController
import app.tapagent.access.TapAccessibilityService
import app.tapagent.actions.AndroidDeviceActions
import app.tapagent.actions.DeviceActions
import app.tapagent.agent.CustomCommandMatcher
import app.tapagent.agent.LatencyTrace
import app.tapagent.agent.TapAgent
import app.tapagent.audio.AndroidStreamControl
import app.tapagent.audio.CommandCapture
import app.tapagent.audio.ListeningSoundMuter
import app.tapagent.data.CustomAction
import app.tapagent.data.SettingsStore
import app.tapagent.wake.SpeechWakeEngine
import app.tapagent.wake.WakeDecision
import app.tapagent.wake.WakeDirective
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Ön plan (mikrofon) servisi: uyandırma kelimesini dinler, uyanınca komutu alır,
 * özel komut ya da ajan üzerinden cihaz eylemlerini çalıştırır ve sonucu bildirir.
 */
class TapAgentService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var store: SettingsStore
    private lateinit var notifier: Notifier
    private lateinit var actions: DeviceActions
    private val screen = AccessibilityScreenController()
    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    private var wakeEngine: SpeechWakeEngine? = null
    private var wakePhrase: String = ""
    private var commandJob: Job? = null
    private var listening = false
    private var foregroundStarted = false
    private var chargeReceiver: BroadcastReceiver? = null
    private var lastForegroundText: String? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val hidePointer = Runnable {
        if (!listening) TapAccessibilityService.instance?.setPointerActive(false)
    }
    private val soundControl by lazy { AndroidStreamControl(this) }
    private val soundMuter by lazy { ListeningSoundMuter(soundControl) }

    override fun onCreate() {
        super.onCreate()
        store = SettingsStore(this)
        soundControl.healStale()
        notifier = Notifier(this)
        actions = AndroidDeviceActions(this)
        isRunning = true
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action ?: ACTION_START) {
            ACTION_STOP -> shutdown()
            ACTION_RELOAD -> {
                if (store.load().wakeEnabled) {
                    if (ensureForeground(getString(R.string.notif_title_agent))) startWakeLoop()
                }
            }
            ACTION_TEST -> handleTest(intent?.getStringExtra(EXTRA_COMMAND).orEmpty())
            ACTION_START -> {
                if (ensureForeground(getString(R.string.starting_listening))) startWakeLoop()
            }
        }
        return START_NOT_STICKY
    }

    private fun ensureForeground(text: String): Boolean {
        if (!foregroundStarted) {
            try {
                startForeground(FG_ID, notifier.foreground(text), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                foregroundStarted = true
                lastForegroundText = text
            } catch (t: Throwable) {
                Log.e(TAG, "startForeground başarısız", t)
                shutdown()
                return false
            }
        } else {
            updateForeground(text)
        }
        return true
    }

    private fun updateForeground(text: String) {
        if (!foregroundStarted || text == lastForegroundText) return
        lastForegroundText = text
        notifier.updateForeground(FG_ID, text)
    }

    private fun startWakeLoop() {
        val settings = store.load()
        store.update { it.copy(wakeEnabled = true) }
        val phrase = settings.wakePhrase
        if (wakeEngine == null || wakePhrase != phrase) {
            wakeEngine?.stop()
            wakePhrase = phrase
            wakeEngine = SpeechWakeEngine(this, phrase, ::onWakeDecision, ::onWakeState)
        }
        listening = true
        showPointer()
        registerChargeReceiver()
        updateListenState()
    }

    private fun showPointer() {
        mainHandler.removeCallbacks(hidePointer)
        TapAccessibilityService.instance?.setPointerActive(true)
    }

    /** Komut bittikten sonra dinleme yoksa imleci kısa bir süre daha görünür tut. */
    private fun lingerPointer() {
        mainHandler.removeCallbacks(hidePointer)
        if (!listening) mainHandler.postDelayed(hidePointer, POINTER_LINGER_MS)
    }

    private fun updateListenState() {
        if (!listening) return
        val settings = store.load()
        if (settings.listenOnlyWhileCharging && !isCharging()) {
            wakeEngine?.pause()
            soundMuter.restore()
            updateForeground(getString(R.string.notif_waiting_charge))
        } else {
            soundMuter.mute()
            wakeEngine?.start()
            updateForeground(getString(R.string.notif_wake_text, settings.wakePhrase))
        }
    }

    private fun onWakeState(state: String) {
        when (state) {
            SpeechWakeEngine.STATE_WOKE -> updateForeground(getString(R.string.notif_woke))
            SpeechWakeEngine.STATE_LISTENING -> if (listening && commandJob?.isActive != true) {
                updateForeground(getString(R.string.notif_wake_text, store.load().wakePhrase))
            }
            SpeechWakeEngine.STATE_LISTENING_SYSTEM -> if (listening && commandJob?.isActive != true) {
                updateForeground(getString(R.string.notif_wake_text_system, store.load().wakePhrase))
            }
            SpeechWakeEngine.STATE_UNAVAILABLE -> updateForeground(getString(R.string.notif_error, getString(R.string.wake_error_unavailable)))
            SpeechWakeEngine.STATE_PERMISSION -> updateForeground(getString(R.string.notif_error, getString(R.string.wake_error_permission)))
            SpeechWakeEngine.STATE_LANGUAGE -> updateForeground(getString(R.string.notif_error, getString(R.string.wake_error_language)))
        }
    }

    private fun onWakeDecision(decision: WakeDecision) {
        if (!listening) return
        if (commandJob?.isActive == true) {
            updateListenState()
            return
        }
        val wakeAt = SystemClock.elapsedRealtime()
        actions.vibrate(longArrayOf(0, 25, 60, 25))
        commandJob = scope.launch {
            try {
                showPointer()
                val capture = decision.directive == WakeDirective.CAPTURE || decision.command.isBlank()
                val trace = LatencyTrace(if (capture) "ses" else "kısmi", wakeAt, SystemClock::elapsedRealtime)
                var text = decision.command.trim()
                if (capture) {
                    val settings = store.load()
                    val apiKey = store.apiKey()
                    if (apiKey.isBlank()) {
                        notifyResult(getString(R.string.need_api_key))
                        return@launch
                    }
                    updateForeground(getString(R.string.notif_woke))
                    trace.markCaptureStart()
                    val result = CommandCapture(settings, apiKey, http).capture()
                    trace.markCaptureEnd()
                    when (result) {
                        is CommandCapture.Result.Transcript -> text = result.text
                        is CommandCapture.Result.NoSpeech -> {
                            notifyResult(getString(R.string.speech_not_heard))
                            return@launch
                        }
                        is CommandCapture.Result.Failure -> {
                            notifyResult(getString(R.string.command_capture_failed, result.message))
                            return@launch
                        }
                    }
                }
                runCommand(text, trace)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                notifyResult(getString(R.string.generic_error, t.message ?: t.javaClass.simpleName))
            } finally {
                if (listening) updateListenState()
            }
        }
    }

    private fun handleTest(raw: String) {
        val text = raw.trim()
        if (!ensureForeground(getString(R.string.notif_title_agent))) return
        if (text.isEmpty()) {
            if (!listening) shutdown()
            return
        }
        if (commandJob?.isActive == true) {
            notifyResult(getString(R.string.busy))
            if (!listening) shutdown()
            return
        }
        commandJob = scope.launch {
            try {
                showPointer()
                val wakeAt = SystemClock.elapsedRealtime()
                runCommand(text, LatencyTrace("yazılı", wakeAt, SystemClock::elapsedRealtime))
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                notifyResult(getString(R.string.generic_error, t.message ?: t.javaClass.simpleName))
            } finally {
                if (!listening) {
                    lingerPointer()
                    shutdown()
                }
            }
        }
    }

    private suspend fun runCommand(text: String, trace: LatencyTrace) {
        val settings = store.load()
        val custom = CustomCommandMatcher.match(text, settings.customCommands)
        if (custom != null) {
            trace.markThinkStart()
            val detail = when (custom.action) {
                CustomAction.OPEN_APP -> actions.openApp(custom.target)
                CustomAction.OPEN_URL -> actions.openUrl(custom.target)
            }
            val ok = try {
                JSONObject(detail).optBoolean("ok", false)
            } catch (t: Throwable) {
                false
            }
            trace.markThinkEnd()
            val summary = if (ok) getString(R.string.custom_done, custom.phrase, custom.target)
            else getString(R.string.custom_failed, custom.phrase)
            finishCommand(text, ok, summary, trace)
            return
        }
        val apiKey = store.apiKey()
        if (apiKey.isBlank()) {
            trace.markThinkStart()
            trace.markThinkEnd()
            finishCommand(text, false, getString(R.string.need_api_key), trace)
            return
        }
        updateForeground(getString(R.string.notif_working, text))
        val result = TapAgent(
            settings, apiKey, http, screen, actions, trace,
            announce = { label -> TapAccessibilityService.instance?.showPointerLabel(label) }
        ).run(text)
        finishCommand(text, result.ok, result.summary, trace)
    }

    private fun finishCommand(command: String, ok: Boolean, summary: String, trace: LatencyTrace) {
        trace.finish()
        val traceText = trace.marks().format()
        store.setLastTrace(getString(R.string.trace_summary, command, summary) + "\n" + traceText)
        actions.vibrate(if (ok) longArrayOf(0, 30) else longArrayOf(0, 60, 70, 60))
        notifyResult(summary)
        Log.i(TAG, "TRACE $traceText")
    }

    private fun notifyResult(text: String) {
        try {
            notifier.result(getString(R.string.notif_title_agent), text)
        } catch (_: Throwable) {
        }
    }

    private fun isCharging(): Boolean = try {
        getSystemService(BatteryManager::class.java)?.isCharging ?: true
    } catch (t: Throwable) {
        true
    }

    private fun registerChargeReceiver() {
        if (chargeReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (listening && commandJob?.isActive != true) updateListenState()
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        try {
            ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            chargeReceiver = receiver
        } catch (t: Throwable) {
            Log.w(TAG, "şarj alıcısı kaydedilemedi", t)
        }
    }

    private fun unregisterChargeReceiver() {
        val receiver = chargeReceiver ?: return
        chargeReceiver = null
        try {
            unregisterReceiver(receiver)
        } catch (_: Throwable) {
        }
    }

    private fun shutdown() {
        val wasListening = listening
        listening = false
        if (wasListening) {
            store.update { it.copy(wakeEnabled = false) }
            mainHandler.removeCallbacks(hidePointer)
            TapAccessibilityService.instance?.setPointerActive(false)
        }
        commandJob?.cancel()
        commandJob = null
        wakeEngine?.stop()
        wakeEngine = null
        soundMuter.restore()
        unregisterChargeReceiver()
        if (foregroundStarted) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            foregroundStarted = false
        }
        lastForegroundText = null
        stopSelf()
    }

    override fun onDestroy() {
        val wasListening = listening
        listening = false
        if (wasListening) {
            mainHandler.removeCallbacks(hidePointer)
            TapAccessibilityService.instance?.setPointerActive(false)
        }
        wakeEngine?.stop()
        wakeEngine = null
        soundMuter.restore()
        unregisterChargeReceiver()
        if (wasListening) store.update { it.copy(wakeEnabled = false) }
        scope.cancel()
        isRunning = false
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "app.tapagent.action.START"
        const val ACTION_STOP = "app.tapagent.action.STOP"
        const val ACTION_TEST = "app.tapagent.action.TEST"
        const val ACTION_RELOAD = "app.tapagent.action.RELOAD"
        const val EXTRA_COMMAND = "command"
        private const val TAG = "TapAgent"
        private const val FG_ID = Notifier.FG_ID
        private const val POINTER_LINGER_MS = 2500L

        @Volatile
        var isRunning: Boolean = false
            private set
    }
}
