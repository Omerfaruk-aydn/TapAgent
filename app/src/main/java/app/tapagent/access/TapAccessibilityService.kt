package app.tapagent.access

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import app.tapagent.data.SettingsStore
import app.tapagent.overlay.AgentCursor
import app.tapagent.service.TapAgentService

/**
 * Ekranı görmek ve dokunmak için bağlanan erişilebilirlik servisi. Arka planda olay dinlemez.
 * Ayrıca ajan imleci (Joyride SkydivePointer uyarlaması) için dokunulamayan, odaklanamayan tam
 * ekran bir erişilebilirlik overlay katmanı yönetir. İmleç, ajan dinlerken ya da bir komut
 * çalışırken görünür; dokunma/kaydırmada hedefe süzülür ve nabız atar.
 */
class TapAccessibilityService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var pointerEnabled = false

    @Volatile
    private var pointerActive = false

    // Yalnızca ana iş parçacığında erişilir.
    private var layer: FrameLayout? = null
    private var cursor: AgentCursor? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        attach(this)
        refreshPointerPreference()
        setPointerActive(TapAgentService.isRunning)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Ekran görüntüsü ve jestler istek üzerine kullanılır; olay akışı işlenmez.
    }

    override fun onInterrupt() {
    }

    override fun onUnbind(intent: Intent?): Boolean {
        main.removeCallbacksAndMessages(null)
        removeLayer()
        detach(this)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        removeLayer()
        detach(this)
        super.onDestroy()
    }

    /** Ajan imleci ayarını okur; açıksa overlay katmanını hazırlar, kapalıysa kaldırır. */
    fun refreshPointerPreference() {
        val enabled = try {
            SettingsStore(this).load().showAgentPointer
        } catch (t: Throwable) {
            Log.w(TAG, "İmleç ayarı okunamadı: ${t.javaClass.simpleName}")
            false
        }
        pointerEnabled = enabled
        main.post { applyPointer() }
    }

    /** Ajan etkin (dinliyor ya da komut çalışıyor) olduğunda imleci gösterir; değilse gizler. */
    fun setPointerActive(active: Boolean) {
        pointerActive = active
        main.post { applyPointer() }
    }

    fun showPointerTap(x: Float, y: Float) {
        main.post { cursor?.point(x, y, press = true) }
    }

    fun showPointerSwipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long) {
        main.post { cursor?.swipe(x1, y1, x2, y2, durationMs) }
    }

    fun showPointerLabel(text: String) {
        main.post { cursor?.label(text) }
    }

    private fun applyPointer() {
        if (current !== this) return
        if (!pointerEnabled) {
            removeLayer()
            return
        }
        ensureLayer()
        cursor?.setActive(pointerActive)
    }

    private fun ensureLayer() {
        if (layer != null) return
        val view = AgentCursor(this)
        val container = FrameLayout(this).apply {
            clipChildren = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            addView(view, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ))
        }
        val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        // Joyride SkydiveOverlays ile aynı pencere parametreleri: tam ekran, dokunulamaz, odaklanamaz.
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            setFitInsetsTypes(0)
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            title = "TapAgent imleç"
        }
        try {
            wm.addView(container, params)
            layer = container
            cursor = view
            view.setActive(pointerActive)
        } catch (t: Throwable) {
            layer = null
            cursor = null
            Log.w(TAG, "İmleç katmanı eklenemedi: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun removeLayer() {
        val container = layer
        val view = cursor
        layer = null
        cursor = null
        try {
            view?.setActive(false)
        } catch (t: Throwable) {
            Log.w(TAG, "İmleç kapatılamadı: ${t.javaClass.simpleName}")
        }
        if (container != null) {
            try {
                (getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeViewImmediate(container)
            } catch (t: Throwable) {
                Log.w(TAG, "İmleç katmanı kaldırılamadı: ${t.javaClass.simpleName}")
            }
        }
    }

    companion object {
        private const val TAG = "TapAgentPointer"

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
