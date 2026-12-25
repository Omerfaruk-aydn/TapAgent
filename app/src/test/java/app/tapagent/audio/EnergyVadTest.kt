package app.tapagent.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class EnergyVadTest {
    private fun chunk(amplitude: Int, samples: Int = 1600): ByteArray {
        val out = ByteArray(samples * 2)
        for (i in 0 until samples) {
            out[i * 2] = (amplitude and 0xFF).toByte()
            out[i * 2 + 1] = ((amplitude shr 8) and 0xFF).toByte()
        }
        return out
    }

    @Test fun rmsMatchesAmplitude() {
        val pcm = chunk(1000)
        assertEquals(1000.0, EnergyVad.rms(pcm, pcm.size), 1.0)
    }

    @Test fun silenceEndsWithNoSpeech() {
        val vad = EnergyVad(startThreshold = 550.0, noSpeechMs = 1000)
        val quiet = chunk(20)
        assertEquals(VadSignal.WAITING, vad.onAudio(quiet, quiet.size, 0))
        assertEquals(VadSignal.WAITING, vad.onAudio(quiet, quiet.size, 500))
        assertEquals(VadSignal.END_NO_SPEECH, vad.onAudio(quiet, quiet.size, 1000))
    }

    @Test fun speechThenSilenceEndsSpeech() {
        val vad = EnergyVad(startThreshold = 550.0, silenceMs = 700, minSpeechMs = 120)
        val loud = chunk(2000)
        val quiet = chunk(10)
        assertEquals(VadSignal.SPEAKING, vad.onAudio(loud, loud.size, 0))
        assertEquals(VadSignal.SPEAKING, vad.onAudio(loud, loud.size, 200))
        assertEquals(VadSignal.SPEAKING, vad.onAudio(quiet, quiet.size, 400))
        assertEquals(VadSignal.SPEAKING, vad.onAudio(quiet, quiet.size, 800))
        assertEquals(VadSignal.END_SPEECH, vad.onAudio(quiet, quiet.size, 900))
    }

    @Test fun continuousSpeechEndsAtMaxDuration() {
        val vad = EnergyVad(startThreshold = 550.0, maxMs = 1000)
        val loud = chunk(2000)
        assertEquals(VadSignal.SPEAKING, vad.onAudio(loud, loud.size, 0))
        assertEquals(VadSignal.SPEAKING, vad.onAudio(loud, loud.size, 500))
        assertEquals(VadSignal.END_SPEECH, vad.onAudio(loud, loud.size, 1000))
    }
}
