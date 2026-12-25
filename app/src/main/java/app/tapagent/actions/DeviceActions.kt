package app.tapagent.actions

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.telecom.TelecomManager

/** Ekran gerektirmeyen cihaz eylemleri: uygulama/adres açma, arama cevaplama, titreşim. */
class DeviceActions(private val context: Context) {
    fun openApp(label: String): String {
        val catalog = AppCatalog(context)
        val app = AppNameMatcher.best(label, catalog.installed())
            ?: return """{"ok":false,"error":"'${escape(label)}' adında yüklü uygulama bulunamadı. Farklı bir ad dene ya da see_screen ile ekranı gör."}"""
        return if (catalog.launch(app.packageName)) {
            """{"ok":true,"opened":"${escape(app.label)}"}"""
        } else {
            """{"ok":false,"error":"${escape(app.label)} başlatılamadı"}"""
        }
    }

    fun openUrl(url: String): String {
        val trimmed = url.trim()
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
            return """{"ok":false,"error":"Adres http:// ya da https:// ile başlamalı"}"""
        }
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(trimmed)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            """{"ok":true,"opened":"${escape(trimmed)}"}"""
        } catch (t: Throwable) {
            """{"ok":false,"error":"Adres açılamadı: ${escape(t.message ?: "tarayıcı yok")}"}"""
        }
    }

    @Suppress("DEPRECATION")
    fun answerCall(): String {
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
            """{"ok":false,"error":"Arama cevaplanamadı: ${escape(t.message ?: "bilinmeyen")}"}"""
        }
    }

    fun vibrate(pattern: LongArray) {
        try {
            val vibrator: Vibrator? = context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            vibrator?.vibrate(VibrationEffect.createWaveform(pattern, -1))
        } catch (_: Throwable) {
        }
    }

    companion object {
        fun escape(s: String): String =
            s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ")
    }
}
