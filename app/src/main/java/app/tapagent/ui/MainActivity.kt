package app.tapagent.ui

import android.Manifest
import android.animation.ValueAnimator
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import app.tapagent.R
import app.tapagent.access.TapAccessibilityService
import app.tapagent.audio.AndroidStreamControl
import app.tapagent.data.CustomAction
import app.tapagent.data.CustomCommand
import app.tapagent.data.SettingsStore
import app.tapagent.service.TapAgentService
import app.tapagent.speech.VoskModelStore
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

class MainActivity : AppCompatActivity() {
    private lateinit var store: SettingsStore
    private lateinit var statusText: TextView
    private lateinit var permissionStatus: TextView
    private lateinit var startStopButton: MaterialButton
    private lateinit var accessibilityButton: Button
    private lateinit var permissionsButton: Button
    private lateinit var agentNameInput: EditText
    private lateinit var wakePrefixInput: EditText
    private lateinit var wakePreview: TextView
    private lateinit var chargingOnlySwitch: MaterialSwitch
    private lateinit var agentPointerSwitch: MaterialSwitch
    private lateinit var apiKeyInput: EditText
    private lateinit var apiKeyLayout: TextInputLayout
    private lateinit var decisionModelInput: EditText
    private lateinit var realtimeModelInput: EditText
    private lateinit var chatBaseUrlInput: EditText
    private lateinit var realtimeUrlInput: EditText
    private lateinit var saveButton: Button
    private lateinit var testCommandInput: EditText
    private lateinit var sendTestButton: Button
    private lateinit var customCommandsContainer: LinearLayout
    private lateinit var customPhraseInput: EditText
    private lateinit var actionSpinner: Spinner
    private lateinit var customTargetInput: EditText
    private lateinit var addCustomButton: Button
    private lateinit var lastTraceText: TextView
    private lateinit var heroOrb: ImageView
    private lateinit var localModelStatus: TextView
    private lateinit var localModelProgress: LinearProgressIndicator
    private lateinit var localModelDownloadButton: MaterialButton
    private lateinit var localModelDeleteButton: MaterialButton
    private var downloadingModel = false
    private var downloadProgress = 0
    private var orbPulse: ValueAnimator? = null

