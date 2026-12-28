package app.tapagent.speech

import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.io.IOException

/**
 * Vosk [Model]ini süreç içinde önbelleğe alır ve [Recognizer] ömürlerini sayar.
 *
 * Model yüklemek pahalıdır (onlarca MB bellek, ~1 s); uyandırma döngüsü uyandıktan sonra modeli
 * yeniden kullanır. Açık tanıyıcı varken [release] çağrılsa bile Model, son tanıyıcı kapanana
 * kadar serbest bırakılmaz; böylece çalışan tanıyıcının altından model çekilmez.
 */
object LocalSpeech {
    const val SAMPLE_RATE = 16000f

    private var loaded: Model? = null
    private var loadedPath: String? = null
    private var openRecognizers = 0
    private var releasePending = false

    @Synchronized
    @Throws(IOException::class)
    fun newRecognizer(dir: File): Recognizer {
        val path = dir.absolutePath
        var model = loaded
        if (model == null || loadedPath != path) {
            if (openRecognizers > 0) throw IOException("Model değiştirilemedi: tanıyıcı açık")
            try {
                loaded?.close()
            } catch (_: Throwable) {
            }
            loaded = null
            loadedPath = null
            LibVosk.setLogLevel(LogLevel.WARNINGS)
            model = Model(path)
            loaded = model
            loadedPath = path
        }
        releasePending = false
        val recognizer = Recognizer(model, SAMPLE_RATE)
        openRecognizers++
        return recognizer
    }

    @Synchronized
    fun closeRecognizer(recognizer: Recognizer) {
        try {
            recognizer.close()
        } catch (_: Throwable) {
        } finally {
            openRecognizers = (openRecognizers - 1).coerceAtLeast(0)
            releaseModelIfIdle()
        }
    }

    /** Servis kapanırken çağrılır; açık tanıyıcı varsa Model son tanıyıcı kapanınca bırakılır. */
    @Synchronized
    fun release() {
        releasePending = true
        releaseModelIfIdle()
    }

    @Synchronized
    fun isLoaded(): Boolean = loaded != null

    private fun releaseModelIfIdle() {
        if (releasePending && openRecognizers == 0) {
            try {
                loaded?.close()
            } catch (_: Throwable) {
            }
            loaded = null
            loadedPath = null
            releasePending = false
        }
    }
}
