package app.tapagent.data

data class TapAgentSettings(
    val agentName: String = DEFAULT_AGENT_NAME,
    val wakePrefix: String = DEFAULT_WAKE_PREFIX,
    val decisionModel: String = DEFAULT_DECISION_MODEL,
    val realtimeModel: String = DEFAULT_REALTIME_MODEL,
    val chatBaseUrl: String = DEFAULT_CHAT_BASE_URL,
    val realtimeUrl: String = DEFAULT_REALTIME_URL,
    val wakeEnabled: Boolean = false,
    val listenOnlyWhileCharging: Boolean = false,
    val showAgentPointer: Boolean = true,
    val maxScreenSteps: Int = 8,
    val customCommands: List<CustomCommand> = emptyList()
) {
    /** "hey" + "Ahmet" -> "hey Ahmet". Ön ek boşsa yalnızca ad. */
    val wakePhrase: String
        get() = listOf(wakePrefix.trim(), agentName.trim()).filter { it.isNotEmpty() }.joinToString(" ")

    companion object {
        const val DEFAULT_AGENT_NAME = "Ahmet"
        const val DEFAULT_WAKE_PREFIX = "hey"
        const val DEFAULT_DECISION_MODEL = "deepseek-v4.1-flash"
        const val DEFAULT_REALTIME_MODEL = "qwen-audio-3.0-realtime-plus"
        const val DEFAULT_CHAT_BASE_URL = "https://token-plan.ap-southeast-1.maas.aliyuncs.com/compatible-mode/v1"
        const val DEFAULT_REALTIME_URL = "wss://token-plan.ap-southeast-1.maas.aliyuncs.com/api-ws/v1/realtime"
        const val MAX_SCREEN_STEPS_LIMIT = 20
    }
}
