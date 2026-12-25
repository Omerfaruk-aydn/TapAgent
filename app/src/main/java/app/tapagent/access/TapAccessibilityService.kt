package app.tapagent.access

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent

/** Ekranı görmek ve dokunmak için bağlanan erişilebilirlik servisi. Arka planda olay dinlemez. */
class TapAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        attach(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Ekran görüntüsü ve jestler istek üzerine kullanılır; olay akışı işlenmez.
    }

    override fun onInterrupt() {
    }

    override fun onUnbind(intent: Intent?): Boolean {
        detach(this)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        detach(this)
        super.onDestroy()
    }

    companion object {
        @Volatile
        private var current: TapAccessibilityService? = null

        val instance: TapAccessibilityService? get() = current

        fun isReady(): Boolean = current != null

        private fun attach(service: TapAccessibilityService) {
            current = service
        }

        private fun detach(service: TapAccessibilityService) {
            if (current === service) current = null
        }
    }
}
