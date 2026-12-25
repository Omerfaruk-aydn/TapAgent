package app.tapagent.actions

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.telecom.TelecomManager

/** Ekran gerektirmeyen cihaz eylemleri sözleşmesi; ToolExecutor bu arayüze bağımlıdır, testlerde sahtelenebilir. */
interface DeviceActions {
    fun openApp(label: String): String
    fun openUrl(url: String): String
    fun answerCall(): String
    fun vibrate(pattern: LongArray)

    companion object {
        /** JSON dizesi içine gömülecek metni kaçırır; kontrol karakterleri boşluğa ya da \uXXXX'e çevrilir. */
        fun escape(s: String): String = buildString(s.length) {
            for (ch in s) {
                when {
                    ch == '\\' -> append("\\\\")
                    ch == '"' -> append("\\\"")
                    ch == '\n' || ch == '\r' || ch == '\t' -> append(' ')
                    ch.code < 0x20 -> append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                    else -> append(ch)
                }
            }
        }
    }
}

/** Android Context üzerinden gerçek cihaz eylemleri: uygulama/adres açma, arama cevaplama, titreşim. */
class AndroidDeviceActions(private val context: Context) : DeviceActions {
    override fun openApp(label: String): String {
        val catalog = AppCatalog(context)
        val app = AppNameMatcher.best(label, catalog.installed())
            ?: return """{"ok":false,"error":"'${DeviceActions.escape(label)}' adında yüklü uygulama bulunamadı. Farklı bir ad dene ya da see_screen ile ekranı gör."}"""
        return if (catalog.launch(app.packageName)) {
            """{"ok":true,"opened":"${DeviceActions.escape(app.label)}"}"""
        } else {
            """{"ok":false,"error":"${DeviceActions.escape(app.label)} başlatılamadı"}"""
        }
    }

    override fun openUrl(url: String): String {
        val trimmed = url.trim()
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
            return """{"ok":false,"error":"Adres http:// ya da https:// ile başlamalı"}"""
        }
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(trimmed)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            """{"ok":true,"opened":"${DeviceActions.escape(trimmed)}"}"""
        } catch (t: Throwable) {
            """{"ok":false,"error":"Adres açılamadı: ${DeviceActions.escape(t.message ?: "tarayıcı yok")}"}"""
        }
    }

    @Suppress("DEPRECATION")
    override fun answerCall(): String {
        val telecom = context.getSystemService(TelecomManager::class.java)
            ?: return """{"ok":false,"error":"Telecom servisi yok"}"""
        val inCall = try {
            telecom.isInCall
        } catch (t: Throwable) {
            true
        }
        if (!inCall) return """{"ok":false,"error":"Çalan arama yok"}"""
        return try {
            telecom.acceptRingingCall()
            """{"ok":true,"answered":true}"""
        } catch (t: SecurityException) {
            """{"ok":false,"error":"Arama cevaplama izni yok (ANSWER_PHONE_CALLS)"}"""
        } catch (t: Throwable) {
            """{"ok":false,"error":"Arama cevaplanamadı: ${DeviceActions.escape(t.message ?: "bilinmeyen")}"}"""
        }
    }

    override fun vibrate(pattern: LongArray) {
        try {
            val vibrator: Vibrator? = context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            vibrator?.vibrate(VibrationEffect.createWaveform(pattern, -1))
        } catch (_: Throwable) {
        }
    }
}
