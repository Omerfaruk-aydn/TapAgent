package app.tapagent.overlay

import kotlin.math.min

/**
 * Ajan işaretçisinin ("ajan mause") saf, zaman tabanlı modeli. Android bağımlılığı yoktur:
 * verilen monoton zaman damgasına (ms) göre dokunma halkası, kaydırma çizgisi ya da
 * metin/tuş rozetinin konumunu, ölçeğini ve alfasını hesaplar.
 *
 * - Dokunma: halka büyür ve solar; yeni bir eylem öncekinin yerini alır (retarget).
 * - Kaydırma: başlangıçtan bitişe ease-out ile ilerler, varıştan sonra kısa süre bekleyip solar.
 * - Rozet (metin/tuş): sabit konumda görünür, sonunda solar.
 * - [reduceMotion] açıkken ölçek büyümesi yoktur; kısa, statik bir gösterim kullanılır.
 */
class AgentPointerModel(val reduceMotion: Boolean = false) {
    enum class Kind { TAP, SWIPE, TEXT, KEY }

    data class Frame(
        val kind: Kind,
        val x: Float,
        val y: Float,
        val fromX: Float,
        val fromY: Float,
        val alpha: Float,
        val scale: Float,
        val progress: Float,
        val label: String?
    )

    private var kind: Kind? = null
    private var fromX = 0f
    private var fromY = 0f
    private var toX = 0f
    private var toY = 0f
    private var label: String? = null
    private var startedAt = 0L
    private var travelMs = 0L
    private var lingerMs = 0L
    private var totalMs = 0L

    fun tap(x: Float, y: Float, nowMs: Long) {
        if (!x.isFinite() || !y.isFinite()) return
        start(Kind.TAP, x, y, x, y, null, nowMs, 0L, if (reduceMotion) TAP_STATIC_MS else TAP_MS)
    }

    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long, nowMs: Long) {
        if (!x1.isFinite() || !y1.isFinite() || !x2.isFinite() || !y2.isFinite()) return
        val travel = durationMs.coerceIn(SWIPE_MIN_MS, SWIPE_MAX_MS)
        start(
            Kind.SWIPE, x1, y1, x2, y2, null, nowMs, travel,
            if (reduceMotion) SWIPE_LINGER_STATIC_MS else SWIPE_LINGER_MS
        )
    }

    fun badge(badgeKind: Kind, text: String, x: Float, y: Float, nowMs: Long) {
        if (badgeKind != Kind.TEXT && badgeKind != Kind.KEY) return
        if (!x.isFinite() || !y.isFinite()) return
        start(badgeKind, x, y, x, y, text.trim().take(MAX_LABEL), nowMs, 0L, if (reduceMotion) BADGE_STATIC_MS else BADGE_MS)
    }

    /** Verilen anda gösterilecek kare; eylem bittiyse null döner ve model temizlenir. */
    fun frame(nowMs: Long): Frame? {
        val currentKind = kind ?: return null
        val elapsed = (nowMs - startedAt).coerceAtLeast(0L)
        if (elapsed >= totalMs) {
            clear()
            return null
        }
        return when (currentKind) {
            Kind.TAP -> {
                val t = (elapsed.toFloat() / totalMs).coerceIn(0f, 1f)
                Frame(
                    kind = Kind.TAP,
                    x = toX, y = toY, fromX = fromX, fromY = fromY,
                    alpha = (1f - t * t).coerceIn(0f, 1f),
                    scale = if (reduceMotion) 1f else 0.65f + 0.5f * easeOutCubic(t),
                    progress = t,
                    label = null
                )
            }

            Kind.SWIPE -> {
                val progress = if (travelMs <= 0L) 1f else (elapsed.toFloat() / travelMs).coerceIn(0f, 1f)
                val eased = easeOutCubic(progress)
                val alpha = if (elapsed <= travelMs) {
                    1f
                } else {
                    (1f - (elapsed - travelMs).toFloat() / lingerMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
                }
                Frame(
                    kind = Kind.SWIPE,
                    x = fromX + (toX - fromX) * eased,
                    y = fromY + (toY - fromY) * eased,
                    fromX = fromX, fromY = fromY,
                    alpha = alpha,
                    scale = 1f,
                    progress = progress,
                    label = null
                )
            }

            Kind.TEXT, Kind.KEY -> {
                val t = (elapsed.toFloat() / totalMs).coerceIn(0f, 1f)
                val alpha = if (t <= 0.7f) 1f else (1f - (t - 0.7f) / 0.3f).coerceIn(0f, 1f)
                val scale = if (reduceMotion) 1f else 0.92f + 0.08f * min(1f, t * 5f)
                Frame(
                    kind = currentKind,
                    x = toX, y = toY, fromX = fromX, fromY = fromY,
                    alpha = alpha,
                    scale = scale,
                    progress = t,
                    label = label
                )
            }
        }
    }

    fun hasActive(nowMs: Long): Boolean = frame(nowMs) != null

    fun clear() {
        kind = null
        label = null
    }

    private fun start(
        newKind: Kind,
        fx: Float,
        fy: Float,
        tx: Float,
        ty: Float,
        newLabel: String?,
        nowMs: Long,
        travel: Long,
        linger: Long
    ) {
        kind = newKind
        fromX = fx
        fromY = fy
        toX = tx
        toY = ty
        label = newLabel
        startedAt = nowMs
        travelMs = travel
        lingerMs = linger.coerceAtLeast(1L)
        totalMs = travel + lingerMs
    }

    private fun easeOutCubic(p: Float): Float {
        val inv = 1f - p.coerceIn(0f, 1f)
        return 1f - inv * inv * inv
    }

    companion object {
        const val TAP_MS = 420L
        const val TAP_STATIC_MS = 320L
        const val SWIPE_MIN_MS = 120L
        const val SWIPE_MAX_MS = 1200L
        const val SWIPE_LINGER_MS = 220L
        const val SWIPE_LINGER_STATIC_MS = 140L
        const val BADGE_MS = 700L
        const val BADGE_STATIC_MS = 450L
        const val MAX_LABEL = 24
    }
}
