package app.tapagent.data

import android.content.Context
import android.content.SharedPreferences

/** Ayarlar SharedPreferences'ta; API anahtarı SecretStore (Keystore) içinde. */
class SettingsStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("tapagent_settings", Context.MODE_PRIVATE)
    private val secrets = SecretStore(context.applicationContext)

    fun load(): TapAgentSettings {
        val defaults = TapAgentSettings()
        return TapAgentSettings(
            agentName = prefs.getString(KEY_AGENT_NAME, null)?.takeIf { it.isNotBlank() } ?: defaults.agentName,
            wakePrefix = prefs.getString(KEY_WAKE_PREFIX, null) ?: defaults.wakePrefix,
            decisionModel = prefs.getString(KEY_DECISION_MODEL, null)?.takeIf { it.isNotBlank() } ?: defaults.decisionModel,
            realtimeModel = prefs.getString(KEY_REALTIME_MODEL, null)?.takeIf { it.isNotBlank() } ?: defaults.realtimeModel,
            chatBaseUrl = prefs.getString(KEY_CHAT_BASE_URL, null)?.takeIf { it.isNotBlank() } ?: defaults.chatBaseUrl,
            realtimeUrl = prefs.getString(KEY_REALTIME_URL, null)?.takeIf { it.isNotBlank() } ?: defaults.realtimeUrl,
            wakeEnabled = prefs.getBoolean(KEY_WAKE_ENABLED, defaults.wakeEnabled),
            listenOnlyWhileCharging = prefs.getBoolean(KEY_CHARGING_ONLY, defaults.listenOnlyWhileCharging),
            showAgentPointer = prefs.getBoolean(KEY_SHOW_POINTER, defaults.showAgentPointer),
            maxScreenSteps = prefs.getInt(KEY_MAX_STEPS, defaults.maxScreenSteps)
                .coerceIn(1, TapAgentSettings.MAX_SCREEN_STEPS_LIMIT),
            customCommands = CustomCommandCodec.decode(prefs.getString(KEY_CUSTOM_COMMANDS, null))
        )
    }

    fun save(settings: TapAgentSettings) {
        prefs.edit()
            .putString(KEY_AGENT_NAME, settings.agentName.trim().ifEmpty { TapAgentSettings.DEFAULT_AGENT_NAME })
            .putString(KEY_WAKE_PREFIX, settings.wakePrefix.trim())
            .putString(KEY_DECISION_MODEL, settings.decisionModel.trim().ifEmpty { TapAgentSettings.DEFAULT_DECISION_MODEL })
            .putString(KEY_REALTIME_MODEL, settings.realtimeModel.trim().ifEmpty { TapAgentSettings.DEFAULT_REALTIME_MODEL })
            .putString(KEY_CHAT_BASE_URL, settings.chatBaseUrl.trim().trimEnd('/').ifEmpty { TapAgentSettings.DEFAULT_CHAT_BASE_URL })
            .putString(KEY_REALTIME_URL, settings.realtimeUrl.trim().ifEmpty { TapAgentSettings.DEFAULT_REALTIME_URL })
            .putBoolean(KEY_WAKE_ENABLED, settings.wakeEnabled)
            .putBoolean(KEY_CHARGING_ONLY, settings.listenOnlyWhileCharging)
            .putBoolean(KEY_SHOW_POINTER, settings.showAgentPointer)
            .putInt(KEY_MAX_STEPS, settings.maxScreenSteps.coerceIn(1, TapAgentSettings.MAX_SCREEN_STEPS_LIMIT))
            .putString(KEY_CUSTOM_COMMANDS, CustomCommandCodec.encode(settings.customCommands))
            .apply()
    }

    fun update(transform: (TapAgentSettings) -> TapAgentSettings): TapAgentSettings {
        val next = transform(load())
        save(next)
        return load()
    }

    fun apiKey(): String = secrets.get(SECRET_API_KEY)

    fun setApiKey(key: String) = secrets.put(SECRET_API_KEY, key.trim())

    fun lastTrace(): String = prefs.getString(KEY_LAST_TRACE, "").orEmpty()

    fun setLastTrace(text: String) {
        prefs.edit().putString(KEY_LAST_TRACE, text.take(500)).apply()
    }

    companion object {
        private const val KEY_AGENT_NAME = "agent_name"
        private const val KEY_WAKE_PREFIX = "wake_prefix"
        private const val KEY_DECISION_MODEL = "decision_model"
        private const val KEY_REALTIME_MODEL = "realtime_model"
        private const val KEY_CHAT_BASE_URL = "chat_base_url"
        private const val KEY_REALTIME_URL = "realtime_url"
        private const val KEY_WAKE_ENABLED = "wake_enabled"
        private const val KEY_CHARGING_ONLY = "charging_only"
        private const val KEY_SHOW_POINTER = "show_agent_pointer"
        private const val KEY_MAX_STEPS = "max_steps"
        private const val KEY_CUSTOM_COMMANDS = "custom_commands"
        private const val KEY_LAST_TRACE = "last_trace"
        private const val SECRET_API_KEY = "api_key"
    }
}
