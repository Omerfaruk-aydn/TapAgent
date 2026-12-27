package app.tapagent.access

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import app.tapagent.data.SettingsStore
import app.tapagent.overlay.AgentPointerModel
import app.tapagent.overlay.AgentPointerView

/**
 * Ekranı görmek ve dokunmak için bağlanan erişilebilirlik servisi. Arka planda olay dinlemez.
 * Ayrıca "ajan işaretçisi" (dokunma halkası, kaydırma çizgisi, yazma/tuş rozeti) için
 * dokunulamayan, odaklanamayan bir erişilebilirlik overlay penceresi yönetir.
 */
class TapAccessibilityService : AccessibilityService() {
    private var pointerView: AgentPointerView? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        attach(this)
        refreshPointerPreference()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Ekran görüntüsü ve jestler istek üzerine kullanılır; olay akışı işlenmez.
    }

    override fun onInterrupt() {
    }

    override fun onUnbind(intent: Intent?): Boolean {
        removePointer()
        detach(this)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        removePointer()
        detach(this)
        super.onDestroy()
    }

    /** Ajan işaretçisi ayarını okur; açıksa overlay penceresini ekler, kapalıysa kaldırır. */
    fun refreshPointerPreference() {
        val enabled = try {
            SettingsStore(this).load().showAgentPointer
        } catch (_: Throwable) {
            false
        }
        if (!enabled) {
            removePointer()
            return
        }
        if (pointerView != null) return
        val reduceMotion = try {
            Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        } catch (_: Throwable) {
            false
        }
        val view = AgentPointerView(this, reduceMotion)
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        val params = WindowManager.LayoutParams().apply {
            type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            format = PixelFormat.TRANSLUCENT
            gravity = Gravity.TOP or Gravity.START
            width = metrics.widthPixels
            height = metrics.heightPixels
            title = "TapAgent işaretçi"
        }
        try {
            wm.addView(view, params)
            pointerView = view
        } catch (_: Throwable) {
            pointerView = null
        }
    }

    fun showPointerTap(x: Float, y: Float) {
        pointerView?.showTap(x, y)
    }

    fun showPointerSwipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long) {
        pointerView?.showSwipe(x1, y1, x2, y2, durationMs)
    }

    fun showPointerBadge(kind: AgentPointerModel.Kind, label: String, x: Float, y: Float) {
        pointerView?.showBadge(kind, label, x, y)
    }

    private fun removePointer() {
        val view = pointerView ?: return
        pointerView = null
        try {
            view.stop()
            val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            wm.removeView(view)
        } catch (_: Throwable) {
        }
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
