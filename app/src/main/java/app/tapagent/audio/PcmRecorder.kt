package app.tapagent.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder

/** 16 kHz mono 16-bit PCM kaydı; bloklayan okuma çağıran iş parçacığında yapılır (IO). */
class PcmRecorder {
    @Volatile
    private var record: AudioRecord? = null

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuffer <= 0) return false
        val bufferSize = maxOf(minBuffer, CHUNK_BYTES * 4)
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )
        } catch (t: Throwable) {
            return false
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return false
        }
        try {
            rec.startRecording()
        } catch (t: Throwable) {
            rec.release()
            return false
        }
        if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            rec.release()
            return false
        }
        record = rec
        return true
    }

    /** out boyutunu dolduracak şekilde okur; hata olursa -1 döner. Başka iş parçacığından stop() çağrılırsa okuma kesilir. */
    fun readChunk(out: ByteArray): Int {
        val rec = record ?: return -1
        var offset = 0
        while (offset < out.size) {
            if (record !== rec) return -1
            val n = try {
                rec.read(out, offset, out.size - offset)
            } catch (t: Throwable) {
                return -1
            }
            if (n < 0) return -1
            if (n == 0) {
                if (record !== rec) return -1
                continue
            }
            offset += n
        }
        return offset
    }

    fun stop() {
        val rec = record
        record = null
        try {
            rec?.stop()
        } catch (_: Throwable) {
        }
        try {
            rec?.release()
        } catch (_: Throwable) {
        }
    }

    companion object {
        const val SAMPLE_RATE = 16000
        const val CHUNK_MS = 100
        const val CHUNK_BYTES = SAMPLE_RATE * 2 * CHUNK_MS / 1000
    }
}
