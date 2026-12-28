package app.tapagent.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import app.tapagent.R
import app.tapagent.ui.MainActivity

/** Bildirim kanalı ayarı; saf veri olduğu için JVM testlerinde doğrulanabilir. */
data class ChannelSpec(
    val id: String,
    val importance: Int,
    val sound: Boolean,
    val vibration: Boolean
)

/** Kalıcı dinleme bildirimi (düşük öncelik) ve komut sonucu bildirimleri (sessiz). */
class Notifier(private val context: Context) {
    private val manager: NotificationManager? = context.getSystemService(NotificationManager::class.java)

    fun ensureChannels() {
        val nm = manager ?: return
        try {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_LISTENING, context.getString(R.string.notif_channel_listening), NotificationManager.IMPORTANCE_LOW).apply {
                    description = context.getString(R.string.notif_channel_listening_desc)
                    setShowBadge(false)
                }
            )
            val spec = resultsChannelSpec()
            nm.createNotificationChannel(
                NotificationChannel(spec.id, context.getString(R.string.notif_channel_results), spec.importance).apply {
                    description = context.getString(R.string.notif_channel_results_desc)
                    if (!spec.sound) setSound(null, null)
                    if (!spec.vibration) enableVibration(false)
                }
            )
        } catch (_: Throwable) {
        }
        // Eski "results" kanalı IMPORTANCE_DEFAULT ile oluşturulmuştu ve her sonuçta varsayılan
        // bildirim sesini çalıyordu. Aynı kimlikle yeniden oluşturmak eski ayarları geri getirdiği
        // için sessiz içerik yeni bir kanal kimliği kullanır; eski kanal silinir.
        try {
            nm.deleteNotificationChannel(LEGACY_CHANNEL_RESULTS)
        } catch (_: Throwable) {
        }
    }

    fun foreground(text: String): Notification {
        ensureChannels()
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            context, 1,
            Intent(context, TapAgentService::class.java).setAction(TapAgentService.ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val icon = Icon.createWithResource(context, R.drawable.ic_mic)
        return Notification.Builder(context, CHANNEL_LISTENING)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(context.getString(R.string.notif_title))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .addAction(Notification.Action.Builder(icon, context.getString(R.string.notif_stop), stop).build())
            .build()
    }

    fun updateForeground(id: Int, text: String) {
        try {
            manager?.notify(id, foreground(text))
        } catch (_: Throwable) {
        }
    }

    fun result(title: String, text: String) {
        ensureChannels()
        val open = PendingIntent.getActivity(
            context, 2,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(context, CHANNEL_RESULTS)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            manager?.notify(RESULT_ID, notification)
        } catch (_: Throwable) {
        }
    }

    companion object {
        /** Sonuç bildirimi kanalı: düşük önem, ses yok, titreşim yok. */
        fun resultsChannelSpec(): ChannelSpec = ChannelSpec(
            id = CHANNEL_RESULTS,
            importance = NotificationManager.IMPORTANCE_LOW,
            sound = false,
            vibration = false
        )

        const val CHANNEL_LISTENING = "listening"

        /** Sessiz sonuç kanalı. Eski "results" kanalından farklı kimlik: eski sesli ayarlar geri gelmesin. */
        const val CHANNEL_RESULTS = "results_silent"
        const val LEGACY_CHANNEL_RESULTS = "results"
        const val FG_ID = 101
        const val RESULT_ID = 102
    }
}
