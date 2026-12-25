package app.tapagent.audio

import kotlin.math.sqrt

enum class VadSignal { WAITING, SPEAKING, END_SPEECH, END_NO_SPEECH }

/**
 * Enerji tabanlı konuşma etkinliği algılayıcı. 16 kHz mono 16-bit PCM parçalarını yer.
 * Sessizlik zemini uyarlanır; konuşma bitince END_SPEECH, hiç konuşma yoksa END_NO_SPEECH döner.
 */
class EnergyVad(
    private val startThreshold: Double = 550.0,
    private val silenceMs: Long = 700,
    private val noSpeechMs: Long = 6000,
    private val maxMs: Long = 12000,
    private val minSpeechMs: Long = 120
) {
    private var startedAt = -1L
    private var speechStartedAt = -1L
    private var lastVoiceAt = -1L
    private var noiseFloor = 120.0

    val speaking: Boolean get() = speechStartedAt >= 0

    fun threshold(): Double = maxOf(startThreshold, noiseFloor * 3.0)

    fun onAudio(pcm: ByteArray, length: Int, nowMs: Long): VadSignal {
        if (startedAt < 0) startedAt = nowMs
        val level = rms(pcm, length)
        val limit = threshold()
        if (!speaking) {
            if (level >= limit) {
                speechStartedAt = nowMs
                lastVoiceAt = nowMs
                return VadSignal.SPEAKING
            }
            noiseFloor = (noiseFloor * 0.95 + level * 0.05).coerceAtMost(startThreshold * 0.6)
            return if (nowMs - startedAt >= noSpeechMs) VadSignal.END_NO_SPEECH else VadSignal.WAITING
        }
        if (level >= limit) lastVoiceAt = nowMs
        val speechFor = nowMs - speechStartedAt
        if (speechFor >= maxMs) return VadSignal.END_SPEECH
        if (nowMs - lastVoiceAt >= silenceMs && speechFor >= minSpeechMs) return VadSignal.END_SPEECH
        return VadSignal.SPEAKING
    }

    companion object {
        /** little-endian 16-bit işaretli PCM örneklerinin karekök ortalama karesi. */
        fun rms(pcm: ByteArray, length: Int): Double {
            val samples = minOf(length, pcm.size) / 2
            if (samples <= 0) return 0.0
            var sum = 0.0
            for (i in 0 until samples) {
                val lo = pcm[i * 2].toInt() and 0xFF
                val hi = pcm[i * 2 + 1].toInt()
                val sample = (hi shl 8) or lo
                sum += sample.toDouble() * sample
            }
            return sqrt(sum / samples)
        }
    }
}