    private val main = Handler(Looper.getMainLooper())
    private var refreshTask: Runnable? = null

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refreshUi()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        store = SettingsStore(this)
        // Önceki süreç çökme ya da force-stop ile öldüyse dinleme için kısılmış ses akışını geri aç.
        if (!TapAgentService.isRunning) AndroidStreamControl(this).healStale()
        applyInsets()
        bindViews()
        setupSpinner()
        setupListeners()
        loadSettingsIntoUi()
        renderCustomCommands(store.load().customCommands)
    }

    private fun applyInsets() {
        val root = findViewById<View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime() or WindowInsetsCompat.Type.displayCutout()
            )
            v.updatePadding(left = bars.left, top = bars.top, right = bars.right, bottom = bars.bottom)
            insets
        }
    }

    private fun bindViews() {
        statusText = findViewById(R.id.statusText)
        permissionStatus = findViewById(R.id.permissionStatus)
        startStopButton = findViewById(R.id.startStopButton)
        accessibilityButton = findViewById(R.id.accessibilityButton)
        permissionsButton = findViewById(R.id.permissionsButton)
        agentNameInput = findViewById(R.id.agentNameInput)
        wakePrefixInput = findViewById(R.id.wakePrefixInput)
        wakePreview = findViewById(R.id.wakePreview)
        chargingOnlySwitch = findViewById(R.id.chargingOnlySwitch)
        agentPointerSwitch = findViewById(R.id.agentPointerSwitch)
        apiKeyInput = findViewById(R.id.apiKeyInput)
        apiKeyLayout = findViewById(R.id.apiKeyLayout)
        decisionModelInput = findViewById(R.id.decisionModelInput)
        realtimeModelInput = findViewById(R.id.realtimeModelInput)
        chatBaseUrlInput = findViewById(R.id.chatBaseUrlInput)
        realtimeUrlInput = findViewById(R.id.realtimeUrlInput)
        saveButton = findViewById(R.id.saveButton)
        testCommandInput = findViewById(R.id.testCommandInput)
        sendTestButton = findViewById(R.id.sendTestButton)
        customCommandsContainer = findViewById(R.id.customCommandsContainer)
        customPhraseInput = findViewById(R.id.customPhraseInput)
        actionSpinner = findViewById(R.id.actionSpinner)
        customTargetInput = findViewById(R.id.customTargetInput)
        addCustomButton = findViewById(R.id.addCustomButton)
        lastTraceText = findViewById(R.id.lastTraceText)
        heroOrb = findViewById(R.id.heroOrb)
        heroOrb.setOnClickListener { onStartStop() }
        localModelStatus = findViewById(R.id.localModelStatus)
        localModelProgress = findViewById(R.id.localModelProgress)
        localModelDownloadButton = findViewById(R.id.localModelDownloadButton)
        localModelDeleteButton = findViewById(R.id.localModelDeleteButton)
    }

    private fun setupSpinner() {
        val adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            listOf(getString(R.string.custom_action_app), getString(R.string.custom_action_url))
        )
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        actionSpinner.adapter = adapter
    }

    private fun setupListeners() {
        startStopButton.setOnClickListener { onStartStop() }
        accessibilityButton.setOnClickListener { openAccessibilitySettings() }
        permissionsButton.setOnClickListener { requestMissingPermissions() }
        saveButton.setOnClickListener { saveSettings(silent = false) }
        addCustomButton.setOnClickListener { addCustomCommand() }
        sendTestButton.setOnClickListener { sendTestCommand() }
        testCommandInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendTestCommand()
                true
            } else false
        }
        agentNameInput.doAfterTextChanged { updateWakePreview() }
        wakePrefixInput.doAfterTextChanged { updateWakePreview() }
        localModelDownloadButton.setOnClickListener { confirmDownloadLocalModel() }
        localModelDeleteButton.setOnClickListener { confirmDeleteLocalModel() }
    }

    private fun loadSettingsIntoUi() {
        val s = store.load()
        agentNameInput.setText(s.agentName)
        wakePrefixInput.setText(s.wakePrefix)
        chargingOnlySwitch.isChecked = s.listenOnlyWhileCharging
        agentPointerSwitch.isChecked = s.showAgentPointer
        apiKeyInput.setText("")
        val hasKey = store.apiKey().isNotBlank()
        apiKeyLayout.hint = getString(if (hasKey) R.string.api_key_saved_hint else R.string.api_key_hint)
        apiKeyLayout.helperText = if (hasKey) getString(R.string.api_key_saved_help) else null
        decisionModelInput.setText(s.decisionModel)
        realtimeModelInput.setText(s.realtimeModel)
        chatBaseUrlInput.setText(s.chatBaseUrl)
        realtimeUrlInput.setText(s.realtimeUrl)
        updateWakePreview()
    }

    private fun updateWakePreview() {
        val name = agentNameInput.text.toString().trim()
        val prefix = wakePrefixInput.text.toString().trim()
        val phrase = listOf(prefix, name).filter { it.isNotEmpty() }.joinToString(" ")
        wakePreview.text = if (name.isEmpty()) getString(R.string.wake_preview_empty)
        else getString(R.string.wake_preview, phrase)
    }

    private fun saveSettings(silent: Boolean) {
        val current = store.load()
        store.save(
            current.copy(
                agentName = agentNameInput.text.toString().trim(),
                wakePrefix = wakePrefixInput.text.toString().trim(),
                decisionModel = decisionModelInput.text.toString().trim(),
                realtimeModel = realtimeModelInput.text.toString().trim(),
                chatBaseUrl = chatBaseUrlInput.text.toString().trim(),
                realtimeUrl = realtimeUrlInput.text.toString().trim(),
                listenOnlyWhileCharging = chargingOnlySwitch.isChecked,
                showAgentPointer = agentPointerSwitch.isChecked
            )
        )
        val key = apiKeyInput.text.toString().trim()
        if (key.isNotEmpty()) {
            store.setApiKey(key)
        }
        loadSettingsIntoUi()
        TapAccessibilityService.instance?.refreshPointerPreference()
        reloadServiceIfListening()
        if (!silent) Toast.makeText(this, R.string.saved, Toast.LENGTH_SHORT).show()
    }

    private fun reloadServiceIfListening() {
        if (TapAgentService.isRunning && store.load().wakeEnabled) {
            try {
                startService(Intent(this, TapAgentService::class.java).setAction(TapAgentService.ACTION_RELOAD))
            } catch (_: Throwable) {
            }
        }
    }

    private fun onStartStop() {
        if (TapAgentService.isRunning && store.load().wakeEnabled) {
            stopService(Intent(this, TapAgentService::class.java))
            main.postDelayed({ refreshUi() }, 300)
            return
        }
        if (!hasMic()) {
            Toast.makeText(this, R.string.need_mic_first, Toast.LENGTH_SHORT).show()
            requestMissingPermissions()
            return
        }
        if (store.load().wakePhrase.isBlank()) {
            Toast.makeText(this, R.string.wake_preview_empty, Toast.LENGTH_SHORT).show()
            return
        }
        saveSettings(silent = true)
        try {
            ContextCompat.startForegroundService(
                this,
                Intent(this, TapAgentService::class.java).setAction(TapAgentService.ACTION_START)
            )
        } catch (t: Throwable) {
            Toast.makeText(this, t.message ?: getString(R.string.start_failed), Toast.LENGTH_LONG).show()
        }
        main.postDelayed({ refreshUi() }, 400)
    }

    private fun sendTestCommand() {
        val text = testCommandInput.text.toString().trim()
        if (text.isEmpty()) return
        if (store.apiKey().isBlank()) {
            Toast.makeText(this, R.string.need_api_key, Toast.LENGTH_SHORT).show()
            return
        }
        if (!hasMic()) {
            Toast.makeText(this, R.string.need_mic_first, Toast.LENGTH_SHORT).show()
            requestMissingPermissions()
            return
        }
        saveSettings(silent = true)
        try {
            ContextCompat.startForegroundService(
                this,
                Intent(this, TapAgentService::class.java)
                    .setAction(TapAgentService.ACTION_TEST)
                    .putExtra(TapAgentService.EXTRA_COMMAND, text)
            )
            Toast.makeText(this, R.string.command_sent, Toast.LENGTH_SHORT).show()
            testCommandInput.setText("")
        } catch (t: Throwable) {
            Toast.makeText(this, t.message ?: getString(R.string.start_failed), Toast.LENGTH_LONG).show()
        }
    }

    private fun refreshUi() {
        val settings = store.load()
        val listening = TapAgentService.isRunning && settings.wakeEnabled
        if (listening) {
            statusText.text = getString(R.string.status_listening, settings.wakePhrase)
            startStopButton.text = getString(R.string.stop_listening)
        } else {
            statusText.text = getString(R.string.status_stopped)
            startStopButton.text = getString(R.string.start_listening)
        }
        startStopButton.setIconResource(if (listening) R.drawable.ic_stop else R.drawable.ic_mic)
        heroOrb.contentDescription = startStopButton.text
        pulseOrb(listening)
        statusText.setTextColor(
            MaterialColors.getColor(
                statusText,
                if (listening) com.google.android.material.R.attr.colorPrimary else com.google.android.material.R.attr.colorOnSurface
            )
        )
        permissionStatus.text = getString(
            R.string.permission_summary,
            mark(hasMic()),
            mark(hasNotifications()),
            mark(hasPhone()),
            mark(TapAccessibilityService.isReady())
        )
        val trace = store.lastTrace()
        lastTraceText.text = trace.ifBlank { getString(R.string.no_trace_yet) }
        refreshLocalModelUi()
    }

    private fun refreshLocalModelUi() {
        val installed = VoskModelStore.isInstalled(VoskModelStore.modelDir(this))
        localModelProgress.visibility = if (downloadingModel) View.VISIBLE else View.GONE
        if (downloadingModel) localModelProgress.setProgressCompat(downloadProgress, true)
        localModelDownloadButton.isEnabled = !downloadingModel
        localModelDownloadButton.visibility = if (installed || downloadingModel) View.GONE else View.VISIBLE
        localModelDeleteButton.visibility = if (installed && !downloadingModel) View.VISIBLE else View.GONE
        localModelStatus.text = when {
            downloadingModel -> getString(R.string.local_model_downloading, downloadProgress)
            installed -> getString(R.string.local_model_installed)
            else -> getString(R.string.local_model_missing)
        }
    }

    private fun confirmDownloadLocalModel() {
        if (downloadingModel) return
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.local_model_download_title)
            .setMessage(R.string.local_model_download_confirm)
            .setPositiveButton(R.string.local_model_download_confirm_ok) { _, _ -> downloadLocalModel() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun downloadLocalModel() {
        if (downloadingModel) return
        downloadingModel = true
        downloadProgress = 0
        refreshLocalModelUi()
        lifecycleScope.launch {
            val error = withContext(Dispatchers.IO) {
                try {
                    VoskModelStore.downloadAndInstall(this@MainActivity) { pct ->
                        main.post {
                            if (downloadingModel && pct != downloadProgress) {
                                downloadProgress = pct
                                refreshLocalModelUi()
                            }
                        }
                    }
                    null
                } catch (t: Throwable) {
                    t.message ?: t.javaClass.simpleName
                }
            }
            downloadingModel = false
            refreshLocalModelUi()
            if (error == null) {
                Toast.makeText(this@MainActivity, R.string.local_model_downloaded, Toast.LENGTH_SHORT).show()
                reloadServiceIfListening()
            } else {
                Toast.makeText(this@MainActivity, getString(R.string.local_model_failed, error), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun confirmDeleteLocalModel() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.local_model_delete_title)
            .setMessage(R.string.local_model_delete_confirm)
            .setPositiveButton(R.string.local_model_delete_action) { _, _ ->
                VoskModelStore.delete(VoskModelStore.modelDir(this))
                refreshLocalModelUi()
                Toast.makeText(this, R.string.local_model_deleted, Toast.LENGTH_SHORT).show()
                reloadServiceIfListening()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun mark(value: Boolean): String = if (value) "✓" else "✗"

    /** Dinlerken Joyride tarzı mavi küre hafifçe nabız atar; hareket azaltma açıksa sabit durur. */
    private fun pulseOrb(listening: Boolean) {
        if (listening) {
            if (orbPulse?.isStarted == true) return
            if (!ValueAnimator.areAnimatorsEnabled()) {
                heroOrb.scaleX = 1.05f
                heroOrb.scaleY = 1.05f
                return
            }
            orbPulse = ValueAnimator.ofFloat(1f, 1.05f).apply {
                duration = 1500L
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                interpolator = AccelerateDecelerateInterpolator()
                addUpdateListener {
                    val v = it.animatedValue as Float
                    heroOrb.scaleX = v
                    heroOrb.scaleY = v
                }
                start()
            }
        } else {
            orbPulse?.cancel()
            orbPulse = null
            heroOrb.scaleX = 1f
            heroOrb.scaleY = 1f
        }
    }

    private fun hasMic(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun hasPhone(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ANSWER_PHONE_CALLS) == PackageManager.PERMISSION_GRANTED

    private fun hasNotifications(): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun requestMissingPermissions() {
        val missing = mutableListOf<String>()
        if (!hasMic()) missing += Manifest.permission.RECORD_AUDIO
        if (Build.VERSION.SDK_INT >= 33 && !hasNotifications()) missing += Manifest.permission.POST_NOTIFICATIONS
        if (!hasPhone()) missing += Manifest.permission.ANSWER_PHONE_CALLS
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
            return
        }
        Toast.makeText(this, R.string.permissions_all_granted, Toast.LENGTH_SHORT).show()
        if (!TapAccessibilityService.isReady()) openAccessibilitySettings()
    }

    private fun openAccessibilitySettings() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (t: Throwable) {
            Toast.makeText(this, t.message ?: getString(R.string.start_failed), Toast.LENGTH_LONG).show()
        }
    }

    private fun addCustomCommand() {
        val phrase = customPhraseInput.text.toString().trim()
        val target = customTargetInput.text.toString().trim()
        if (phrase.isEmpty() || target.isEmpty()) {
            Toast.makeText(this, R.string.custom_required, Toast.LENGTH_SHORT).show()
            return
        }
        val urlAction = actionSpinner.selectedItemPosition == 1
        if (urlAction && !target.startsWith("http://") && !target.startsWith("https://")) {
            Toast.makeText(this, R.string.custom_url_scheme, Toast.LENGTH_SHORT).show()
            return
        }
        val command = CustomCommand(
            id = UUID.randomUUID().toString(),
            phrase = phrase,
            action = if (urlAction) CustomAction.OPEN_URL else CustomAction.OPEN_APP,
            target = target
        )
        val updated = store.update { it.copy(customCommands = it.customCommands + command) }
        renderCustomCommands(updated.customCommands)
        customPhraseInput.setText("")
        customTargetInput.setText("")
    }

    private fun renderCustomCommands(commands: List<CustomCommand>) {
        customCommandsContainer.removeAllViews()
        if (commands.isEmpty()) {
            val empty = TextView(this).apply {
                text = getString(R.string.no_custom_commands)
                textSize = 14f
                setTextColor(
                    MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant, android.graphics.Color.GRAY)
                )
            }
            customCommandsContainer.addView(empty)
            return
        }
        for (command in commands) {
            val row = layoutInflater.inflate(R.layout.item_custom_command, customCommandsContainer, false)
            row.findViewById<TextView>(R.id.cmdPhrase).text = "“${command.phrase}”"
            row.findViewById<TextView>(R.id.cmdTarget).text = when (command.action) {
                CustomAction.OPEN_APP -> getString(R.string.custom_app_label, command.target)
                CustomAction.OPEN_URL -> getString(R.string.custom_url_label, command.target)
            }
            row.findViewById<Button>(R.id.cmdDelete).setOnClickListener {
                val updated = store.update { it.copy(customCommands = it.customCommands.filterNot { c -> c.id == command.id }) }
                renderCustomCommands(updated.customCommands)
            }
            customCommandsContainer.addView(row)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
        val task = object : Runnable {
            override fun run() {
                refreshUi()
                main.postDelayed(this, 600)
            }
        }
        refreshTask = task
        main.postDelayed(task, 600)
    }

    override fun onPause() {
        refreshTask?.let { main.removeCallbacks(it) }
        refreshTask = null
        super.onPause()
    }

    override fun onDestroy() {
        orbPulse?.cancel()
        orbPulse = null
        super.onDestroy()
    }
}
