package app.tapagent.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View

/**
 * Erişilebilirlik overlay penceresine eklenen, dokunulamayan/odaklanamayan tam ekran görünüm.
 * Ajan dokunduğunda halka, kaydırdığında çizgi, yazdığında/tuşa bastığında kısa bir rozet çizer.
 * Çizim yalnızca etkin bir eylem varken (en çok ~1 sn) kare kare yenilenir.
 */
class AgentPointerView(context: Context, reduceMotion: Boolean) : View(context) {
    private val model = AgentPointerModel(reduceMotion)
    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity
    private val accent = Color.parseColor("#2563EB")
    private val ink = Color.parseColor("#111827")

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ink
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 14f * scaledDensity
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private var looping = false
    private val tick = object : Runnable {
        override fun run() {
            invalidate()
            if (model.hasActive(SystemClock.uptimeMillis())) {
                postOnAnimation(this)
            } else {
                looping = false
            }
        }
    }

    init {
        setWillNotDraw(false)
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun showTap(x: Float, y: Float) = launch { model.tap(x, y, SystemClock.uptimeMillis()) }

    fun showSwipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long) =
        launch { model.swipe(x1, y1, x2, y2, durationMs, SystemClock.uptimeMillis()) }

    fun showBadge(kind: AgentPointerModel.Kind, label: String, x: Float, y: Float) =
        launch { model.badge(kind, label, x, y, SystemClock.uptimeMillis()) }

    fun stop() {
        looping = false
        removeCallbacks(tick)
        model.clear()
        invalidate()
    }

    private inline fun launch(action: () -> Unit) {
        action()
        if (!looping) {
            looping = true
            postOnAnimation(tick)
        } else {
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val frame = model.frame(SystemClock.uptimeMillis()) ?: return
        val d = density
        when (frame.kind) {
            AgentPointerModel.Kind.TAP -> drawTap(canvas, frame, d)
            AgentPointerModel.Kind.SWIPE -> drawSwipe(canvas, frame, d)
            AgentPointerModel.Kind.TEXT, AgentPointerModel.Kind.KEY -> drawBadge(canvas, frame, d)
        }
    }

    private fun drawTap(canvas: Canvas, frame: AgentPointerModel.Frame, d: Float) {
        val alpha = alphaOf(frame.alpha)
        // Beyaz dış halka koyu ve açık zeminlerde görünürlüğü garanti eder.
        ringPaint.color = withAlpha(Color.WHITE, (alpha * 0.85f).toInt())
        ringPaint.strokeWidth = 6f * d
        canvas.drawCircle(frame.x, frame.y, 22f * d * frame.scale, ringPaint)
        ringPaint.color = withAlpha(accent, alpha)
        ringPaint.strokeWidth = 3f * d
        canvas.drawCircle(frame.x, frame.y, 22f * d * frame.scale, ringPaint)
        fillPaint.color = withAlpha(Color.WHITE, alpha)
        canvas.drawCircle(frame.x, frame.y, 8f * d, fillPaint)
        fillPaint.color = withAlpha(accent, alpha)
        canvas.drawCircle(frame.x, frame.y, 6f * d, fillPaint)
    }

    private fun drawSwipe(canvas: Canvas, frame: AgentPointerModel.Frame, d: Float) {
        val alpha = alphaOf(frame.alpha)
        ringPaint.color = withAlpha(Color.WHITE, (alpha * 0.85f).toInt())
        ringPaint.strokeWidth = 9f * d
        canvas.drawLine(frame.fromX, frame.fromY, frame.x, frame.y, ringPaint)
        ringPaint.color = withAlpha(accent, alpha)
        ringPaint.strokeWidth = 5f * d
        canvas.drawLine(frame.fromX, frame.fromY, frame.x, frame.y, ringPaint)
        fillPaint.color = withAlpha(Color.WHITE, alpha)
        canvas.drawCircle(frame.fromX, frame.fromY, 6f * d, fillPaint)
        fillPaint.color = withAlpha(Color.WHITE, alpha)
        canvas.drawCircle(frame.x, frame.y, 15f * d, fillPaint)
        fillPaint.color = withAlpha(accent, alpha)
        canvas.drawCircle(frame.x, frame.y, 11f * d, fillPaint)
    }

    private fun drawBadge(canvas: Canvas, frame: AgentPointerModel.Frame, d: Float) {
        val alpha = alphaOf(frame.alpha)
        val label = frame.label.orEmpty()
        val textWidth = textPaint.measureText(label)
        val padH = 16f * d
        val halfH = 22f * d
        val halfW = textWidth / 2f + padH
        val minCx = halfW
        val maxCx = (width - halfW).coerceAtLeast(minCx)
        val minCy = halfH + 8f * d
        val maxCy = (height - halfH - 8f * d).coerceAtLeast(minCy)
        val cx = frame.x.coerceIn(minCx, maxCx)
        val cy = frame.y.coerceIn(minCy, maxCy)
        val rect = RectF(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
        badgePaint.color = withAlpha(ink, (alpha * 0.92f).toInt())
        canvas.drawRoundRect(rect, halfH, halfH, badgePaint)
        ringPaint.color = withAlpha(Color.WHITE, (alpha * 0.35f).toInt())
        ringPaint.strokeWidth = 1.5f * d
        canvas.drawRoundRect(rect, halfH, halfH, ringPaint)
        textPaint.color = withAlpha(Color.WHITE, alpha)
        val baseline = cy - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(label, cx, baseline, textPaint)
    }

    private fun alphaOf(value: Float): Int = (255f * value.coerceIn(0f, 1f)).toInt()

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
}
