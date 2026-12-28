package app.tapagent.speech

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/**
 * Vosk Türkçe küçük ses modelinin (vosk-model-small-tr-0.3, Apache 2.0) kurulumu.
 *
 * Model APK'ya gömülmez; uygulamanın özel `files/vosk-model-tr` klasörüne indirilip açılır.
 * Arşiv tek üst klasör içerir (`vosk-model-small-tr-0.3/...`); üst klasör atılarak düz kurulur.
 * Kurulum geçici klasörde yapılır, doğrulandıktan sonra yerine taşınır; yarım kalan kurulum
 * eski çalışan modeli bozmaz. Zip-slip (`..`, mutlak yol) girdileri reddedilir.
 */
object VoskModelStore {
    const val MODEL_NAME = "vosk-model-small-tr-0.3"
    const val MODEL_DIR_NAME = "vosk-model-tr"
    const val MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-tr-0.3.zip"
    const val MODEL_ZIP_BYTES = 36_855_784L

    /** Model çalışırken bulunması zorunlu dosyalar (küçük tr modeli düz yerleşim kullanır). */
    val REQUIRED_FILES = listOf(
        "final.mdl",
        "Gr.fst",
        "HCLr.fst",
        "mfcc.conf",
        "word_boundary.int",
        "disambig_tid.int",
        "ivector/final.ie",
        "ivector/final.mat",
        "ivector/final.dubm",
        "ivector/global_cmvn.stats",
        "ivector/online_cmvn.conf",
        "ivector/splice.conf"
    )

    fun modelDir(context: Context): File = File(context.filesDir, MODEL_DIR_NAME)

    fun isInstalled(dir: File): Boolean = REQUIRED_FILES.all { rel ->
        val f = File(dir, rel)
        f.isFile && f.length() > 0L
    }

    fun delete(dir: File): Boolean = !dir.exists() || dir.deleteRecursively()

    /** [input] bir zip akışıdır; model [targetDir]e atomik olarak kurulur. */
    @Throws(IOException::class)
    fun installFromZip(input: InputStream, targetDir: File) {
        val target = targetDir.absoluteFile
        val parent = target.parentFile ?: throw IOException("Hedef klasör geçersiz")
        if (!parent.exists() && !parent.mkdirs()) throw IOException("Klasör oluşturulamadı: ${parent.path}")
        val token = System.nanoTime()
        val temp = File(parent, "${target.name}.tmp-$token")
        val backup = File(parent, "${target.name}.old-$token")
        try {
            if (!temp.mkdirs()) throw IOException("Geçici klasör oluşturulamadı")
            extractZip(input, temp)
            if (!isInstalled(temp)) throw IOException("Model arşivi eksik ya da bozuk")
            var movedOld = false
            if (target.exists()) {
                if (!target.renameTo(backup)) throw IOException("Eski model taşınamadı")
                movedOld = true
            }
            if (!temp.renameTo(target)) {
                if (movedOld && backup.exists()) backup.renameTo(target)
                throw IOException("Model kurulamadı")
            }
            if (movedOld) backup.deleteRecursively()
        } catch (t: Throwable) {
            temp.deleteRecursively()
            if (t is IOException) throw t
            throw IOException(t.message ?: "Model kurulamadı", t)
        }
    }

    /** [MODEL_URL]den indirip [modelDir]e kurar; ilerleme 0..100 arası bildirilir. */
    @Throws(IOException::class)
    fun downloadAndInstall(context: Context, onProgress: (Int) -> Unit = {}) {
        val client = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
        try {
            val request = Request.Builder().url(MODEL_URL).header("Accept-Encoding", "identity").build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                val body = response.body ?: throw IOException("Boş yanıt")
                val total = body.contentLength().takeIf { it > 0L } ?: MODEL_ZIP_BYTES
                val stream = CountingInputStream(body.byteStream(), total) { pct ->
                    try {
                        onProgress(pct)
                    } catch (_: Throwable) {
                    }
                }
                installFromZip(stream, modelDir(context))
            }
            onProgress(100)
        } finally {
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
        }
    }

    private fun extractZip(input: InputStream, dest: File) {
        val destCanonical = dest.canonicalPath + File.separator
        ZipInputStream(BufferedInputStream(input)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                try {
                    val raw = entry.name.replace('\\', '/')
                    if (raw.startsWith("/") || raw.contains("..") || raw.contains(":")) {
                        throw IOException("Geçersiz arşiv girdisi: ${entry.name}")
                    }
                    val rel = raw.substringAfter('/', missingDelimiterValue = "")
                    if (rel.isEmpty() || entry.isDirectory) continue
                    if (rel.startsWith("/") || rel.contains("..") || rel.contains(":")) {
                        throw IOException("Geçersiz arşiv girdisi: ${entry.name}")
                    }
                    val outFile = File(dest, rel)
                    if (!outFile.canonicalPath.startsWith(destCanonical)) {
                        throw IOException("Geçersiz arşiv girdisi: ${entry.name}")
                    }
                    outFile.parentFile?.let {
                        if (!it.exists() && !it.mkdirs()) throw IOException("Klasör oluşturulamadı: ${it.path}")
                    }
                    FileOutputStream(outFile).use { out -> zip.copyTo(out, 64 * 1024) }
                } finally {
                    zip.closeEntry()
                }
            }
        }
    }

    private class CountingInputStream(
        private val input: InputStream,
        private val total: Long,
        private val onProgress: (Int) -> Unit
    ) : InputStream() {
        private var read = 0L
        private var lastPct = -1

        override fun read(): Int {
            val b = input.read()
            if (b >= 0) {
                read += 1
                report()
            }
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = input.read(b, off, len)
            if (n > 0) {
                read += n
                report()
            }
            return n
        }

        private fun report() {
            val pct = ((read * 100) / total).toInt().coerceIn(0, 99)
            if (pct != lastPct) {
                lastPct = pct
                onProgress(pct)
            }
        }

        override fun close() = input.close()
    }
}
