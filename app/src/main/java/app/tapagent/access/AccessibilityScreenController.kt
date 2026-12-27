package app.tapagent.access

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import app.tapagent.overlay.AgentPointerModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.math.max

data class Screenshot(val jpeg: ByteArray, val width: Int, val height: Int)

interface ScreenController {
    val isAvailable: Boolean
    suspend fun screenshot(maxSide: Int = 1024, quality: Int = 70): Screenshot?
    suspend fun tap(x: Float, y: Float): Boolean
    suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean
    suspend fun typeText(text: String): Boolean
    suspend fun pressKey(key: String): Boolean
}

/** Erişilebilirlik servisi üzerinden ekran görüntüsü, jest, metin ve sistem tuşu işlemleri. */
class AccessibilityScreenController : ScreenController {
    private val service: AccessibilityService? get() = TapAccessibilityService.instance

    override val isAvailable: Boolean get() = service != null

    override suspend fun screenshot(maxSide: Int, quality: Int): Screenshot? {
        val svc = service ?: return null
        val result = withContext(Dispatchers.Main) {
            suspendCancellableCoroutine<AccessibilityService.ScreenshotResult?> { cont ->
                try {
                    svc.takeScreenshot(
                        Display.DEFAULT_DISPLAY,
                        svc.mainExecutor,
                        object : AccessibilityService.TakeScreenshotCallback {
                            override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                                if (cont.isActive) cont.resume(screenshot)
                            }

                            override fun onFailure(errorCode: Int) {
                                if (cont.isActive) cont.resume(null)
                            }
                        }
                    )
                } catch (t: Throwable) {
                    if (cont.isActive) cont.resume(null)
                }
            }
        } ?: return null
        return withContext(Dispatchers.Default) { encode(result, maxSide, quality) }
    }

    private fun encode(result: AccessibilityService.ScreenshotResult, maxSide: Int, quality: Int): Screenshot? {
        val hardwareBuffer = result.hardwareBuffer
        try {
            val hardware = Bitmap.wrapHardwareBuffer(hardwareBuffer, result.colorSpace) ?: return null
            val full = hardware.copy(Bitmap.Config.ARGB_8888, false) ?: return null
            val longest = max(full.width, full.height)
            val scaled = if (longest > maxSide) {
                val ratio = maxSide.toFloat() / longest
                Bitmap.createScaledBitmap(
                    full,
                    max(1, (full.width * ratio).toInt()),
                    max(1, (full.height * ratio).toInt()),
                    true
                )
            } else full
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
            return Screenshot(out.toByteArray(), full.width, full.height)
        } catch (t: Throwable) {
            return null
        } finally {
            try {
                hardwareBuffer.close()
            } catch (_: Throwable) {
            }
        }
    }

    override suspend fun tap(x: Float, y: Float): Boolean {
        val svc = service ?: return false
        if (!x.isFinite() || !y.isFinite() || x < 0f || y < 0f) return false
        val gesture = try {
            val path = Path().apply { moveTo(x, y) }
            GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
                .build()
        } catch (t: Throwable) {
            return false
        }
        withContext(Dispatchers.Main) { (svc as? TapAccessibilityService)?.showPointerTap(x, y) }
        return dispatch(svc, gesture)
    }

    override suspend fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean {
        val svc = service ?: return false
        if (!x1.isFinite() || !y1.isFinite() || !x2.isFinite() || !y2.isFinite()) return false
        if (x1 < 0f || y1 < 0f || x2 < 0f || y2 < 0f) return false
        val duration = durationMs.coerceIn(50, 3000)
        val gesture = try {
            val path = Path().apply {
                moveTo(x1, y1)
                lineTo(x2, y2)
            }
            GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, duration))
                .build()
        } catch (t: Throwable) {
            return false
        }
        withContext(Dispatchers.Main) { (svc as? TapAccessibilityService)?.showPointerSwipe(x1, y1, x2, y2, duration) }
        return dispatch(svc, gesture)
    }

    private suspend fun dispatch(svc: AccessibilityService, gesture: GestureDescription): Boolean =
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                val accepted = try {
                    svc.dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(true)
                        }

                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(false)
                        }
                    }, null)
                } catch (t: Throwable) {
                    false
                }
                if (!accepted && cont.isActive) cont.resume(false)
            }
        }

    override suspend fun typeText(text: String): Boolean = withContext(Dispatchers.Main) {
        val svc = service ?: return@withContext false
        val root = svc.rootInActiveWindow ?: return@withContext false
        val node = findEditable(root) ?: return@withContext false
        try {
            if (node.isPassword || !node.isEditable) return@withContext false
            val bounds = Rect()
            try {
                node.getBoundsInScreen(bounds)
            } catch (_: Throwable) {
            }
            val metrics = svc.resources.displayMetrics
            val cx = if (bounds.width() > 0) bounds.exactCenterX() else metrics.widthPixels / 2f
            val cy = if (bounds.height() > 0) bounds.exactCenterY() else metrics.heightPixels / 3f
            (svc as? TapAccessibilityService)?.showPointerBadge(AgentPointerModel.Kind.TEXT, "Yazıyor", cx, cy)
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        } catch (t: Throwable) {
            false
        }
    }

    private fun findEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused != null && focused.isEditable) return focused
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 80) {
            val node = queue.removeFirst()
            visited++
            if (node.isEditable && node.isVisibleToUser) return node
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                queue.add(child)
            }
        }
        return null
    }

    override suspend fun pressKey(key: String): Boolean = withContext(Dispatchers.Main) {
        val svc = service ?: return@withContext false
        val normalized = key.lowercase()
        val action = when (normalized) {
            "back" -> AccessibilityService.GLOBAL_ACTION_BACK
            "home" -> AccessibilityService.GLOBAL_ACTION_HOME
            "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
            else -> return@withContext false
        }
        val label = when (normalized) {
            "back" -> "Geri"
            "home" -> "Ana ekran"
            else -> "Son uygulamalar"
        }
        val metrics = svc.resources.displayMetrics
        (svc as? TapAccessibilityService)?.showPointerBadge(AgentPointerModel.Kind.KEY, label, metrics.widthPixels / 2f, metrics.heightPixels * 0.82f)
        try {
            svc.performGlobalAction(action)
        } catch (t: Throwable) {
            false
        }
    }
}
